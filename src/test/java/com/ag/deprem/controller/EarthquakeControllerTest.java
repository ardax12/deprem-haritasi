package com.ag.deprem.controller;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.service.IngestionService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class EarthquakeControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @Autowired
    private IngestionService ingestionService;

    private ObjectMapper objectMapper;

    @Autowired
    private com.ag.deprem.repository.SourceReportRepository reportRepository;

    @BeforeEach
    void setUp() throws Exception {
        reportRepository.deleteAll();
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(new ShallowEtagHeaderFilter())
                .build();
        objectMapper = new ObjectMapper();
        try (InputStream is = getClass().getResourceAsStream("/fixtures/afad/afad_sample_events.json")) {
            List<AfadRawEventDto> samples = objectMapper.readValue(is, new TypeReference<>() {});
            ingestionService.ingestAfadEvents(samples);
        }
    }

    @Test
    void testListEarthquakesReturns200AndETag() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(header().exists("ETag"))
                .andExpect(header().string("Cache-Control", "max-age=60, public, s-maxage=30, stale-while-revalidate=180"))
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.freshness.source").value("ALL"))
                .andExpect(jsonPath("$.page.size").exists())
                .andReturn();

        String etag = result.getResponse().getHeader("ETag");
        assertNotNull(etag);

        // Test If-None-Match returns 304 Not Modified
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .header("If-None-Match", etag))
                .andExpect(status().isNotModified());
    }

    @Test
    void testFilterByMinMagnitude() throws Exception {
        // Event 731199 has mag 2.1, Event 731198 has mag 1.4
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("minMagnitude", "2.0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("afad:731199"));
    }

    @Test
    void testFilterByBbox() throws Exception {
        // Event 731199 is around lat 37.77, lon 36.15 (Adana)
        // Bbox covering Adana: west=35.0, south=36.0, east=37.0, north=39.0
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("bbox", "35.0,36.0,37.0,39.0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("afad:731199"));
    }

    @Test
    void testFilterByPlace() throws Exception {
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("place", "Adana"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("afad:731199"));
    }

    @Test
    void testFilterByPlaceTurkishCharacters() throws Exception {
        AfadRawEventDto izmirEvent = new AfadRawEventDto();
        izmirEvent.setEventId("731201");
        izmirEvent.setDate("2026-10-12T05:00:00");
        izmirEvent.setLatitude("38.4237");
        izmirEvent.setLongitude("27.1428");
        izmirEvent.setDepth("10.0");
        izmirEvent.setMagnitude("3.2");
        izmirEvent.setType("Mw");
        izmirEvent.setLocation("Bornova (İzmir)");
        izmirEvent.setProvince("İzmir");
        izmirEvent.setDistrict("Bornova");
        izmirEvent.setCountry("Türkiye");

        AfadRawEventDto igdirEvent = new AfadRawEventDto();
        igdirEvent.setEventId("731202");
        igdirEvent.setDate("2026-10-12T06:00:00");
        igdirEvent.setLatitude("39.9196");
        igdirEvent.setLongitude("44.0450");
        igdirEvent.setDepth("8.5");
        igdirEvent.setMagnitude("2.5");
        igdirEvent.setType("ML");
        igdirEvent.setLocation("Aralık (Iğdır)");
        igdirEvent.setProvince("Iğdır");
        igdirEvent.setDistrict("Aralık");
        igdirEvent.setCountry("Türkiye");

        ingestionService.ingestAfadEvents(List.of(izmirEvent, igdirEvent));

        // Test searching İzmir with various Turkish and Latin letter variations
        for (String search : List.of("İzmir", "izmir", "İZMİR", "IZMIR")) {
            mockMvc.perform(get("/api/v1/earthquakes")
                            .param("start", "2026-10-11T00:00:00Z")
                            .param("end", "2026-10-13T00:00:00Z")
                            .param("place", search))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value("afad:731201"));
        }

        // Test searching Iğdır with various Turkish and Latin letter variations
        for (String search : List.of("Iğdır", "ığdır", "IĞDIR")) {
            mockMvc.perform(get("/api/v1/earthquakes")
                            .param("start", "2026-10-11T00:00:00Z")
                            .param("end", "2026-10-13T00:00:00Z")
                            .param("place", search))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value("afad:731202"));
        }
    }

    @Test
    void testFilterByMagnitudeType() throws Exception {
        AfadRawEventDto mwEvent = new AfadRawEventDto();
        mwEvent.setEventId("731203");
        mwEvent.setDate("2026-10-12T07:00:00");
        mwEvent.setLatitude("38.0");
        mwEvent.setLongitude("27.0");
        mwEvent.setDepth("10.0");
        mwEvent.setMagnitude("4.5");
        mwEvent.setType("Mw");
        mwEvent.setLocation("Ege Denizi");
        mwEvent.setCountry("Türkiye");

        ingestionService.ingestAfadEvents(List.of(mwEvent));

        // Filter ML should find existing ML events and not the Mw event
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("magnitudeType", "ML"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));

        // Filter Mw should find the Mw event
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("magnitudeType", "Mw"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("afad:731203"));

        // Filter MD should find 0 events
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("magnitudeType", "MD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void testInvalidBboxReturns400ProblemDetail() throws Exception {
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("bbox", "invalid,coords"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"))
                .andExpect(jsonPath("$.detail").value("bbox must contain 4 comma-separated values: west,south,east,north"));
    }

    @Test
    void testGetEarthquakeDetailSuccessAndNotFound() throws Exception {
        // Success
        mockMvc.perform(get("/api/v1/earthquakes/afad:731199"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.id").value("afad:731199"))
                .andExpect(jsonPath("$.history").isArray());

        // Not Found
        mockMvc.perform(get("/api/v1/earthquakes/afad:non-existent"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Kayıt Bulunamadı"));
    }

    @Test
    void testGetStatusReturns200() throws Exception {
        mockMvc.perform(get("/api/v1/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application").value("available"))
                .andExpect(jsonPath("$.mode").value("live"))
                .andExpect(jsonPath("$.sources[0].name").value("AFAD"))
                .andExpect(jsonPath("$.sources[0].status").exists());
    }

    @Test
    void testTypeMismatchReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("minMagnitude", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Parametre Tipi Uyuşmazlığı"));
    }

    @Test
    void testMalformedDateReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "not-a-valid-date"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Parametre Tipi Uyuşmazlığı"));
    }

    @Test
    void testOverlongPlaceReturns400() throws Exception {
        String longPlace = "A".repeat(105);
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("place", longPlace))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"));
    }

    @Autowired
    private jakarta.persistence.EntityManagerFactory entityManagerFactory;

    @Autowired
    private com.ag.deprem.service.CacheEvictionService cacheEvictionService;

    @Test
    void testListEarthquakesAvoidsNPlusOneAndUsesCaffeineCache() throws Exception {
        // Seed 6 additional events so N+1 would execute >= 8 statements
        List<AfadRawEventDto> extra = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            AfadRawEventDto ev = new AfadRawEventDto();
            ev.setEventId("73900" + i);
            ev.setDate("2026-10-12T08:0" + i + ":00");
            ev.setLatitude("38.5");
            ev.setLongitude("27.5");
            ev.setDepth("10.0");
            ev.setMagnitude("2." + (i + 1));
            ev.setType("ML");
            ev.setLocation("Manisa");
            ev.setCountry("Türkiye");
            extra.add(ev);
        }
        ingestionService.ingestAfadEvents(extra);
        cacheEvictionService.evictAllEarthquakeCaches();

        org.hibernate.stat.Statistics stats = entityManagerFactory
                .unwrap(org.hibernate.SessionFactory.class)
                .getStatistics();
        boolean prevEnabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            // Cold call: 1 joined revision+report query + 1 active-matches query (+ optional count query) <= 3 SQL statements
            stats.clear();
            mockMvc.perform(get("/api/v1/earthquakes")
                            .param("start", "2026-10-11T00:00:00Z")
                            .param("end", "2026-10-13T00:00:00Z"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(8));

            long coldQueries = stats.getPrepareStatementCount();
            assertTrue(coldQueries <= 3,
                    "Expected <= 3 SQL statements (no N+1) for 8 items, got " + coldQueries);

            // Warm call: must hit Caffeine cache with 0 SQL queries
            stats.clear();
            mockMvc.perform(get("/api/v1/earthquakes")
                            .param("start", "2026-10-11T00:00:00Z")
                            .param("end", "2026-10-13T00:00:00Z"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(8));
            assertEquals(0, stats.getPrepareStatementCount(),
                    "Expected 0 SQL statements on warm Caffeine cache hit");

            // Ingesting a new event must evict the cache automatically
            AfadRawEventDto newest = new AfadRawEventDto();
            newest.setEventId("739999");
            newest.setDate("2026-10-12T09:00:00");
            newest.setLatitude("38.6");
            newest.setLongitude("27.6");
            newest.setDepth("9.0");
            newest.setMagnitude("3.5");
            newest.setType("ML");
            newest.setLocation("İzmir");
            newest.setCountry("Türkiye");
            ingestionService.ingestAfadEvents(List.of(newest));

            mockMvc.perform(get("/api/v1/earthquakes")
                            .param("start", "2026-10-11T00:00:00Z")
                            .param("end", "2026-10-13T00:00:00Z"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(9));
        } finally {
            stats.setStatisticsEnabled(prevEnabled);
        }
    }

    @Test
    void testPlaceFilterEscapesLikeWildcardsAndCapsWindowAndPage() throws Exception {
        // '%' and '_' must be matched literally, not as SQL wildcards
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("place", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));

        // Window exceeding 90 days -> 400
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-01-01T00:00:00Z")
                        .param("end", "2026-06-01T00:00:00Z"))
                .andExpect(status().isBadRequest());

        // Page index exceeding 1000 -> 400
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("page", "1001"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testDescendingMagnitudeSortPlacesNullMagnitudesLast() throws Exception {
        AfadRawEventDto nullMag = new AfadRawEventDto();
        nullMag.setEventId("739555");
        nullMag.setDate("2026-10-12T10:00:00");
        nullMag.setLatitude("38.5");
        nullMag.setLongitude("27.5");
        nullMag.setDepth("10.0");
        nullMag.setMagnitude(null);
        nullMag.setType(null);
        nullMag.setLocation("Manisa");
        nullMag.setCountry("Türkiye");
        ingestionService.ingestAfadEvents(List.of(nullMag));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("sort", "magnitude:desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("afad:731199"))
                .andExpect(jsonPath("$.items[2].id").value("afad:739555"));
    }

    @Autowired
    private org.springframework.cache.CacheManager cacheManager;

    @Test
    void testRejectsInvalidSourceAndNonFiniteNumericParams() throws Exception {
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("source", "EVIL_ARBITRARY_SOURCE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("bbox", "NaN,36.0,37.0,39.0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("bbox", "35.0,Infinity,37.0,39.0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("minMagnitude", "NaN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("maxDepthKm", "Infinity"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"));
    }

    @Test
    void testPlaceFilterFoldsAllTurkishDiacriticsAcrossAfadAndKoeri() throws Exception {
        AfadRawEventDto afadMugla = new AfadRawEventDto();
        afadMugla.setEventId("731301");
        afadMugla.setDate("2026-10-12T06:10:00");
        afadMugla.setLatitude("37.2153");
        afadMugla.setLongitude("28.3636");
        afadMugla.setDepth("8.0");
        afadMugla.setMagnitude("3.1");
        afadMugla.setType("ML");
        afadMugla.setLocation("Ula (Muğla)");
        afadMugla.setProvince("Muğla");
        afadMugla.setDistrict("Ula");
        afadMugla.setCountry("Türkiye");
        ingestionService.ingestAfadEvents(List.of(afadMugla));

        com.ag.deprem.model.dto.KoeriRawEventDto koeriMaras = new com.ag.deprem.model.dto.KoeriRawEventDto(
                "2026.10.12", "09:15:00", "37.5858", "36.9371", "7.0",
                null, "3.3", null, "PAZARCIK (KAHRAMANMARAS)", "İlksel", "line-maras"
        );
        com.ag.deprem.model.dto.KoeriRawEventDto koeriCanakkale = new com.ag.deprem.model.dto.KoeriRawEventDto(
                "2026.10.12", "09:20:00", "40.1553", "26.4142", "9.0",
                null, "2.9", null, "AYVACIK (CANAKKALE)", "İlksel", "line-canakkale"
        );
        com.ag.deprem.model.dto.KoeriRawEventDto koeriDuzce = new com.ag.deprem.model.dto.KoeriRawEventDto(
                "2026.10.12", "09:25:00", "40.8438", "31.1565", "6.5",
                null, "2.8", null, "GOLYAKA (DUZCE)", "İlksel", "line-duzce"
        );
        ingestionService.ingestKoeriEvents(List.of(koeriMaras, koeriCanakkale, koeriDuzce));

        // ASCII query matches AFAD Turkish diacritics (ğ)
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("place", "Mugla"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("afad:731301"));

        // Turkish diacritic queries match KOERI ASCII locations (ş, ç, ü, ö)
        for (String query : List.of("Kahramanmaraş", "KAHRAMANMARAŞ", "kahramanmaras")) {
            mockMvc.perform(get("/api/v1/earthquakes")
                            .param("start", "2026-10-11T00:00:00Z")
                            .param("end", "2026-10-13T00:00:00Z")
                            .param("place", query))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].source").value("KOERI"));
        }

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("place", "Çanakkale"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("place", "Gölyaka"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void testNotFoundEarthquakeDetailIsNotCached() throws Exception {
        cacheEvictionService.evictAllEarthquakeCaches();
        String missingId = "afad:not-found-probe-999999";

        mockMvc.perform(get("/api/v1/earthquakes/" + missingId))
                .andExpect(status().isNotFound());

        var detailCache = cacheManager.getCache(com.ag.deprem.config.CacheConfig.CACHE_EARTHQUAKE_DETAIL);
        assertNotNull(detailCache);
        assertNull(detailCache.get(missingId),
                "404 Optional.empty() detail lookups must never be cached in Caffeine");
    }

    @Test
    void testCanonicalWindowPollingHitsCaffeineCacheAndReturns304WithEtag() throws Exception {
        // Seed a recent earthquake inside the last 24h window
        var formatter = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
                .withZone(java.time.ZoneOffset.UTC);
        AfadRawEventDto recent = new AfadRawEventDto();
        recent.setEventId("739888");
        recent.setDate(formatter.format(java.time.Instant.now().minus(1, java.time.temporal.ChronoUnit.HOURS)));
        recent.setLatitude("38.45");
        recent.setLongitude("27.15");
        recent.setDepth("8.0");
        recent.setMagnitude("3.4");
        recent.setType("ML");
        recent.setLocation("Bornova (İzmir)");
        recent.setProvince("İzmir");
        recent.setDistrict("Bornova");
        recent.setCountry("Türkiye");
        ingestionService.ingestAfadEvents(List.of(recent));
        cacheEvictionService.evictAllEarthquakeCaches();

        MockMvc etagMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilter(new org.springframework.web.filter.ShallowEtagHeaderFilter())
                .build();

        org.hibernate.stat.Statistics stats = entityManagerFactory
                .unwrap(org.hibernate.SessionFactory.class)
                .getStatistics();
        boolean prevEnabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            // Cold canonical window call
            var firstResult = etagMvc.perform(get("/api/v1/earthquakes")
                            .param("window", "24h")
                            .param("page", "0")
                            .param("pageSize", "200"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists("ETag"))
                    .andExpect(jsonPath("$.items[0].id").value("afad:739888"))
                    .andReturn();
            String etag = firstResult.getResponse().getHeader("ETag");
            assertNotNull(etag);

            // Warm canonical window call with If-None-Match -> 0 SQL queries + HTTP 304
            stats.clear();
            etagMvc.perform(get("/api/v1/earthquakes")
                            .param("window", "24h")
                            .param("page", "0")
                            .param("pageSize", "200")
                            .header("If-None-Match", etag))
                    .andExpect(status().isNotModified());
            assertEquals(0, stats.getPrepareStatementCount(),
                    "Warm ?window=24h poll must hit Caffeine cache with 0 SQL statements");
        } finally {
            stats.setStatisticsEnabled(prevEnabled);
        }

        // Invalid window parameter -> 400 ProblemDetail
        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("window", "999d"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Geçersiz Parametre"));
    }

    @Test
    void testSargableMagnitudeTypeMatchesAfadMwAndKoeriMwWhilePreservingCasing() throws Exception {
        AfadRawEventDto afadMw = new AfadRawEventDto();
        afadMw.setEventId("731401");
        afadMw.setDate("2026-10-12T06:30:00");
        afadMw.setLatitude("38.42");
        afadMw.setLongitude("27.14");
        afadMw.setDepth("9.5");
        afadMw.setMagnitude("4.7");
        afadMw.setType("Mw");
        afadMw.setLocation("Karaburun (İzmir)");
        afadMw.setProvince("İzmir");
        afadMw.setDistrict("Karaburun");
        afadMw.setCountry("Türkiye");
        ingestionService.ingestAfadEvents(List.of(afadMw));

        com.ag.deprem.model.dto.KoeriRawEventDto koeriMw = new com.ag.deprem.model.dto.KoeriRawEventDto(
                "2026.10.12", "09:35:00", "38.40", "27.10", "10.0",
                null, "4.5", "4.8", "EGE DENIZI", "İlksel", "line-mw"
        );
        ingestionService.ingestKoeriEvents(List.of(koeriMw));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("magnitudeType", "MW"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("magnitudeType", "Mw")
                        .param("source", "AFAD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].magnitude.type").value("Mw"));

        mockMvc.perform(get("/api/v1/earthquakes")
                        .param("start", "2026-10-11T00:00:00Z")
                        .param("end", "2026-10-13T00:00:00Z")
                        .param("magnitudeType", "mw")
                        .param("source", "KOERI"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].magnitude.type").value("MW"));
    }
}
