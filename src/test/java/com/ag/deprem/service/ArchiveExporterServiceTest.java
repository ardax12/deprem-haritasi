package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.model.dto.ArchiveManifestDto;
import com.ag.deprem.model.dto.ArchiveShardDto;
import com.ag.deprem.model.entity.EventMatch;
import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.repository.ArchiveManifestRepository;
import com.ag.deprem.repository.EventMatchRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
class ArchiveExporterServiceTest {

    private static final DateTimeFormatter AFAD_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
            .withZone(ZoneOffset.UTC);

    @Autowired
    private SourceReportRepository reportRepository;

    @Autowired
    private ArchiveManifestRepository manifestRepository;

    @Autowired
    private IngestionService ingestionService;

    @Autowired
    private SourceReportRevisionRepository revisionRepository;

    @Autowired
    private EventMatchRepository matchRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper objectMapper;

    @TempDir
    Path tempArchiveDir;

    private ArchiveExporterService archiveExporterService;

    @BeforeEach
    void setUp() throws Exception {
        manifestRepository.deleteAll();
        reportRepository.deleteAll();

        // Ingest sample fixture events
        try (InputStream is = getClass().getResourceAsStream("/fixtures/afad/afad_sample_events.json")) {
            List<AfadRawEventDto> samples = objectMapper.readValue(is, new TypeReference<>() {});
            ingestionService.ingestAfadEvents(samples);
        }

        archiveExporterService = new ArchiveExporterService(
                revisionRepository,
                manifestRepository,
                matchRepository,
                objectMapper,
                tempArchiveDir.toString()
        );
    }

    @Test
    void exportsCanonicalMatchIdWithOneBatchLookup() throws Exception {
        SourceReport report = reportRepository.findBySourceAndSourceEventId("AFAD", "731199").orElseThrow();
        SourceReport partner = new SourceReport();
        partner.setId(UUID.randomUUID());
        partner.setSource("KOERI");
        partner.setSourceEventId("partner");
        EventMatch match = new EventMatch();
        match.setLeftReport(report);
        match.setRightReport(partner);
        match.setStatus("AUTO_MATCHED");
        EventMatchRepository matches = mock(EventMatchRepository.class);
        when(matches.findActiveMatchesByReportIds(anyCollection())).thenReturn(List.of(match));
        ArchiveExporterService exporter = new ArchiveExporterService(
                revisionRepository, manifestRepository, matches, objectMapper, tempArchiveDir.toString());

        ArchiveManifestDto exported = exporter.exportArchive(
                Instant.EPOCH, Instant.now().plus(1, ChronoUnit.DAYS), "batch-test");

        String expectedFileName = ArchiveExporterService.buildImmutableShardFileName("batch-test", exported.getChecksum());
        assertEquals("/archive/" + expectedFileName, exported.getDownloadUrl());

        try (InputStream input = Files.newInputStream(tempArchiveDir.resolve(expectedFileName))) {
            ArchiveShardDto shard = objectMapper.readValue(input, ArchiveShardDto.class);
            assertEquals("koeri:partner", shard.getItems().stream()
                    .filter(item -> item.getId().equals("afad:731199"))
                    .findFirst().orElseThrow().getMatchedEventId());
        }
        verify(matches).findActiveMatchesByReportIds(anyCollection());
        verifyNoMoreInteractions(matches);
    }

    @Test
    void testExportArchiveAndVerification() {
        Instant now = Instant.now();
        Instant start = now.minus(365, ChronoUnit.DAYS);
        Instant end = now.plus(1, ChronoUnit.DAYS);
        String version = "archive-test-v1";

        ArchiveManifestDto manifest = archiveExporterService.exportArchive(start, end, version);

        assertNotNull(manifest);
        assertEquals(version, manifest.getArchiveVersion());
        assertTrue(manifest.getRecordCount() > 0, "Shard should have exported sample records");
        assertNotNull(manifest.getChecksum());
        assertEquals(64, manifest.getChecksum().length(), "SHA-256 hex checksum should be 64 characters");
        assertTrue(manifest.getVerified());

        String expectedFileName = ArchiveExporterService.buildImmutableShardFileName(version, manifest.getChecksum());
        assertEquals("/archive/" + expectedFileName, manifest.getDownloadUrl());

        // Verify immutable shard file created on disk
        Path shardFile = tempArchiveDir.resolve(expectedFileName);
        assertTrue(Files.exists(shardFile), "Immutable shard JSON file must exist on disk");

        // Verify master manifest.json created on disk
        Path masterManifest = tempArchiveDir.resolve("manifest.json");
        assertTrue(Files.exists(masterManifest), "Master manifest.json must exist on disk");

        // Verify checksum integrity
        boolean verified = archiveExporterService.verifyArchive(version);
        assertTrue(verified, "Archive integrity check should pass");

        // Verify query by version
        assertTrue(archiveExporterService.getManifest(version).isPresent());
        assertEquals(1, archiveExporterService.listManifests().size());
    }

