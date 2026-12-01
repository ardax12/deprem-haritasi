package com.ag.deprem.service;

import com.ag.deprem.model.dto.ArchiveManifestDto;
import com.ag.deprem.model.dto.EarthquakeItemDto;
import com.ag.deprem.model.dto.MagnitudeDto;
import com.ag.deprem.model.entity.ArchiveManifest;
import com.ag.deprem.model.entity.EventMatch;
import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.ArchiveManifestRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

@Service
public class ArchiveExporterService {

    private static final Logger log = LoggerFactory.getLogger(ArchiveExporterService.class);
    private static final String SCHEMA_VERSION = "2.0";
    private static final String SOURCE_COVERAGE = "AFAD,KOERI";
    static final int EXPORT_BATCH_SIZE = 500;
    static final int MATCH_LOOKUP_BATCH_SIZE = 500;
    private static final ConcurrentHashMap<Path, ReentrantLock> MANIFEST_PUBLISH_LOCKS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ReentrantLock> VERSION_EXPORT_LOCKS = new ConcurrentHashMap<>();

    private final SourceReportRevisionRepository revisionRepository;
    private final ArchiveManifestRepository manifestRepository;
    private final com.ag.deprem.repository.EventMatchRepository matchRepository;
    private final ObjectMapper objectMapper;
    private final String archiveDirectory;

    public ArchiveExporterService(SourceReportRevisionRepository revisionRepository,
                                  ArchiveManifestRepository manifestRepository,
                                  com.ag.deprem.repository.EventMatchRepository matchRepository,
                                  ObjectMapper objectMapper,
                                  @Value("${app.archive.directory:./archive}") String archiveDirectory) {
        this.revisionRepository = revisionRepository;
        this.manifestRepository = manifestRepository;
        this.matchRepository = matchRepository;
        this.objectMapper = objectMapper;
        this.archiveDirectory = archiveDirectory;
    }

