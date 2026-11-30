package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.model.dto.ArchiveManifestDto;
import com.ag.deprem.model.dto.KoeriRawEventDto;
import com.ag.deprem.repository.ArchiveManifestRepository;
import com.ag.deprem.repository.EventGroupMemberRepository;
import com.ag.deprem.repository.EventGroupRepository;
import com.ag.deprem.repository.EventMatchRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
class DataRetentionIntegrationTest {

    private static final DateTimeFormatter AFAD_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter KOERI_DATE_FMT = DateTimeFormatter.ofPattern("yyyy.MM.dd").withZone(ZoneOffset.ofHours(3));
    private static final DateTimeFormatter KOERI_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.ofHours(3));

    @Autowired
    private IngestionService ingestionService;

    @Autowired
    private SourceReportRepository reportRepository;

    @Autowired
    private SourceReportRevisionRepository revisionRepository;

    @Autowired
    private EventMatchRepository matchRepository;

    @Autowired
    private EventGroupRepository groupRepository;

    @Autowired
    private EventGroupMemberRepository memberRepository;

    @Autowired
    private ArchiveManifestRepository manifestRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CacheEvictionService cacheEvictionService;

    @Autowired
    private tools.jackson.databind.ObjectMapper objectMapper;

    @BeforeEach
    @AfterEach
    void cleanDb() {
        memberRepository.deleteAll();
        groupRepository.deleteAll();
        matchRepository.deleteAll();
        reportRepository.deleteAll();
        manifestRepository.deleteAll();
    }

    private void seedExpiredMatchedPairAndRecentEvent() {
        Instant oldTime = Instant.now().minus(45, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant recentTime = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);

        AfadRawEventDto oldAfad = new AfadRawEventDto();
        oldAfad.setEventId("afad-old-1");
        oldAfad.setDate(AFAD_FMT.format(oldTime));
        oldAfad.setLatitude("38.42");
        oldAfad.setLongitude("27.14");
        oldAfad.setDepth("10.0");
        oldAfad.setMagnitude("3.5");
        oldAfad.setType("ML");
        oldAfad.setLocation("Bornova (Izmir)");

        KoeriRawEventDto oldKoeri = new KoeriRawEventDto(
                KOERI_DATE_FMT.format(oldTime),
                KOERI_TIME_FMT.format(oldTime),
                "38.42", "27.14", "10.0",
                null, "3.5", null, "BORNOVA (IZMIR)", "İlksel", "raw"
        );

        AfadRawEventDto recentAfad = new AfadRawEventDto();
        recentAfad.setEventId("afad-recent-1");
        recentAfad.setDate(AFAD_FMT.format(recentTime));
        recentAfad.setLatitude("41.01");
        recentAfad.setLongitude("28.97");
        recentAfad.setDepth("9.0");
        recentAfad.setMagnitude("2.8");
        recentAfad.setType("ML");
        recentAfad.setLocation("Silivri (Istanbul)");

        ingestionService.ingestAfadEvents(List.of(oldAfad, recentAfad));
        ingestionService.ingestKoeriEvents(List.of(oldKoeri));
    }

    @Test
    void dryRunLeavesAllReportsAndGroupsUntouched(@TempDir Path tempArchiveDir) throws Exception {
        seedExpiredMatchedPairAndRecentEvent();
        assertEquals(3, reportRepository.count());
        assertEquals(1, groupRepository.count());

        ArchiveExporterService exporter = new ArchiveExporterService(
                revisionRepository, manifestRepository, matchRepository, objectMapper, tempArchiveDir.toString());
        DataRetentionService retention = new DataRetentionService(
                reportRepository, revisionRepository, exporter, groupRepository,
                transactionManager, cacheEvictionService, 30, true, true);

        retention.cleanupOldReports();

        assertEquals(3, reportRepository.count());
        assertEquals(1, groupRepository.count());
        assertEquals(0, manifestRepository.count());
        try (var files = Files.list(tempArchiveDir)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void verifiedExportPurgesExpiredReportsAndEmptyGroupsWhilePreservingRecentData(@TempDir Path tempArchiveDir) {
        seedExpiredMatchedPairAndRecentEvent();
        assertEquals(3, reportRepository.count());
        assertEquals(1, groupRepository.count());

        ArchiveExporterService exporter = new ArchiveExporterService(
                revisionRepository, manifestRepository, matchRepository, objectMapper, tempArchiveDir.toString());
        DataRetentionService retention = new DataRetentionService(
                reportRepository, revisionRepository, exporter, groupRepository,
                transactionManager, cacheEvictionService, 30, true, false);

        retention.cleanupOldReports();

        assertEquals(1, reportRepository.count(), "Only the recent AFAD event must remain");
        assertTrue(reportRepository.findBySourceAndSourceEventId("AFAD", "afad-recent-1").isPresent());
        assertEquals(0, groupRepository.count(), "Now-empty EventGroup must be purged");
        assertEquals(0, memberRepository.count());
        assertEquals(1, manifestRepository.count(), "Verified archive manifest must be recorded");
        assertTrue(Boolean.TRUE.equals(manifestRepository.findAll().get(0).getVerified()));
    }

    @Test
    void failedArchiveVerificationRollsBackTransactionAndKeepsExpiredReports() {
        seedExpiredMatchedPairAndRecentEvent();
        assertEquals(3, reportRepository.count());
        assertEquals(1, groupRepository.count());

        ArchiveExporterService failingExporter = mock(ArchiveExporterService.class);
        ArchiveManifestDto unverified = new ArchiveManifestDto(
                UUID.randomUUID(), "retention-bad", Instant.now().minus(50, ChronoUnit.DAYS),
                Instant.now().minus(30, ChronoUnit.DAYS), 2L, Instant.now(),
                "bad-checksum", "2.0", "AFAD,KOERI", false, "/archive/retention-bad.json");
        when(failingExporter.exportArchive(any(Instant.class), any(Instant.class), anyString()))
                .thenReturn(unverified);

        DataRetentionService retention = new DataRetentionService(
                reportRepository, revisionRepository, failingExporter, groupRepository,
                transactionManager, cacheEvictionService, 30, true, false);

        retention.cleanupOldReports();

        assertEquals(3, reportRepository.count(), "Expired reports must stay intact when export verification fails");
        assertEquals(1, groupRepository.count(), "EventGroup must stay intact on rollback");
    }
}