    @Test
    void rollbackDuringReExportPreservesPreviouslyVerifiedShardAndManifest() throws Exception {
        Instant start = Instant.EPOCH;
        Instant end = Instant.now().plus(1, ChronoUnit.DAYS);
        String version = "rollback-test-v1";

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        ArchiveManifestDto firstExport = txTemplate.execute(status ->
                archiveExporterService.exportArchive(start, end, version));
        assertNotNull(firstExport);

        Path firstShardPath = tempArchiveDir.resolve(
                ArchiveExporterService.buildImmutableShardFileName(version, firstExport.getChecksum()));
        assertTrue(Files.exists(firstShardPath));

        // Add another event so re-exporting the same version produces different bytes & checksum
        AfadRawEventDto extra = new AfadRawEventDto();
        extra.setEventId("extra-rollback-event");
        extra.setDate(AFAD_FMT.format(Instant.now().minus(2, ChronoUnit.HOURS)));
        extra.setLatitude("39.10");
        extra.setLongitude("27.50");
        extra.setDepth("8.5");
        extra.setMagnitude("3.9");
        extra.setType("ML");
        extra.setLocation("Akhisar (Manisa)");
        ingestionService.ingestAfadEvents(List.of(extra));

        // Re-export inside a transaction that rolls back before commit
        final ArchiveManifestDto[] rolledBackResult = new ArchiveManifestDto[1];
        txTemplate.executeWithoutResult(status -> {
            rolledBackResult[0] = archiveExporterService.exportArchive(start, end, version);
            status.setRollbackOnly();
        });

        assertNotNull(rolledBackResult[0]);
        assertNotEquals(firstExport.getChecksum(), rolledBackResult[0].getChecksum(),
                "Re-export with new data must produce a distinct checksum");

        Path uncommittedShardPath = tempArchiveDir.resolve(
                ArchiveExporterService.buildImmutableShardFileName(version, rolledBackResult[0].getChecksum()));

        // Old shard & manifest must stay intact and verifiable; uncommitted shard must be cleaned up
        assertTrue(Files.exists(firstShardPath), "Previously verified shard file must remain intact");
        assertFalse(Files.exists(uncommittedShardPath), "Uncommitted replacement shard must be deleted on rollback");

        ArchiveManifestDto currentManifest = archiveExporterService.getManifest(version).orElseThrow();
        assertEquals(firstExport.getChecksum(), currentManifest.getChecksum());
        assertEquals(firstExport.getRecordCount(), currentManifest.getRecordCount());
        assertEquals(firstExport.getDownloadUrl(), currentManifest.getDownloadUrl());
        assertTrue(archiveExporterService.verifyArchive(version),
                "Previously verified archive must remain verifiable after failed replacement");

        // Published manifest.json must still point exclusively to the committed shard
        List<ArchiveManifestDto> publishedManifests = objectMapper.readValue(
                Files.readAllBytes(tempArchiveDir.resolve("manifest.json")),
                new TypeReference<>() {}
        );
        assertEquals(1, publishedManifests.size());
        assertEquals(firstExport.getChecksum(), publishedManifests.get(0).getChecksum());
        assertEquals(firstExport.getDownloadUrl(), publishedManifests.get(0).getDownloadUrl());
    }

