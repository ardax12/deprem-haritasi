package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.model.dto.KoeriRawEventDto;
import com.ag.deprem.model.entity.EventGroup;
import com.ag.deprem.model.entity.EventGroupMember;
import com.ag.deprem.model.entity.EventMatch;
import com.ag.deprem.repository.EventGroupMemberRepository;
import com.ag.deprem.repository.EventGroupRepository;
import com.ag.deprem.repository.EventMatchRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class EventMatchingServiceTest {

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

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        memberRepository.deleteAll();
        groupRepository.deleteAll();
        matchRepository.deleteAll();
        reportRepository.deleteAll();
    }

    @Test
    void testAutoMatchBetweenAfadAndKoeriForSameEarthquake() {
        // AFAD event: Adana Cukurova at 2026-10-14 11:39:45 UTC, lat 37.1270, lon 35.0500, Mag 2.2 ML
        AfadRawEventDto afad = new AfadRawEventDto();
        afad.setEventId("afad-1001");
        afad.setDate("2026-10-14T11:39:45");
        afad.setLatitude("37.1270");
        afad.setLongitude("35.0500");
        afad.setDepth("10.0");
        afad.setMagnitude("2.2");
        afad.setType("ML");
        afad.setLocation("Cukurova (Adana)");
        afad.setProvince("Adana");
        afad.setDistrict("Cukurova");

        // KOERI event: Adana Cukurova at 14:39:40 TRT (11:39:40 UTC), lat 37.1263, lon 35.0497 (time delta 5s, distance ~0.1 km)
        KoeriRawEventDto koeri = new KoeriRawEventDto(
                "2026.10.14", "14:39:40", "37.1263", "35.0497", "11.2",
                null, "2.1", null, "BOZCALAR-CUKUROVA (ADANA)", "İlksel", "line"
        );

        // 1. Ingest AFAD first
        ingestionService.ingestAfadEvents(List.of(afad));

        // 2. Ingest KOERI second
        ingestionService.ingestKoeriEvents(List.of(koeri));

        assertEquals(2, reportRepository.count(), "Two reports should be in DB (AFAD and KOERI)");

        // 3. Verify match created with AUTO_MATCHED
        List<EventMatch> matches = matchRepository.findByStatus("AUTO_MATCHED");
        assertEquals(1, matches.size(), "Should produce exactly 1 AUTO_MATCHED pair");

        EventMatch match = matches.get(0);
        assertTrue(match.getScore() >= 0.70, "Score should exceed auto-match threshold");
        assertTrue(match.getTimeDeltaSeconds() <= 10, "Time delta should be small (~5s)");
        assertTrue(match.getDistanceKm() < 1.0, "Distance should be very close (< 1km)");

        // 4. Verify unified EventGroup created and both reports linked
        assertEquals(1, groupRepository.count(), "Should create 1 unified EventGroup");
        EventGroup group = groupRepository.findAll().get(0);
        assertEquals("AUTO_CONFIRMED", group.getStatus());

        List<EventGroupMember> members = memberRepository.findByEventGroupId(group.getId());
        assertEquals(2, members.size(), "EventGroup must have both AFAD and KOERI members");
    }

    @Test
    void testNoMatchWhenExceedingThreshold() {
        // AFAD event in Izmir at 10:00:00 UTC
        AfadRawEventDto afad = new AfadRawEventDto();
        afad.setEventId("afad-1002");
        afad.setDate("2026-10-14T10:00:00");
        afad.setLatitude("38.42");
        afad.setLongitude("27.14");
        afad.setDepth("10.0");
        afad.setMagnitude("3.0");
        afad.setType("ML");
        afad.setLocation("Izmir");

        // KOERI event in Van (hundreds of km away)
        KoeriRawEventDto koeri = new KoeriRawEventDto(
                "2026.10.14", "13:00:00", "38.50", "43.38", "10.0",
                null, "3.0", null, "TUSBA (VAN)", "İlksel", "line"
        );

        ingestionService.ingestAfadEvents(List.of(afad));
        ingestionService.ingestKoeriEvents(List.of(koeri));

        assertEquals(0, matchRepository.count(), "No match candidate should be created for distant events");
        assertEquals(0, groupRepository.count(), "No event group should be created");
    }

    @Test
    void testSameSourceNeverMatches() {
        // Two AFAD events close in time and space
        AfadRawEventDto afad1 = new AfadRawEventDto();
        afad1.setEventId("afad-1003");
        afad1.setDate("2026-10-14T10:00:00");
        afad1.setLatitude("38.42");
        afad1.setLongitude("27.14");
        afad1.setMagnitude("3.0");
        afad1.setType("ML");

        AfadRawEventDto afad2 = new AfadRawEventDto();
        afad2.setEventId("afad-1004");
        afad2.setDate("2026-10-14T10:00:05");
        afad2.setLatitude("38.42");
        afad2.setLongitude("27.14");
        afad2.setMagnitude("3.1");
        afad2.setType("ML");

        ingestionService.ingestAfadEvents(List.of(afad1, afad2));

        assertEquals(0, matchRepository.count(), "Reports from the same source must never match each other");
    }

    @Test
    void testRevisionDivergenceDissolvesOrphanedOneMemberEventGroup() {
        AfadRawEventDto afad = new AfadRawEventDto();
        afad.setEventId("afad-rev-1");
        afad.setDate("2026-10-14T11:39:45");
        afad.setLatitude("37.1270");
        afad.setLongitude("35.0500");
        afad.setDepth("10.0");
        afad.setMagnitude("3.1");
        afad.setType("ML");
        afad.setLocation("Cukurova (Adana)");

        KoeriRawEventDto koeri = new KoeriRawEventDto(
                "2026.10.14", "14:39:45", "37.1270", "35.0500", "10.0",
                null, "3.1", null, "CUKUROVA (ADANA)", "İlksel", "line"
        );

        ingestionService.ingestAfadEvents(List.of(afad));
        ingestionService.ingestKoeriEvents(List.of(koeri));

        assertEquals(1, matchRepository.findByStatus("AUTO_MATCHED").size());
        assertEquals(1, groupRepository.count());

        // AFAD revises the event far away (> 500 km), breaking the match
        AfadRawEventDto afadMoved = new AfadRawEventDto();
        afadMoved.setEventId("afad-rev-1");
        afadMoved.setDate("2026-10-14T11:39:45");
        afadMoved.setLatitude("41.0000");
        afadMoved.setLongitude("29.0000");
        afadMoved.setDepth("12.0");
        afadMoved.setMagnitude("3.4");
        afadMoved.setType("ML");
        afadMoved.setLocation("Istanbul");

        ingestionService.ingestAfadEvents(List.of(afadMoved));

        assertEquals(0, matchRepository.findByStatus("AUTO_MATCHED").size(),
                "Broken match must be SUPERSEDED");
        assertEquals(0, groupRepository.count(),
                "Orphaned 1-member EventGroup must be dissolved");
        assertEquals(0, memberRepository.count(),
                "Orphaned EventGroupMember must be removed");
    }

    @Test
    void testOneToOneAutoMatchInvariantSupersedesStalePartnerWhenBetterMatchArrives() {
        // First AFAD event at 11:39:00, ~25 km away from KOERI
        AfadRawEventDto afadWeak = new AfadRawEventDto();
        afadWeak.setEventId("afad-weak");
        afadWeak.setDate("2026-10-14T11:39:00");
        afadWeak.setLatitude("37.2500");
        afadWeak.setLongitude("35.1500");
        afadWeak.setDepth("10.0");
        afadWeak.setMagnitude("3.0");
        afadWeak.setType("ML");
        afadWeak.setLocation("Adana North");

        // KOERI event at 11:39:25 UTC (14:39:25 TRT)
        KoeriRawEventDto koeri = new KoeriRawEventDto(
                "2026.10.14", "14:39:25", "37.1270", "35.0500", "10.0",
                null, "3.0", null, "CUKUROVA (ADANA)", "İlksel", "line"
        );

        ingestionService.ingestAfadEvents(List.of(afadWeak));
        ingestionService.ingestKoeriEvents(List.of(koeri));
        assertEquals(1, matchRepository.findByStatus("AUTO_MATCHED").size());

        // Now a near-identical AFAD event arrives for the exact KOERI timestamp & epicenter
        AfadRawEventDto afadExact = new AfadRawEventDto();
        afadExact.setEventId("afad-exact");
        afadExact.setDate("2026-10-14T11:39:25");
        afadExact.setLatitude("37.1270");
        afadExact.setLongitude("35.0500");
        afadExact.setDepth("10.0");
        afadExact.setMagnitude("3.0");
        afadExact.setType("ML");
        afadExact.setLocation("Cukurova (Adana)");

        ingestionService.ingestAfadEvents(List.of(afadExact));

        List<EventMatch> activeAutoMatches = matchRepository.findByStatus("AUTO_MATCHED");
        assertEquals(1, activeAutoMatches.size(),
                "Strict 1:1 invariant: KOERI must have only one active AUTO_MATCHED partner");
        var exactReport = reportRepository.findBySourceAndSourceEventId("AFAD", "afad-exact").orElseThrow();
        List<EventMatch> exactMatches = matchRepository.findActiveMatchesByReportIds(List.of(exactReport.getId()));
        assertEquals(1, exactMatches.size(),
                "Active match must point to the stronger afad-exact report");
        assertEquals(1, groupRepository.count(), "Only 1 unified EventGroup should remain");
        assertEquals(2, memberRepository.count(), "Unified EventGroup must have exactly 2 members");
    }

    @Test
    void testAmbiguousCandidatesWithinScoreMarginRequireReview() {
        // Two almost identical AFAD events 1 second apart at the exact same epicenter
        AfadRawEventDto afad1 = new AfadRawEventDto();
        afad1.setEventId("afad-ambig-1");
        afad1.setDate("2026-10-14T11:39:44");
        afad1.setLatitude("37.1270");
        afad1.setLongitude("35.0500");
        afad1.setDepth("10.0");
        afad1.setMagnitude("3.2");
        afad1.setType("ML");
        afad1.setLocation("Cukurova (Adana)");

        AfadRawEventDto afad2 = new AfadRawEventDto();
        afad2.setEventId("afad-ambig-2");
        afad2.setDate("2026-10-14T11:39:46");
        afad2.setLatitude("37.1270");
        afad2.setLongitude("35.0500");
        afad2.setDepth("10.0");
        afad2.setMagnitude("3.2");
        afad2.setType("ML");
        afad2.setLocation("Cukurova (Adana)");

        // KOERI event equidistant between both AFAD candidates (1s away from each)
        KoeriRawEventDto koeri = new KoeriRawEventDto(
                "2026.10.14", "14:39:45", "37.1270", "35.0500", "10.0",
                null, "3.2", null, "CUKUROVA (ADANA)", "İlksel", "line"
        );

        ingestionService.ingestAfadEvents(List.of(afad1, afad2));
        ingestionService.ingestKoeriEvents(List.of(koeri));

        assertEquals(0, matchRepository.findByStatus("AUTO_MATCHED").size(),
                "Ambiguous candidates within scoreMargin must not auto-match");
        assertEquals(2, matchRepository.findByStatus("REVIEW_REQUIRED").size(),
                "Both tied candidates should be flagged REVIEW_REQUIRED");
        assertEquals(0, groupRepository.count(), "No EventGroup should be created for ambiguous matches");
    }

    @Test
    void testEventGroupMetadataRefreshesAndTruncatesLongTitleOnRevision() {
        AfadRawEventDto afad = new AfadRawEventDto();
        afad.setEventId("afad-meta-1");
        afad.setDate("2026-10-14T11:39:45");
        afad.setLatitude("37.1270");
        afad.setLongitude("35.0500");
        afad.setDepth("10.0");
        afad.setMagnitude("3.1");
        afad.setType("ML");
        afad.setLocation("Cukurova (Adana)");

        KoeriRawEventDto koeri = new KoeriRawEventDto(
                "2026.10.14", "14:39:45", "37.1270", "35.0500", "10.0",
                null, "3.1", null, "CUKUROVA (ADANA)", "İlksel", "line"
        );

        ingestionService.ingestAfadEvents(List.of(afad));
        ingestionService.ingestKoeriEvents(List.of(koeri));

        EventGroup initialGroup = groupRepository.findAll().get(0);
        assertEquals(3.1, initialGroup.getPreferredMagnitudeValue());

        // AFAD revises magnitude to 3.4 with a >256-char location string
        String longPlace = "Cukurova-" + "A".repeat(300) + " (Adana)";
        AfadRawEventDto afadRevised = new AfadRawEventDto();
        afadRevised.setEventId("afad-meta-1");
        afadRevised.setDate("2026-10-14T11:39:45");
        afadRevised.setLatitude("37.1270");
        afadRevised.setLongitude("35.0500");
        afadRevised.setDepth("11.0");
        afadRevised.setMagnitude("3.4");
        afadRevised.setType("ML");
        afadRevised.setLocation(longPlace);

        ingestionService.ingestAfadEvents(List.of(afadRevised));

        assertEquals(1, groupRepository.count());
        EventGroup updatedGroup = groupRepository.findAll().get(0);
        assertEquals(3.4, updatedGroup.getPreferredMagnitudeValue(),
                "EventGroup preferredMagnitudeValue must refresh when primary AFAD revision updates");
        assertNotNull(updatedGroup.getTitle());
        assertTrue(updatedGroup.getTitle().length() <= 256,
                "EventGroup title must be truncated safely to <= 256 chars");
    }
}