    private static final Pattern SAFE_VERSION_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,32}$");
    private static final Pattern SAFE_CHECKSUM_PATTERN = Pattern.compile("^[a-fA-F0-9]{64}$");

    private record StreamedShardResult(String checksum, long recordCount, long fileSizeBytes) {}

    /**
     * Exports an archive shard for the specified time interval to an immutable
     * content-addressed path using bounded-memory streaming JSON + SHA-256 hashing,
     * verifies it on disk before persisting manifest metadata, and publishes
     * manifest.json only after the transaction commits.
     */
    @Transactional
    public ArchiveManifestDto exportArchive(Instant start, Instant end, String archiveVersion) {
        if (start == null || end == null || !start.isBefore(end)) {
            throw new IllegalArgumentException("Parameter 'start' must be strictly before 'end'");
        }
        String normalizedVersion = normalizeAndValidateArchiveVersion(archiveVersion);
        Path dirPath = Paths.get(archiveDirectory).toAbsolutePath().normalize();

        // Serialize same-version exports across transactions until commit/rollback completion
        // so one rolling-back transaction can never delete another transaction's committed shard.
        ReentrantLock versionLock = VERSION_EXPORT_LOCKS.computeIfAbsent(
                versionLockKey(dirPath, normalizedVersion),
                ignored -> new ReentrantLock()
        );
        versionLock.lock();

        AtomicReference<Path> createdShardRef = new AtomicReference<>();
        AtomicReference<String> checksumRef = new AtomicReference<>();
        AtomicBoolean deleteShardOnRollbackRef = new AtomicBoolean(false);
        AtomicBoolean publishManifestOnCommitRef = new AtomicBoolean(false);
        boolean delegatedToTransaction = false;

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    if (publishManifestOnCommitRef.get()) {
                        updateMasterManifestFile(dirPath);
                    }
                }

                @Override
                public void afterCompletion(int status) {
                    try {
                        if (status != STATUS_COMMITTED && deleteShardOnRollbackRef.get()) {
                            cleanupUncommittedShardIfUnreferenced(
                                    normalizedVersion,
                                    checksumRef.get(),
                                    createdShardRef.get()
                            );
                        }
                    } finally {
                        versionLock.unlock();
                    }
                }
            });
            delegatedToTransaction = true;
        }

        Path tempShardPath = null;
        try {
            log.info("Exporting archive shard '{}' for interval [{} to {}]", normalizedVersion, start, end);

            // Ensure archive directory exists
            Files.createDirectories(dirPath);

            Instant now = Instant.now();
            tempShardPath = Files.createTempFile(dirPath, normalizedVersion + ".", ".tmp");
            StreamedShardResult streamed = streamShardToTempFile(tempShardPath, normalizedVersion, now, start, end);

            String checksum = streamed.checksum();
            long recordCount = streamed.recordCount();
            Path shardFilePath = resolveImmutableShardFilePath(dirPath, normalizedVersion, checksum);
            createdShardRef.set(shardFilePath);
            checksumRef.set(checksum);

            Optional<ArchiveManifest> existingManifestOpt = manifestRepository.findByArchiveVersion(normalizedVersion);
            String previousChecksum = existingManifestOpt.map(ArchiveManifest::getChecksum).orElse(null);
            boolean existedBeforeWrite = Files.exists(shardFilePath);
            boolean deleteOnFailure = !existedBeforeWrite
                    && (previousChecksum == null || !checksum.equalsIgnoreCase(previousChecksum));
            deleteShardOnRollbackRef.set(deleteOnFailure);

            // Promote streamed temp file to immutable shard path without touching any previously verified shard
            if (!existedBeforeWrite || !verifyShardFileOnDisk(shardFilePath, checksum, recordCount)) {
                moveAtomically(tempShardPath, shardFilePath);
                tempShardPath = null;
                log.info("Written immutable archive shard file: {} (size: {} bytes, records: {})",
                        shardFilePath.toAbsolutePath(), streamed.fileSizeBytes(), recordCount);
            } else {
                Files.deleteIfExists(tempShardPath);
                tempShardPath = null;
            }

            // Stream-verify written file on disk before modifying the manifest database record
            if (!verifyShardFileOnDisk(shardFilePath, checksum, recordCount)) {
                throw new IllegalStateException("Immediate archive verification failed for version: " + normalizedVersion);
            }

            ArchiveManifest manifest = new ArchiveManifest();
            if (existingManifestOpt.isPresent()) {
                manifest.setId(existingManifestOpt.get().getId());
                manifest.markNotNew();
            } else {
                manifest.setId(UUID.randomUUID());
            }
            manifest.setArchiveVersion(normalizedVersion);
            manifest.setStartAt(start);
            manifest.setEndAt(end);
            manifest.setRecordCount(recordCount);
            manifest.setGeneratedAt(now);
            manifest.setChecksum(checksum);
            manifest.setSchemaVersion(SCHEMA_VERSION);
            manifest.setSourceCoverage(SOURCE_COVERAGE);
            manifest.setVerified(true);

            manifest = manifestRepository.saveAndFlush(manifest);
            publishManifestOnCommitRef.set(true);

            if (!delegatedToTransaction) {
                updateMasterManifestFile(dirPath);
            }

            log.info("Archive shard '{}' exported and verified with checksum: {}", normalizedVersion, checksum);

            return mapToManifestDto(manifest);
        } catch (IOException | NoSuchAlgorithmException e) {
            deleteQuietly(tempShardPath);
            if (!delegatedToTransaction && deleteShardOnRollbackRef.get()) {
                cleanupUncommittedShardIfUnreferenced(normalizedVersion, checksumRef.get(), createdShardRef.get());
            }
            log.error("Failed to export archive shard '{}': {}", normalizedVersion, e.getMessage(), e);
            throw new RuntimeException("Arşiv dışa aktarma başarısız: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            deleteQuietly(tempShardPath);
            if (!delegatedToTransaction && deleteShardOnRollbackRef.get()) {
                cleanupUncommittedShardIfUnreferenced(normalizedVersion, checksumRef.get(), createdShardRef.get());
            }
            throw e;
        } finally {
            if (!delegatedToTransaction) {
                versionLock.unlock();
            }
        }
    }

    public static void validateArchiveVersion(String archiveVersion) {
        normalizeAndValidateArchiveVersion(archiveVersion);
    }

    public static String normalizeAndValidateArchiveVersion(String archiveVersion) {
        if (archiveVersion == null || archiveVersion.isBlank()) {
            throw new IllegalArgumentException("Parameter 'archiveVersion' cannot be blank");
        }
        String trimmed = archiveVersion.trim();
        if (!SAFE_VERSION_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid archiveVersion format. Allowed characters: alphanumeric, underscore, hyphen (1-32 chars)");
        }
        if ("manifest".equalsIgnoreCase(trimmed)) {
            throw new IllegalArgumentException("Reserved archiveVersion 'manifest' is not allowed");
        }
        return trimmed;
    }

    /**
     * Verifies the file integrity of an existing archive on disk against DB checksum.
     */
    @Transactional
    public boolean verifyArchive(String archiveVersion) {
        String normalizedVersion = normalizeAndValidateArchiveVersion(archiveVersion);
        Optional<ArchiveManifest> manifestOpt = manifestRepository.findByArchiveVersion(normalizedVersion);
        if (manifestOpt.isEmpty()) {
            log.warn("Cannot verify archive '{}': manifest record not found in database", normalizedVersion);
            return false;
        }

        ArchiveManifest manifest = manifestOpt.get();
        Path dirPath = Paths.get(archiveDirectory).toAbsolutePath().normalize();
        Path shardFilePath = resolveExistingShardFilePath(dirPath, normalizedVersion, manifest.getChecksum());
        Long recordCount = manifest.getRecordCount();
        boolean valid = recordCount != null
                && recordCount >= 0
                && verifyShardFileOnDisk(shardFilePath, manifest.getChecksum(), recordCount);

        manifest.setVerified(valid);
        manifestRepository.saveAndFlush(manifest);
        publishMasterManifestAfterCommit(dirPath);

        if (valid) {
            log.info("Archive '{}' successfully verified against checksum and record count", normalizedVersion);
        } else {
            log.error("Archive '{}' verification failed for file {}", normalizedVersion, shardFilePath);
        }
        return valid;
    }

    @Transactional(readOnly = true)
    public List<ArchiveManifestDto> listManifests() {
        return manifestRepository.findAll(Sort.by(Sort.Direction.DESC, "startAt")).stream()
                .map(this::mapToManifestDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<ArchiveManifestDto> getManifest(String archiveVersion) {
        String normalizedVersion = normalizeAndValidateArchiveVersion(archiveVersion);
        return manifestRepository.findByArchiveVersion(normalizedVersion)
                .map(this::mapToManifestDto);
    }

    static String buildImmutableShardFileName(String normalizedVersion, String checksum) {
        return normalizedVersion + "-" + checksum.toLowerCase(Locale.ROOT) + ".json";
    }

    private StreamedShardResult streamShardToTempFile(Path tempFile,
                                                      String archiveVersion,
                                                      Instant generatedAt,
                                                      Instant start,
                                                      Instant end) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long exportedCount = 0L;

        try (OutputStream fileOut = Files.newOutputStream(tempFile);
             BufferedOutputStream bufferedOut = new BufferedOutputStream(fileOut, 16 * 1024);
             DigestOutputStream digestOut = new DigestOutputStream(bufferedOut, digest);
             JsonGenerator generator = objectMapper.createGenerator(digestOut)) {

            generator.writeStartObject();
            generator.writeStringProperty("schemaVersion", SCHEMA_VERSION);
            generator.writeStringProperty("archiveVersion", archiveVersion);
            generator.writePOJOProperty("generatedAt", generatedAt);
            generator.writePOJOProperty("startAt", start);
            generator.writePOJOProperty("endAt", end);
            generator.writeStringProperty("sourceCoverage", SOURCE_COVERAGE);
            generator.writeArrayPropertyStart("items");

            int page = 0;
            while (true) {
                Slice<SourceReportRevision> slice = revisionRepository.findCurrentRevisionsSliceBetween(
                        start, end, PageRequest.of(page, EXPORT_BATCH_SIZE));
                List<SourceReportRevision> revisions = slice.getContent();
                if (!revisions.isEmpty()) {
                    List<UUID> reportIds = revisions.stream()
                            .map(r -> r.getSourceReport().getId())
                            .toList();
                    Map<UUID, EventMatch> matchByReportId = loadActiveMatchesByReportIds(reportIds);

                    for (SourceReportRevision rev : revisions) {
                        EarthquakeItemDto itemDto = mapToItemDto(rev, matchByReportId.get(rev.getSourceReport().getId()));
                        generator.writePOJO(itemDto);
                        exportedCount++;
                    }
                }
                if (!slice.hasNext()) {
                    break;
                }
                page++;
            }

            generator.writeEndArray();
            generator.writeNumberProperty("recordCount", exportedCount);
            generator.writeEndObject();
            generator.flush();
        }

        String checksum = HexFormat.of().formatHex(digest.digest());
        long fileSizeBytes = Files.size(tempFile);
        return new StreamedShardResult(checksum, exportedCount, fileSizeBytes);
    }

    Map<UUID, EventMatch> loadActiveMatchesByReportIds(List<UUID> reportIds) {
        Map<UUID, EventMatch> matchByReportId = new HashMap<>();
        if (reportIds == null || reportIds.isEmpty()) {
            return matchByReportId;
        }
        for (int fromIndex = 0; fromIndex < reportIds.size(); fromIndex += MATCH_LOOKUP_BATCH_SIZE) {
            int toIndex = Math.min(fromIndex + MATCH_LOOKUP_BATCH_SIZE, reportIds.size());
            List<UUID> chunk = reportIds.subList(fromIndex, toIndex);
            for (EventMatch match : matchRepository.findActiveMatchesByReportIds(chunk)) {
                if (match.getLeftReport() != null) {
                    matchByReportId.putIfAbsent(match.getLeftReport().getId(), match);
                }
                if (match.getRightReport() != null) {
                    matchByReportId.putIfAbsent(match.getRightReport().getId(), match);
                }
            }
        }
        return matchByReportId;
    }

    private boolean isValidChecksum(String checksum) {
        return checksum != null && SAFE_CHECKSUM_PATTERN.matcher(checksum).matches();
    }

    private Path resolveFileInArchiveDir(Path dirPath, String fileName) {
        Path resolved = dirPath.resolve(fileName).normalize();
        if (!resolved.startsWith(dirPath)) {
            throw new SecurityException("Archive path escapes destination directory: " + fileName);
        }
        return resolved;
    }

    private Path resolveImmutableShardFilePath(Path dirPath, String normalizedVersion, String checksum) {
        if (!isValidChecksum(checksum)) {
            throw new IllegalArgumentException("Invalid archive checksum format");
        }
        return resolveFileInArchiveDir(dirPath, buildImmutableShardFileName(normalizedVersion, checksum));
    }

    private Path resolveExistingShardFilePath(Path dirPath, String normalizedVersion, String checksum) {
        Path legacyPath = resolveFileInArchiveDir(dirPath, normalizedVersion + ".json");
        if (isValidChecksum(checksum)) {
            Path immutablePath = resolveImmutableShardFilePath(dirPath, normalizedVersion, checksum);
            if (Files.exists(immutablePath)) {
                return immutablePath;
            }
            if (Files.exists(legacyPath)) {
                return legacyPath;
            }
            return immutablePath;
        }
        return legacyPath;
    }

    private boolean verifyShardFileOnDisk(Path shardFilePath, String expectedChecksum, long expectedCount) {
        if (expectedChecksum == null || expectedChecksum.isBlank() || expectedCount < 0 || !Files.exists(shardFilePath)) {
            log.warn("Cannot verify archive shard: file {} does not exist on disk", shardFilePath);
            return false;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            Long jsonRecordCount = null;
            boolean itemsFound = false;
            long actualItemCount = 0L;

            try (InputStream fileIn = Files.newInputStream(shardFilePath);
                 BufferedInputStream bufferedIn = new BufferedInputStream(fileIn, 16 * 1024);
                 DigestInputStream digestIn = new DigestInputStream(bufferedIn, digest)) {

                InputStream nonClosingDigestIn = new java.io.FilterInputStream(digestIn) {
                    @Override
                    public void close() {
                        // Keep DigestInputStream open until outer try-with-resources completes EOF drain
                    }
                };

                try (JsonParser parser = objectMapper.createParser(nonClosingDigestIn)) {
                    if (parser.nextToken() != JsonToken.START_OBJECT) {
                        return false;
                    }

                    while (parser.nextToken() != JsonToken.END_OBJECT) {
                        if (parser.currentToken() != JsonToken.PROPERTY_NAME) {
                            return false;
                        }
                        String fieldName = parser.currentName();
                        JsonToken valueToken = parser.nextToken();
                        if (valueToken == null) {
                            return false;
                        }
                        if ("recordCount".equals(fieldName)) {
                            if (valueToken != JsonToken.VALUE_NUMBER_INT) {
                                return false;
                            }
                            jsonRecordCount = parser.getLongValue();
                        } else if ("items".equals(fieldName)) {
                            if (valueToken != JsonToken.START_ARRAY) {
                                return false;
                            }
                            itemsFound = true;
                            while (parser.nextToken() != JsonToken.END_ARRAY) {
                                if (parser.currentToken() != JsonToken.START_OBJECT) {
                                    return false;
                                }
                                actualItemCount++;
                                parser.skipChildren();
                            }
                        } else {
                            parser.skipChildren();
                        }
                    }

                    // Ensure no trailing JSON tokens after root object
                    if (parser.nextToken() != null) {
                        return false;
                    }
                }

                // Drain any remaining bytes to EOF so SHA-256 covers the entire file
                byte[] drainBuffer = new byte[1024];
                while (digestIn.read(drainBuffer) != -1) {
                    // Drain stream to EOF
                }
            }

            String calculatedChecksum = HexFormat.of().formatHex(digest.digest());
            if (!calculatedChecksum.equalsIgnoreCase(expectedChecksum)) {
                log.error("Archive file '{}' checksum mismatch (expected {}, calculated {})",
                        shardFilePath.getFileName(), expectedChecksum, calculatedChecksum);
                return false;
            }
            return itemsFound
                    && jsonRecordCount != null
                    && jsonRecordCount == expectedCount
                    && actualItemCount == expectedCount;
        } catch (Exception e) {
            log.error("Error verifying archive file '{}': {}", shardFilePath.getFileName(), e.getMessage(), e);
            return false;
        }
    }

    private static String versionLockKey(Path normalizedDir, String normalizedVersion) {
        return normalizedDir + "::" + normalizedVersion;
    }

    private void cleanupUncommittedShardIfUnreferenced(String normalizedVersion, String expectedChecksum, Path path) {
        if (path == null) {
            return;
        }
        if (expectedChecksum != null) {
            try {
                boolean referencedByCommittedManifest = manifestRepository.findByArchiveVersion(normalizedVersion)
                        .map(ArchiveManifest::getChecksum)
                        .filter(dbChecksum -> expectedChecksum.equalsIgnoreCase(dbChecksum))
                        .isPresent();
                if (referencedByCommittedManifest) {
                    log.info("Skipping rollback deletion of shard '{}' because committed manifest '{}' references its checksum",
                            path.getFileName(), normalizedVersion);
                    return;
                }
            } catch (Exception ex) {
                log.warn("Could not verify DB reference before cleaning up uncommitted shard '{}': {}",
                        path.getFileName(), ex.getMessage());
            }
        }
        deleteQuietly(path);
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn("Could not clean up uncommitted archive shard '{}': {}", path.getFileName(), ex.getMessage());
        }
    }

    private void moveAtomically(Path tempFile, Path targetFile) throws IOException {
        try {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void writeAtomically(Path targetFile, byte[] bytes) throws IOException {
        Path parent = targetFile.getParent();
        Path tempFile = Files.createTempFile(parent, targetFile.getFileName().toString() + ".", ".tmp");
        try {
            Files.write(tempFile, bytes);
            moveAtomically(tempFile, targetFile);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tempFile);
            throw e;
        }
    }

    private void publishMasterManifestAfterCommit(Path dirPath) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    updateMasterManifestFile(dirPath);
                }
            });
        } else {
            updateMasterManifestFile(dirPath);
        }
    }

    private void updateMasterManifestFile(Path dirPath) {
        Path normalizedDir = dirPath.toAbsolutePath().normalize();
        ReentrantLock lock = MANIFEST_PUBLISH_LOCKS.computeIfAbsent(normalizedDir, ignored -> new ReentrantLock());
        lock.lock();
        try {
            Files.createDirectories(normalizedDir);
            List<ArchiveManifestDto> allManifests = manifestRepository.findAll(Sort.by(Sort.Direction.DESC, "startAt"))
                    .stream()
                    .map(this::mapToManifestDto)
                    .toList();
            Path masterManifestPath = normalizedDir.resolve("manifest.json");
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(allManifests);
            writeAtomically(masterManifestPath, bytes);
        } catch (Exception e) {
            log.warn("Could not write master manifest.json: {}", e.getMessage());
        } finally {
            lock.unlock();
        }
    }

    private String resolveShardFileName(ArchiveManifest manifest) {
        String version = manifest.getArchiveVersion();
        String checksum = manifest.getChecksum();
        if (isValidChecksum(checksum)) {
            String immutableName = buildImmutableShardFileName(version, checksum);
            Path dirPath = Paths.get(archiveDirectory).toAbsolutePath().normalize();
            Path immutablePath = resolveFileInArchiveDir(dirPath, immutableName);
            Path legacyPath = resolveFileInArchiveDir(dirPath, version + ".json");
            if (!Files.exists(immutablePath) && Files.exists(legacyPath)) {
                return version + ".json";
            }
            return immutableName;
        }
        return version + ".json";
    }

    private ArchiveManifestDto mapToManifestDto(ArchiveManifest m) {
        String downloadUrl = "/archive/" + resolveShardFileName(m);
        return new ArchiveManifestDto(
                m.getId(),
                m.getArchiveVersion(),
                m.getStartAt(),
                m.getEndAt(),
                m.getRecordCount(),
                m.getGeneratedAt(),
                m.getChecksum(),
                m.getSchemaVersion(),
                m.getSourceCoverage(),
                m.getVerified(),
                downloadUrl
        );
    }

    private EarthquakeItemDto mapToItemDto(SourceReportRevision rev, EventMatch activeMatch) {
        EarthquakeItemDto dto = new EarthquakeItemDto();
        SourceReport report = rev.getSourceReport();

        dto.setId(report.getSource().toLowerCase(Locale.ROOT) + ":" + report.getSourceEventId());
        dto.setOccurredAt(rev.getOccurredAt());
        dto.setRetrievedAt(rev.getObservedAt());
        dto.setLatitude(rev.getLatitude());
        dto.setLongitude(rev.getLongitude());
        dto.setDepthKm(rev.getDepthKm());

        if (rev.getMagnitudeValue() != null || rev.getMagnitudeType() != null) {
            dto.setMagnitude(new MagnitudeDto(rev.getMagnitudeValue(), rev.getMagnitudeType()));
        }

        dto.setPlace(rev.getLocationText());
        dto.setCountry(rev.getCountry());
        dto.setProvince(rev.getProvince());
        dto.setDistrict(rev.getDistrict());
        dto.setNeighborhood(rev.getNeighborhood());
        dto.setSource(report.getSource());
        dto.setRevisionNumber(rev.getRevisionNumber());
        dto.setSolutionQuality(rev.getSolutionQuality());
        dto.setMagMd(rev.getMagMd());
        dto.setMagMl(rev.getMagMl());
        dto.setMagMw(rev.getMagMw());

        if (activeMatch != null) {
            dto.setMatchStatus(activeMatch.getStatus());
            SourceReport partner = activeMatch.getLeftReport().getId().equals(report.getId())
                    ? activeMatch.getRightReport()
                    : activeMatch.getLeftReport();
            dto.setMatchedEventId(partner.getSource().toLowerCase(Locale.ROOT) + ":" + partner.getSourceEventId());
        }

        return dto;
    }
}