    @Test
    void databaseSaveFailureCleansUpNewShardWithoutOverwritingExistingShard() throws Exception {
        Instant start = Instant.EPOCH;
        Instant end = Instant.now().plus(1, ChronoUnit.DAYS);
        String version = "save-fail-v1";

        ArchiveManifestDto firstExport = archiveExporterService.exportArchive(start, end, version);
        Path firstShardPath = tempArchiveDir.resolve(
                ArchiveExporterService.buildImmutableShardFileName(version, firstExport.getChecksum()));
        byte[] originalBytes = Files.readAllBytes(firstShardPath);

        // Add another event so replacement generates a distinct immutable file
        AfadRawEventDto extra = new AfadRawEventDto();
        extra.setEventId("extra-save-fail-event");
        extra.setDate(AFAD_FMT.format(Instant.now().minus(1, ChronoUnit.HOURS)));
        extra.setLatitude("38.45");
        extra.setLongitude("27.15");
        extra.setDepth("9.2");
        extra.setMagnitude("4.0");
        extra.setType("ML");
        extra.setLocation("Bornova (Izmir)");
        ingestionService.ingestAfadEvents(List.of(extra));

        ArchiveManifestRepository failingRepo = mock(ArchiveManifestRepository.class);
        when(failingRepo.findByArchiveVersion(version))
                .thenReturn(manifestRepository.findByArchiveVersion(version));
        when(failingRepo.saveAndFlush(any())).thenThrow(new IllegalStateException("Simulated DB write failure"));

        ArchiveExporterService failingExporter = new ArchiveExporterService(
                revisionRepository, failingRepo, matchRepository, objectMapper, tempArchiveDir.toString());

        assertThrows(IllegalStateException.class, () -> failingExporter.exportArchive(start, end, version));

        assertArrayEquals(originalBytes, Files.readAllBytes(firstShardPath));
        assertTrue(archiveExporterService.verifyArchive(version));

        try (var files = Files.list(tempArchiveDir)) {
            List<String> fileNames = files.map(p -> p.getFileName().toString()).toList();
            assertEquals(2, fileNames.size(), "Only the original shard and manifest.json should remain");
            assertTrue(fileNames.contains(firstShardPath.getFileName().toString()));
            assertTrue(fileNames.contains("manifest.json"));
        }
    }

    @Test
    void verifiesLegacyVersionNamedShardForBackwardCompatibility() throws Exception {
        Instant start = Instant.EPOCH;
        Instant end = Instant.now().plus(1, ChronoUnit.DAYS);
        String version = "legacy-v1";

        ArchiveManifestDto exported = archiveExporterService.exportArchive(start, end, version);
        Path immutablePath = tempArchiveDir.resolve(
                ArchiveExporterService.buildImmutableShardFileName(version, exported.getChecksum()));
        Path legacyPath = tempArchiveDir.resolve(version + ".json");
        Files.move(immutablePath, legacyPath);

        assertTrue(archiveExporterService.verifyArchive(version), "Legacy <version>.json shard should still verify");
        Optional<ArchiveManifestDto> manifestOpt = archiveExporterService.getManifest(version);
        assertTrue(manifestOpt.isPresent());
        assertEquals("/archive/legacy-v1.json", manifestOpt.get().getDownloadUrl());
    }

    @Test
    void failedVerificationRepublishesStaticManifestAsUnverified() throws Exception {
        Instant start = Instant.EPOCH;
        Instant end = Instant.now().plus(1, ChronoUnit.DAYS);
        String version = "corrupt-verify-v1";

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        ArchiveManifestDto exported = txTemplate.execute(status ->
                archiveExporterService.exportArchive(start, end, version));
        assertNotNull(exported);
        assertTrue(exported.getVerified());

        // Damage the shard file on disk after initial verified export
        Path shardPath = tempArchiveDir.resolve(
                ArchiveExporterService.buildImmutableShardFileName(version, exported.getChecksum()));
        Files.writeString(shardPath, "{\"corrupted\":true}");

        // Verification runs in a committed transaction and must republish manifest.json
        Boolean verified = txTemplate.execute(status -> archiveExporterService.verifyArchive(version));
        assertEquals(Boolean.FALSE, verified);

        // API / DB manifest must report verified=false
        ArchiveManifestDto apiManifest = archiveExporterService.getManifest(version).orElseThrow();
        assertFalse(apiManifest.getVerified(), "API manifest must report damaged shard as unverified");

        // Static /archive/manifest.json must also report verified=false
        List<ArchiveManifestDto> staticManifests = objectMapper.readValue(
                Files.readAllBytes(tempArchiveDir.resolve("manifest.json")),
                new TypeReference<>() {}
        );
        ArchiveManifestDto staticEntry = staticManifests.stream()
                .filter(entry -> version.equals(entry.getArchiveVersion()))
                .findFirst()
                .orElseThrow();
        assertFalse(staticEntry.getVerified(), "Static manifest.json must report damaged shard as unverified");
    }

