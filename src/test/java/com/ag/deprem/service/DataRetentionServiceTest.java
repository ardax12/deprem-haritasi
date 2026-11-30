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
}
