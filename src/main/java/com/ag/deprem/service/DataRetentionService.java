package com.ag.deprem.service;

import com.ag.deprem.model.dto.ArchiveManifestDto;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.EventGroupRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@ConditionalOnProperty(name = "app.retention.enabled", havingValue = "true", matchIfMissing = true)
public class DataRetentionService {

    private static final Logger log = LoggerFactory.getLogger(DataRetentionService.class);
    static final int DELETE_BATCH_SIZE = 500;

    private final SourceReportRepository sourceReportRepository;
    private final SourceReportRevisionRepository revisionRepository;
    private final ArchiveExporterService archiveExporterService;
    private final EventGroupRepository eventGroupRepository;
    private final TransactionTemplate transactionTemplate;
    private final CacheEvictionService cacheEvictionService;
    private final int retentionDays;
    private final boolean autoExportBeforeCleanup;
    private final boolean dryRun;

    public DataRetentionService(SourceReportRepository sourceReportRepository,
                                SourceReportRevisionRepository revisionRepository,
                                ArchiveExporterService archiveExporterService,
                                EventGroupRepository eventGroupRepository,
                                int retentionDays,
                                boolean autoExportBeforeCleanup,
                                boolean dryRun) {
        this(sourceReportRepository, revisionRepository, archiveExporterService, eventGroupRepository,
                null, null, retentionDays, autoExportBeforeCleanup, dryRun);
    }

    @Autowired
    public DataRetentionService(SourceReportRepository sourceReportRepository,
                                SourceReportRevisionRepository revisionRepository,
                                ArchiveExporterService archiveExporterService,
                                EventGroupRepository eventGroupRepository,
                                PlatformTransactionManager transactionManager,
                                CacheEvictionService cacheEvictionService,
                                @Value("${app.retention.days:30}") int retentionDays,
                                @Value("${app.archive.auto-export-before-cleanup:true}") boolean autoExportBeforeCleanup,
                                @Value("${app.retention.dry-run:false}") boolean dryRun) {
        this.sourceReportRepository = sourceReportRepository;
        this.revisionRepository = revisionRepository;
        this.archiveExporterService = archiveExporterService;
        this.eventGroupRepository = eventGroupRepository;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
        this.cacheEvictionService = cacheEvictionService;
        this.retentionDays = retentionDays;
        this.autoExportBeforeCleanup = autoExportBeforeCleanup;
        this.dryRun = dryRun;
    }

    // Run every day at 03:00 UTC
    @Scheduled(cron = "${app.retention.cron:0 0 3 * * *}", zone = "UTC")
    public void cleanupOldReports() {
        Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
        log.info("Running data retention check for events occurred before {} ({} days retention window, dryRun={})",
                cutoff, retentionDays, dryRun);

        try {
            int deletedReports = executeInTransaction(() -> cleanupInTransaction(cutoff));
            if (deletedReports > 0 && cacheEvictionService != null) {
                cacheEvictionService.evictAllEarthquakeCaches();
            }
        } catch (Exception e) {
            log.error("Error during data retention cleanup: {}", e.getMessage(), e);
        }
    }

    private int cleanupInTransaction(Instant cutoff) {
        List<SourceReportRevision> expiredRevisions = revisionRepository.findCurrentRevisionsOccurredBefore(cutoff);
        if (expiredRevisions.isEmpty()) {
            log.info("Data retention check: no expired events found prior to {}", cutoff);
            return 0;
        }

        Set<UUID> oldReportIds = expiredRevisions.stream()
                .map(revision -> revision.getSourceReport().getId())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        Instant minOccurredAt = expiredRevisions.stream()
                .map(SourceReportRevision::getOccurredAt)
                .min(Instant::compareTo)
                .orElse(cutoff.minus(7, ChronoUnit.DAYS));

        if (dryRun) {
            log.info("Data retention [DRY-RUN]: Would export & purge {} reports ({} revisions) from {} to {}. Skipping deletion.",
                    oldReportIds.size(), expiredRevisions.size(), minOccurredAt, cutoff);
            return 0;
        }

        if (autoExportBeforeCleanup) {
            String shardVersion = "retention-" + cutoff.toEpochMilli();
            log.info("Auto-exporting and verifying archive shard before cleanup: {} [{} to {}]",
                    shardVersion, minOccurredAt, cutoff);

            ArchiveManifestDto manifest = archiveExporterService.exportArchive(minOccurredAt, cutoff, shardVersion);
            if (manifest == null || !Boolean.TRUE.equals(manifest.getVerified())) {
                log.error("ABORTING RETENTION PURGE: Archive export verification failed for shard '{}'", shardVersion);
                throw new IllegalStateException("Retention abort: unverified archive shard " + shardVersion);
            }

            log.info("Archive shard '{}' verified successfully (records: {}, checksum: {}). Proceeding with database cleanup.",
                    shardVersion, manifest.getRecordCount(), manifest.getChecksum());
        }

        int deletedReports = deleteInBatches(oldReportIds);
        int purgedGroups = eventGroupRepository.deleteEmptyGroups();
        log.info("Data retention cleanup completed: safely removed {} old reports, their revisions, and {} empty event groups.",
                deletedReports, purgedGroups);
        return deletedReports;
    }

    private int deleteInBatches(Set<UUID> reportIds) {
        if (reportIds.size() <= DELETE_BATCH_SIZE) {
            return sourceReportRepository.deleteByIdIn(reportIds);
        }
        List<UUID> idList = new ArrayList<>(reportIds);
        int totalDeleted = 0;
        for (int i = 0; i < idList.size(); i += DELETE_BATCH_SIZE) {
            int end = Math.min(i + DELETE_BATCH_SIZE, idList.size());
            Set<UUID> batch = new LinkedHashSet<>(idList.subList(i, end));
            totalDeleted += sourceReportRepository.deleteByIdIn(batch);
        }
        return totalDeleted;
    }

    private int executeInTransaction(java.util.function.IntSupplier action) {
        if (transactionTemplate != null) {
            Integer result = transactionTemplate.execute(status -> action.getAsInt());
            return result != null ? result : 0;
        }
        return action.getAsInt();
    }
}