    @Test
    void concurrentExportsSerializeManifestPublishWithoutDroppingCommittedShards() throws Exception {
        Instant start = Instant.EPOCH;
        Instant end = Instant.now().plus(1, ChronoUnit.DAYS);

        CountDownLatch exportAReadingManifest = new CountDownLatch(1);
        CountDownLatch exportBCommitted = new CountDownLatch(1);

        ArchiveManifestRepository delayedRepoForA = mock(
                ArchiveManifestRepository.class,
                delegatesTo(manifestRepository)
        );
        doAnswer(invocation -> {
            Sort sort = invocation.getArgument(0);
            var rows = manifestRepository.findAll(sort);
            exportAReadingManifest.countDown();
            assertTrue(exportBCommitted.await(5, TimeUnit.SECONDS), "Export B should commit while A reads manifest");
            // Give an unsynchronized Export B time to finish first so a missing lock would overwrite manifest.json with stale rows
            Thread.sleep(50);
            return rows;
        }).when(delayedRepoForA).findAll(any(Sort.class));

        ArchiveExporterService exporterA = new ArchiveExporterService(
                revisionRepository, delayedRepoForA, matchRepository, objectMapper, tempArchiveDir.toString());

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ArchiveManifestDto> futureA = pool.submit(() ->
                    txTemplate.execute(status -> exporterA.exportArchive(start, end, "concurrent-a")));

            Future<ArchiveManifestDto> futureB = pool.submit(() -> {
                assertTrue(exportAReadingManifest.await(5, TimeUnit.SECONDS), "Export A should enter manifest publish");
                return txTemplate.execute(status -> {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            exportBCommitted.countDown();
                        }
                    });
                    return archiveExporterService.exportArchive(start, end, "concurrent-b");
                });
            });

            assertNotNull(futureA.get(10, TimeUnit.SECONDS));
            assertNotNull(futureB.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        List<ArchiveManifestDto> publishedManifests = objectMapper.readValue(
                Files.readAllBytes(tempArchiveDir.resolve("manifest.json")),
                new TypeReference<>() {}
        );
        Set<String> publishedVersions = publishedManifests.stream()
                .map(ArchiveManifestDto::getArchiveVersion)
                .collect(Collectors.toSet());
        assertEquals(Set.of("concurrent-a", "concurrent-b"), publishedVersions,
                "Serialized manifest publishing must retain both committed shards in manifest.json");
    }

    @Test
    void rejectsReservedManifestAndOverlongArchiveVersions() {
        Instant start = Instant.now().minus(1, ChronoUnit.DAYS);
        Instant end = Instant.now();

        assertThrows(IllegalArgumentException.class,
                () -> archiveExporterService.exportArchive(start, end, "manifest"));
        assertThrows(IllegalArgumentException.class,
                () -> archiveExporterService.exportArchive(start, end, "MANIFEST"));
        assertThrows(IllegalArgumentException.class,
                () -> archiveExporterService.exportArchive(start, end, "a".repeat(33)));
        assertThrows(IllegalArgumentException.class,
                () -> archiveExporterService.verifyArchive("manifest"));
        assertThrows(IllegalArgumentException.class,
                () -> archiveExporterService.verifyArchive("../secret"));
    }

    @Test
    void concurrentSameVersionRollbackDoesNotDeleteAnotherTransactionsCommittedShard() throws Exception {
        Instant start = Instant.EPOCH;
        Instant end = Instant.now().plus(1, ChronoUnit.DAYS);
        String version = "same-version-race";

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        CountDownLatch txAEntered = new CountDownLatch(1);
        CountDownLatch releaseTxA = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ArchiveManifestDto> rolledBackTx = pool.submit(() ->
                    txTemplate.execute(status -> {
                        ArchiveManifestDto dto = archiveExporterService.exportArchive(start, end, version);
                        txAEntered.countDown();
                        try {
                            assertTrue(releaseTxA.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        status.setRollbackOnly();
                        return dto;
                    })
            );

            assertTrue(txAEntered.await(5, TimeUnit.SECONDS), "Tx A should export before Tx B starts");

            // Tx B starts concurrently for the exact same archiveVersion and must wait until Tx A completes rollback
            Future<ArchiveManifestDto> committedTx = pool.submit(() ->
                    txTemplate.execute(status -> archiveExporterService.exportArchive(start, end, version))
            );

            // Give Tx B time to block on the per-version lock, then release Tx A to roll back
            Thread.sleep(50);
            releaseTxA.countDown();

            assertNotNull(rolledBackTx.get(10, TimeUnit.SECONDS));
            ArchiveManifestDto committed = committedTx.get(10, TimeUnit.SECONDS);
            assertNotNull(committed);

            Path committedShardPath = tempArchiveDir.resolve(
                    ArchiveExporterService.buildImmutableShardFileName(version, committed.getChecksum())
            );
            assertTrue(Files.exists(committedShardPath),
                    "Committed shard file must exist on disk after concurrent same-version rollback");
            assertTrue(archiveExporterService.verifyArchive(version),
                    "Committed archive must pass disk verification");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void loadActiveMatchesByReportIdsChunksLargeBatches() {
        EventMatchRepository mockedMatches = mock(EventMatchRepository.class);
        when(mockedMatches.findActiveMatchesByReportIds(anyCollection())).thenReturn(List.of());
        ArchiveExporterService exporter = new ArchiveExporterService(
                revisionRepository, manifestRepository, mockedMatches, objectMapper, tempArchiveDir.toString());

        List<UUID> ids = java.util.stream.IntStream.range(0, 1205)
                .mapToObj(i -> UUID.randomUUID())
                .toList();
        exporter.loadActiveMatchesByReportIds(ids);

        org.mockito.ArgumentCaptor<java.util.Collection<UUID>> captor = org.mockito.ArgumentCaptor.captor();
        verify(mockedMatches, org.mockito.Mockito.times(3)).findActiveMatchesByReportIds(captor.capture());
        List<Integer> chunkSizes = captor.getAllValues().stream().map(java.util.Collection::size).toList();
        assertEquals(List.of(500, 500, 205), chunkSizes,
                "Match lookups must be chunked to <= 500 IDs to stay well below PostgreSQL bind-parameter limits");
    }

    @Test
    void streamingVerificationRejectsMismatchedRecordCountEvenWithMatchingChecksum() throws Exception {
        Instant start = Instant.EPOCH;
        Instant end = Instant.now().plus(1, ChronoUnit.DAYS);
        String version = "tampered-count-v1";

        ArchiveManifestDto exported = archiveExporterService.exportArchive(start, end, version);
        Path shardPath = tempArchiveDir.resolve(
                ArchiveExporterService.buildImmutableShardFileName(version, exported.getChecksum()));

        // Craft a shard whose JSON recordCount disagrees with items.length, and update DB checksum to match tampered bytes
        String tamperedJson = "{\"schemaVersion\":\"2.0\",\"archiveVersion\":\"" + version
                + "\",\"recordCount\":99,\"items\":[{\"id\":\"afad:1\"}]}";
        byte[] tamperedBytes = tamperedJson.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String tamperedChecksum = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(tamperedBytes));
        Path tamperedPath = tempArchiveDir.resolve(
                ArchiveExporterService.buildImmutableShardFileName(version, tamperedChecksum));
        Files.write(tamperedPath, tamperedBytes);
        Files.deleteIfExists(shardPath);

        var manifest = manifestRepository.findByArchiveVersion(version).orElseThrow();
        manifest.setChecksum(tamperedChecksum);
        manifest.setRecordCount(1L);
        manifestRepository.saveAndFlush(manifest);

        assertFalse(archiveExporterService.verifyArchive(version),
                "Streaming verifier must reject shard when JSON recordCount disagrees with items count");
    }
}
