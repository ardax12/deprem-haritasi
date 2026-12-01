package com.ag.deprem.controller;

import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import com.ag.deprem.service.CacheEvictionService;
import com.ag.deprem.service.IndexNowService;
import com.ag.deprem.service.TurkishTextNormalizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class SeoControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @Autowired
    private IndexNowService indexNowService;

    @Autowired
    private SourceReportRepository reportRepository;

    @Autowired
    private SourceReportRevisionRepository revisionRepository;

    @Autowired
    private CacheEvictionService cacheEvictionService;

    @Autowired
    private org.springframework.boot.web.servlet.FilterRegistrationBean<org.springframework.web.filter.OncePerRequestFilter> securityAndLocaleHeaderFilter;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(securityAndLocaleHeaderFilter.getFilter())
                .build();
        reportRepository.deleteAll();
        cacheEvictionService.evictAllEarthquakeCaches();
    }

    private void seedEvent(String source,
                           String sourceEventId,
                           double magnitude,
                           String magType,
                           String province,
                           String locationText,
                           Instant occurredAt) {
        SourceReport report = new SourceReport();
        report.setId(UUID.randomUUID());
        report.setSource(source);
        report.setSourceEventId(sourceEventId);
        report.setFirstSeenAt(occurredAt);
        report.setLastSeenAt(occurredAt);
        report.setSourceUpdatedAt(occurredAt);

        SourceReportRevision rev = new SourceReportRevision();
        rev.setId(UUID.randomUUID());
        rev.setSourceReport(report);
        rev.setRevisionNumber(1);
        rev.setObservedAt(occurredAt);
        rev.setOccurredAt(occurredAt);
        rev.setLatitude(40.98);
        rev.setLongitude(28.85);
        rev.setDepthKm(9.5);
        rev.setMagnitudeValue(magnitude);
        rev.setMagnitudeType(magType);
        rev.setLocationText(locationText);
        rev.setProvince(province);
        rev.setCountry("Türkiye");
        rev.setSearchText(TurkishTextNormalizer.fold(locationText + " " + province));
        rev.setNormalizedHash("hash-" + sourceEventId);
        rev.setSourcePayloadHash("payload-" + sourceEventId);

        report.setCurrentRevisionId(rev.getId());
        reportRepository.save(report);
        revisionRepository.save(rev);
        cacheEvictionService.evictAllEarthquakeCaches();
    }

    @Test
    void getSitemap_returnsValidXmlWith81ProvincesLastmodAndSignificantEvents() throws Exception {
        Instant occurred = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        seedEvent("AFAD", "991001", 4.6, "Mw", "İstanbul", "Silivri (İstanbul)", occurred);
        seedEvent("AFAD", "991002", 2.1, "ML", "İzmir", "Urla (İzmir)", occurred.minus(1, ChronoUnit.HOURS));

        mockMvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andExpect(content().string(containsString("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">")))
                .andExpect(content().string(containsString("<lastmod>" + occurred + "</lastmod>")))
                .andExpect(content().string(containsString("/son-depremler/istanbul")))
                .andExpect(content().string(containsString("/son-depremler/izmir")))
                .andExpect(content().string(containsString("/son-depremler/van")))
                .andExpect(content().string(containsString("/son-depremler/duzce")))
                .andExpect(content().string(containsString("/deprem/afad%3A991001")))
                .andExpect(content().string(not(containsString("/deprem/afad%3A991002"))));
    }

    @Test
    void getRobotsTxt_containsAiBotsActuatorDisallowAndSitemap() throws Exception {
        mockMvc.perform(get("/robots.txt"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("Disallow: /api/")))
                .andExpect(content().string(containsString("Disallow: /actuator/")))
                .andExpect(content().string(containsString("User-agent: Google-Extended")))
                .andExpect(content().string(containsString("User-agent: GPTBot")))
                .andExpect(content().string(containsString("User-agent: ClaudeBot")))
                .andExpect(content().string(containsString("User-agent: PerplexityBot")))
                .andExpect(content().string(containsString("User-agent: Applebot-Extended")))
                .andExpect(content().string(containsString("Sitemap: http://localhost/sitemap.xml")));
    }

    @Test
    void getLlmsTxt_returnsValidMarkdownWithAccurateIntervalsAndArchive() throws Exception {
        mockMvc.perform(get("/llms.txt"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("# Türkiye Deprem Haritası")))
                .andExpect(content().string(containsString("2 dakikada bir")))
                .andExpect(content().string(containsString("3 dakikada bir")))
                .andExpect(content().string(containsString("/archive/manifest.json")))
                .andExpect(content().string(containsString("/son-depremler/istanbul")));
    }

    @Test
    void getLlmsFullTxt_returnsComprehensiveDetails() throws Exception {
        mockMvc.perform(get("/llms-full.txt"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("Kuzey Anadolu Fay Hattı")))
                .andExpect(content().string(containsString("AFAD")))
                .andExpect(content().string(containsString("/son-depremler/duzce")));
    }

    @Test
    void getIndexNowKeyFile_returnsKey() throws Exception {
        String key = indexNowService.getIndexNowKey();
        mockMvc.perform(get("/" + key + ".txt"))
                .andExpect(status().isOk())
                .andExpect(content().string(key));
    }

    @Test
    void getIndexNowKeyFile_invalidKeyReturns404() throws Exception {
        mockMvc.perform(get("/nonexistent-invalid-key.txt"))
                .andExpect(status().isNotFound());
    }

    @Test
    void getHomePage_rendersServerSideSeoHtmlWithRecentEventsAndAllProvinces() throws Exception {
        seedEvent("AFAD", "992001", 4.2, "ML", "İzmir", "Bornova (İzmir)", Instant.now().minus(30, ChronoUnit.MINUTES));

        mockMvc.perform(get("/").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("<link rel=\"canonical\" href=\"http://localhost/\" />")))
                .andExpect(content().string(containsString("hreflang=\"tr\"")))
                .andExpect(content().string(containsString("\"@type\":\"Dataset\"")))
                .andExpect(content().string(containsString("/deprem/afad%3A992001")))
                .andExpect(content().string(containsString("/son-depremler/duzce")))
                .andExpect(content().string(containsString("/son-depremler/ardahan")));
    }

    @Test
    void getProvinceRoute_rendersProvinceSpecificCanonicalMetaAndEvents() throws Exception {
        seedEvent("AFAD", "993001", 3.8, "ML", "İstanbul", "Silivri (İstanbul)", Instant.now().minus(1, ChronoUnit.HOURS));

        mockMvc.perform(get("/son-depremler/istanbul").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("<title>İstanbul Son Depremler")))
                .andExpect(content().string(containsString("<link rel=\"canonical\" href=\"http://localhost/son-depremler/istanbul\" />")))
                .andExpect(content().string(containsString("<meta property=\"og:url\" content=\"http://localhost/son-depremler/istanbul\" />")))
                .andExpect(content().string(containsString("<meta name=\"twitter:title\" content=\"İstanbul Son Depremler")))
                .andExpect(content().string(containsString("\"@type\":\"CollectionPage\"")))
                .andExpect(content().string(containsString("/deprem/afad%3A993001")));
    }

    @Test
    void getNonCanonicalProvinceAndSonDepremlerRoutes_redirect301() throws Exception {
        mockMvc.perform(get("/son-depremler"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string(HttpHeaders.LOCATION, "/"));

        mockMvc.perform(get("/son-depremler/"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string(HttpHeaders.LOCATION, "/"));

        mockMvc.perform(get("/son-depremler/Istanbul"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string(HttpHeaders.LOCATION, "/son-depremler/istanbul"));

        mockMvc.perform(get("/son-depremler/istanbul/"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string(HttpHeaders.LOCATION, "/son-depremler/istanbul"));
    }

    @Test
    void getInvalidProvinceRoute_returns404() throws Exception {
        mockMvc.perform(get("/son-depremler/olmayan-sehir").accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotFound());
    }

    @Test
    void getEventRoute_rendersEventSeoHtmlAndEscapesScriptBreakout() throws Exception {
        seedEvent("AFAD", "994001", 5.1, "Mw", "Hatay", "Defne (Hatay) </script><script>alert(1)</script>",
                Instant.now().minus(10, ChronoUnit.MINUTES));

        mockMvc.perform(get(java.net.URI.create("/deprem/afad%3A994001")).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("<link rel=\"canonical\" href=\"http://localhost/deprem/afad%3A994001\" />")))
                .andExpect(content().string(containsString("<meta property=\"og:type\" content=\"article\" />")))
                .andExpect(content().string(containsString("5.1")))
                .andExpect(content().string(containsString("/son-depremler/hatay")))
                .andExpect(content().string(containsString("\"@type\":\"WebPage\"")))
                .andExpect(content().string(not(containsString("\"@type\":\"Event\""))))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))));

        mockMvc.perform(get("/deprem/afad:994001").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<link rel=\"canonical\" href=\"http://localhost/deprem/afad%3A994001\" />")));
    }

    @Test
    void getMissingEventRoute_returnsTrue404InsteadOfSoft404() throws Exception {
        mockMvc.perform(get("/deprem/afad%3Anonexistent").accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotFound());
    }

    @Test
    void ignoresSpoofedXForwardedHostHeader() throws Exception {
        mockMvc.perform(get("/sitemap.xml").header("X-Forwarded-Host", "evil.example"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("evil.example"))));

        mockMvc.perform(get("/robots.txt").header("X-Forwarded-Host", "evil.example"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("evil.example"))));
    }

    @Test
    void rejectsUnallowlistedHostHeaderAndFallsBackToCanonicalOrigin() throws Exception {
        mockMvc.perform(get("/robots.txt").with(req -> {
                    req.setServerName("evil.example");
                    req.setServerPort(443);
                    req.setScheme("https");
                    return req;
                }))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("evil.example"))))
                .andExpect(content().string(containsString("Sitemap: https://depremharitasi.net/sitemap.xml")));

        mockMvc.perform(get("/sitemap.xml").with(req -> {
                    req.setServerName("depremharitasi.net");
                    req.setServerPort(443);
                    req.setScheme("https");
                    return req;
                }))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<loc>https://depremharitasi.net/</loc>")));
    }

    @Test
    void emitsMapLibreCompatibleContentSecurityPolicyHeader() throws Exception {
        mockMvc.perform(get("/robots.txt"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("worker-src 'self' blob:")))
                .andExpect(header().string("Content-Security-Policy", containsString("https://tiles.openfreemap.org")))
                .andExpect(header().string("Content-Security-Policy", containsString("object-src 'none'")))
                .andExpect(header().string("Content-Security-Policy", containsString("base-uri 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'self'")));
    }

    @Test
    void actuatorMetricsIsNotPubliclyExposed() throws Exception {
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isNotFound());
    }
}
