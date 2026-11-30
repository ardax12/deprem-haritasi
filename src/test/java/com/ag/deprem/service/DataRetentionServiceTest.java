package com.ag.deprem.service;

import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.EventGroupRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DataRetentionServiceTest {

    @Test
    void deletesExpiredReportIdsInOneCall() {
        SourceReportRepository reports = mock(SourceReportRepository.class);
        SourceReportRevisionRepository revisions = mock(SourceReportRevisionRepository.class);
        EventGroupRepository groups = mock(EventGroupRepository.class);
        DataRetentionService retention = new DataRetentionService(
                reports, revisions, mock(ArchiveExporterService.class), groups, 30, false, false);
        UUID reportId = UUID.randomUUID();
        SourceReport report = new SourceReport();
        report.setId(reportId);
        SourceReportRevision revision = new SourceReportRevision();
        revision.setSourceReport(report);
        revision.setOccurredAt(Instant.parse("2020-01-01T00:00:00Z"));
        when(revisions.findCurrentRevisionsOccurredBefore(any(Instant.class))).thenReturn(List.of(revision));

        retention.cleanupOldReports();

        verify(reports).deleteByIdIn(Set.of(reportId));
        verifyNoMoreInteractions(reports);
        verify(groups).deleteEmptyGroups();
    }

    @Test
    void chunksLargeDeletionsAndEvictsCachesWithoutDuplicateVerify() {
        SourceReportRepository reports = mock(SourceReportRepository.class);
        SourceReportRevisionRepository revisions = mock(SourceReportRevisionRepository.class);
        ArchiveExporterService exporter = mock(ArchiveExporterService.class);
        EventGroupRepository groups = mock(EventGroupRepository.class);
        CacheEvictionService cacheEviction = mock(CacheEvictionService.class);

        DataRetentionService retention = new DataRetentionService(
                reports, revisions, exporter, groups, null, cacheEviction, 30, true, false);

        List<SourceReportRevision> expired = new java.util.ArrayList<>();
        for (int i = 0; i < DataRetentionService.DELETE_BATCH_SIZE + 5; i++) {
            SourceReport report = new SourceReport();
            report.setId(UUID.randomUUID());
            SourceReportRevision revision = new SourceReportRevision();
            revision.setSourceReport(report);
            revision.setOccurredAt(Instant.parse("2020-01-01T00:00:00Z"));
            expired.add(revision);
        }

        when(revisions.findCurrentRevisionsOccurredBefore(any(Instant.class))).thenReturn(expired);
        com.ag.deprem.model.dto.ArchiveManifestDto manifest = new com.ag.deprem.model.dto.ArchiveManifestDto(
                UUID.randomUUID(), "retention-test", Instant.parse("2020-01-01T00:00:00Z"),
                Instant.parse("2020-01-02T00:00:00Z"), (long) expired.size(), Instant.now(),
                "abc", "2.0", "AFAD,KOERI", true, "/archive/retention-test.json");
        when(exporter.exportArchive(any(Instant.class), any(Instant.class), any(String.class))).thenReturn(manifest);
        when(reports.deleteByIdIn(any())).thenAnswer(inv -> ((java.util.Collection<?>) inv.getArgument(0)).size());

        retention.cleanupOldReports();

        verify(exporter).exportArchive(any(Instant.class), any(Instant.class), any(String.class));
        verifyNoMoreInteractions(exporter);
        org.mockito.Mockito.verify(reports, org.mockito.Mockito.times(2)).deleteByIdIn(any());
        verify(groups).deleteEmptyGroups();
        verify(cacheEviction).evictAllEarthquakeCaches();
    }
}
