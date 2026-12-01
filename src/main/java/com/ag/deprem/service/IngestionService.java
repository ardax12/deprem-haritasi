package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.model.dto.KoeriRawEventDto;
import com.ag.deprem.model.dto.NormalizedReportDto;
import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final SourceReportRepository sourceReportRepository;
    private final SourceReportRevisionRepository revisionRepository;
    private final AfadDataNormalizer afadNormalizer;
    private final KoeriDataNormalizer koeriNormalizer;
    private final EventMatchingService matchingService;
    private final IndexNowService indexNowService;
    private final CacheEvictionService cacheEvictionService;
    private final TransactionTemplate transactionTemplate;
    private final double indexNowMinMagnitude;
    private final ConcurrentHashMap<String, ReentrantLock> sourceLocks = new ConcurrentHashMap<>();

    public IngestionService(SourceReportRepository sourceReportRepository,
                            SourceReportRevisionRepository revisionRepository,
                            AfadDataNormalizer afadNormalizer,
                            KoeriDataNormalizer koeriNormalizer,
                            EventMatchingService matchingService,
                            IndexNowService indexNowService,
                            CacheEvictionService cacheEvictionService,
                            PlatformTransactionManager transactionManager,
                            @Value("${app.seo.indexnow.min-magnitude:4.0}") double indexNowMinMagnitude) {
        this.sourceReportRepository = sourceReportRepository;
        this.revisionRepository = revisionRepository;
        this.afadNormalizer = afadNormalizer;
        this.koeriNormalizer = koeriNormalizer;
        this.matchingService = matchingService;
        this.indexNowService = indexNowService;
        this.cacheEvictionService = cacheEvictionService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.indexNowMinMagnitude = indexNowMinMagnitude;
    }

    public static class IngestionSummary {
        private int total;
        private int inserted;
        private int updated;
        private int unchanged;
        private int rejected;

        public int getTotal() { return total; }
        public int getInserted() { return inserted; }
        public int getUpdated() { return updated; }
        public int getUnchanged() { return unchanged; }
        public int getRejected() { return rejected; }

        @Override
        public String toString() {
            return String.format("total=%d, inserted=%d, updated=%d, unchanged=%d, rejected=%d",
                    total, inserted, updated, unchanged, rejected);
        }
    }

    public IngestionSummary ingestAfadEvents(List<AfadRawEventDto> rawEvents) {
        if (rawEvents == null || rawEvents.isEmpty()) {
            return new IngestionSummary();
        }
        List<NormalizedReportDto> normalized = new ArrayList<>();
        IngestionSummary summary = new IngestionSummary();

        for (AfadRawEventDto raw : rawEvents) {
            summary.total++;
            NormalizedReportDto dto = afadNormalizer.normalize(raw);
            if (dto == null || !dto.isValid()) {
                summary.rejected++;
                log.warn("Rejected invalid AFAD record: ID='{}', reasons={}",
                        raw != null ? raw.getEventId() : "null",
                        dto != null ? dto.getDataQualityNotes() : "null");
            } else {
                normalized.add(dto);
            }
        }

        IngestionSummary inner = ingestReports("AFAD", normalized);
        summary.inserted = inner.inserted;
        summary.updated = inner.updated;
        summary.unchanged = inner.unchanged;

        log.info("AFAD ingestion completed: {}", summary);
        return summary;
    }

    public IngestionSummary ingestKoeriEvents(List<KoeriRawEventDto> rawEvents) {
        if (rawEvents == null || rawEvents.isEmpty()) {
            return new IngestionSummary();
        }
        List<NormalizedReportDto> normalized = new ArrayList<>();
        IngestionSummary summary = new IngestionSummary();

        for (KoeriRawEventDto raw : rawEvents) {
            summary.total++;
            NormalizedReportDto dto = koeriNormalizer.normalize(raw);
            if (dto == null || !dto.isValid()) {
                summary.rejected++;
                log.warn("Rejected invalid KOERI record: line='{}', reasons={}",
                        raw != null ? raw.getRawLine() : "null",
                        dto != null ? dto.getDataQualityNotes() : "null");
            } else {
                normalized.add(dto);
            }
        }

        IngestionSummary inner = ingestReports("KOERI", normalized);
        summary.inserted = inner.inserted;
        summary.updated = inner.updated;
        summary.unchanged = inner.unchanged;

        log.info("KOERI ingestion completed: {}", summary);
        return summary;
    }

    public IngestionSummary ingestReports(String source, List<NormalizedReportDto> reports) {
        if (reports == null || reports.isEmpty()) {
            return new IngestionSummary();
        }

        String normalizedSource = (source != null && !source.isBlank())
                ? source.trim().toUpperCase(Locale.ROOT)
                : "UNKNOWN";
        ReentrantLock lock = sourceLocks.computeIfAbsent(normalizedSource, ignored -> new ReentrantLock());
        lock.lock();
        try {
            IngestionSummary result = transactionTemplate.execute(status -> doIngestReports(normalizedSource, reports));
            return result != null ? result : new IngestionSummary();
        } finally {
            lock.unlock();
        }
    }

    private IngestionSummary doIngestReports(String source, List<NormalizedReportDto> reports) {
        IngestionSummary summary = new IngestionSummary();
        Instant now = Instant.now();
        Map<UUID, Runnable> matchingActions = new LinkedHashMap<>();
        Set<String> notifiableUrls = new LinkedHashSet<>();

        // Batch-load existing SourceReports and their active SourceReportRevisions
        Set<String> candidateEventIds = new LinkedHashSet<>();
        for (NormalizedReportDto dto : reports) {
            if (dto != null && dto.isValid() && dto.getSourceEventId() != null) {
                candidateEventIds.add(dto.getSourceEventId());
            }
        }

        Map<String, SourceReport> existingByEventId = new HashMap<>();
        if (!candidateEventIds.isEmpty()) {
            for (SourceReport existing : sourceReportRepository.findBySourceAndSourceEventIdIn(source, candidateEventIds)) {
                existingByEventId.put(existing.getSourceEventId(), existing);
            }
        }

        List<UUID> currentRevisionIds = existingByEventId.values().stream()
                .map(SourceReport::getCurrentRevisionId)
                .filter(Objects::nonNull)
                .toList();
        Map<UUID, SourceReportRevision> latestRevisionByReportId = new HashMap<>();
        if (!currentRevisionIds.isEmpty()) {
            for (SourceReportRevision rev : revisionRepository.findAllById(currentRevisionIds)) {
                latestRevisionByReportId.put(rev.getSourceReport().getId(), rev);
            }
        }

        List<SourceReport> reportsToSave = new ArrayList<>();
        List<SourceReportRevision> revisionsToSave = new ArrayList<>();

        for (NormalizedReportDto dto : reports) {
            summary.total++;
            if (dto == null || !dto.isValid()) {
                summary.rejected++;
                continue;
            }

            SourceReport existing = existingByEventId.get(dto.getSourceEventId());

            if (existing == null && "KOERI".equalsIgnoreCase(dto.getSource()) && Boolean.TRUE.equals(dto.getIsEventUpdate())) {
                if (!reportsToSave.isEmpty() || !revisionsToSave.isEmpty()) {
                    flushPendingBatch(reportsToSave, revisionsToSave);
                }
                Optional<SourceReport> resolvedOpt = resolveExistingKoeriReport(dto);
                if (resolvedOpt.isPresent()) {
                    existing = resolvedOpt.get();
                    dto.setSourceEventId(existing.getSourceEventId());
                    dto.setNormalizedHash(koeriNormalizer.computeNormalizedHash(dto));
                    dto.setIsEventUpdate(true);
                    existingByEventId.put(existing.getSourceEventId(), existing);
                }
            }

            if (existing == null) {
                // New Source Report
                SourceReport report = new SourceReport();
                report.setId(UUID.randomUUID());
                report.setSource(dto.getSource());
                report.setSourceEventId(dto.getSourceEventId());
                report.setFirstSeenAt(now);
                report.setLastSeenAt(now);
                report.setIsEventUpdate(dto.getIsEventUpdate());
                report.setSourceUpdatedAt(dto.getSourceUpdatedAt());

                SourceReportRevision revision = createRevision(report, dto, 1, now);
                report.setCurrentRevisionId(revision.getId());

                reportsToSave.add(report);
                revisionsToSave.add(revision);
                existingByEventId.put(report.getSourceEventId(), report);
                latestRevisionByReportId.put(report.getId(), revision);
                summary.inserted++;

                matchingActions.put(report.getId(),
                        () -> matchingService.evaluateMatchesForReport(report, revision));
                if (revision.getMagnitudeValue() != null && revision.getMagnitudeValue() >= indexNowMinMagnitude) {
                    String canonicalEventId = report.getSource().toLowerCase(Locale.ROOT)
                            + ":" + report.getSourceEventId();
                    notifiableUrls.add("/deprem/" + TurkishProvinceCatalog.encodeEventPathSegment(canonicalEventId));
                    TurkishProvinceCatalog.findByLocation(revision.getProvince(), revision.getLocationText())
                            .ifPresent(p -> notifiableUrls.add("/son-depremler/" + p.slug()));
                }
            } else {
                SourceReportRevision latestRev = latestRevisionByReportId.get(existing.getId());
                if (latestRev == null) {
                    latestRev = revisionRepository
                            .findFirstBySourceReportIdOrderByRevisionNumberDesc(existing.getId())
                            .orElse(null);
                    if (latestRev != null) {
                        latestRevisionByReportId.put(existing.getId(), latestRev);
                    }
                }

                if (latestRev != null && latestRev.getNormalizedHash().equals(dto.getNormalizedHash())) {
                    // Content identical -> do not mutate entity, avoiding redundant UPDATE statements
                    summary.unchanged++;
                } else {
                    // Content changed -> create new revision
                    int nextRevNumber = (latestRev != null) ? latestRev.getRevisionNumber() + 1 : 1;
                    SourceReportRevision newRevision = createRevision(existing, dto, nextRevNumber, now);

                    existing.setLastSeenAt(now);
                    existing.setCurrentRevisionId(newRevision.getId());
                    existing.setIsEventUpdate(true);
                    if (dto.getSourceUpdatedAt() != null) {
                        existing.setSourceUpdatedAt(dto.getSourceUpdatedAt());
                    }

                    reportsToSave.add(existing);
                    revisionsToSave.add(newRevision);
                    latestRevisionByReportId.put(existing.getId(), newRevision);
                    summary.updated++;

                    SourceReport updatedReport = existing;
                    matchingActions.put(updatedReport.getId(),
                            () -> matchingService.handleRevisionChange(updatedReport, newRevision));
                }
            }
        }

        if (!reportsToSave.isEmpty() || !revisionsToSave.isEmpty()) {
            flushPendingBatch(reportsToSave, revisionsToSave);
        }

        boolean dataChanged = summary.inserted > 0 || summary.updated > 0;
        if (!matchingActions.isEmpty() || dataChanged) {
            Runnable postCommit = () -> {
                try {
                    matchingActions.forEach((reportId, action) -> {
                        try {
                            action.run();
                        } catch (Exception e) {
                            log.warn("Matching failed for report {}: {}", reportId, e.getMessage());
                        }
                    });
                } finally {
                    cacheEvictionService.evictAllEarthquakeCaches();
                }
                if (!notifiableUrls.isEmpty()) {
                    indexNowService.submitUrls(new ArrayList<>(notifiableUrls));
                }
            };

            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                // Matching needs committed reports and revisions in its independent transactions.
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        postCommit.run();
                    }
                });
            } else {
                postCommit.run();
            }
        }
        return summary;
    }

    /**
     * Resolves an existing KOERI report for an explicitly revised solution (REVIZE*).
     * Never merges distinct İlksel aftershocks into fake revisions.
     */
    private Optional<SourceReport> resolveExistingKoeriReport(NormalizedReportDto dto) {
        if (!Boolean.TRUE.equals(dto.getIsEventUpdate())) {
            return Optional.empty();
        }
        if (dto.getOccurredAt() == null || dto.getLatitude() == null || dto.getLongitude() == null) {
            return Optional.empty();
        }
        Instant start = dto.getOccurredAt().minusSeconds(15);
        Instant end = dto.getOccurredAt().plusSeconds(15);
        List<SourceReportRevision> candidates = revisionRepository.findCurrentRevisionsBySourceBetween("KOERI", start, end);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        SourceReportRevision bestMatch = null;
        double minDistance = Double.MAX_VALUE;

        for (SourceReportRevision cand : candidates) {
            double dist = EventMatchingService.haversineDistanceKm(
                    dto.getLatitude(), dto.getLongitude(),
                    cand.getLatitude(), cand.getLongitude()
            );
            if (dist > 15.0) {
                continue;
            }

            if (dto.getMagnitudeValue() != null && cand.getMagnitudeValue() != null) {
                double magDiff = Math.abs(dto.getMagnitudeValue() - cand.getMagnitudeValue());
                if (magDiff > 0.8) {
                    continue;
                }
            }

            if (dist < minDistance) {
                minDistance = dist;
                bestMatch = cand;
            }
        }

        return bestMatch != null ? Optional.of(bestMatch.getSourceReport()) : Optional.empty();
    }

    private void flushPendingBatch(List<SourceReport> reportsToSave, List<SourceReportRevision> revisionsToSave) {
        if (!reportsToSave.isEmpty()) {
            sourceReportRepository.saveAll(reportsToSave);
            reportsToSave.clear();
        }
        if (!revisionsToSave.isEmpty()) {
            revisionRepository.saveAll(revisionsToSave);
            revisionsToSave.clear();
        }
    }

    private SourceReportRevision createRevision(SourceReport report, NormalizedReportDto dto, int revNumber, Instant now) {
        SourceReportRevision rev = new SourceReportRevision();
        rev.setId(UUID.randomUUID());
        rev.setSourceReport(report);
        rev.setRevisionNumber(revNumber);
        rev.setOccurredAt(dto.getOccurredAt());
        rev.setLatitude(dto.getLatitude());
        rev.setLongitude(dto.getLongitude());
        rev.setDepthKm(dto.getDepthKm());
        rev.setMagnitudeValue(dto.getMagnitudeValue());
        rev.setMagnitudeType(dto.getMagnitudeType());
        rev.setLocationText(dto.getLocationText());
        rev.setCountry(dto.getCountry());
        rev.setProvince(dto.getProvince());
        rev.setDistrict(dto.getDistrict());
        rev.setNeighborhood(dto.getNeighborhood());
        rev.setSearchText(TurkishTextNormalizer.buildSearchText(dto.getLocationText(), dto.getProvince(), dto.getDistrict()));
        rev.setSourcePayloadHash(dto.getSourcePayloadHash());
        rev.setNormalizedHash(dto.getNormalizedHash());
        rev.setObservedAt(now);
        rev.setSolutionQuality(dto.getSolutionQuality());
        rev.setMagMd(dto.getMagMd());
        rev.setMagMl(dto.getMagMl());
        rev.setMagMw(dto.getMagMw());
        return rev;
    }
}
