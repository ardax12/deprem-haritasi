package com.ag.deprem.controller;

import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import com.ag.deprem.service.CacheEvictionService;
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
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class SpaForwardControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private SourceReportRepository reportRepository;

    @Autowired
    private SourceReportRevisionRepository revisionRepository;

    @Autowired
    private CacheEvictionService cacheEvictionService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        reportRepository.deleteAll();
        cacheEvictionService.evictAllEarthquakeCaches();
    }

    @Test
    void validSpaAndProvinceRoutesRenderCanonicalSeoHtmlOrRedirect301() throws Exception {
        Instant now = Instant.now();
        SourceReport report = new SourceReport();
        report.setId(UUID.randomUUID());
        report.setSource("AFAD");
        report.setSourceEventId("12345");
        report.setFirstSeenAt(now);
        report.setLastSeenAt(now);

        SourceReportRevision rev = new SourceReportRevision();
        rev.setId(UUID.randomUUID());
        rev.setSourceReport(report);
        rev.setRevisionNumber(1);
        rev.setObservedAt(now);
        rev.setOccurredAt(now);
        rev.setLatitude(41.0);
        rev.setLongitude(29.0);
        rev.setDepthKm(8.0);
        rev.setMagnitudeValue(4.0);
        rev.setMagnitudeType("ML");
        rev.setLocationText("Silivri (İstanbul)");
        rev.setProvince("İstanbul");
        rev.setCountry("Türkiye");
        rev.setSearchText(TurkishTextNormalizer.fold("Silivri İstanbul"));
        rev.setNormalizedHash("norm-12345");
        rev.setSourcePayloadHash("raw-12345");
        report.setCurrentRevisionId(rev.getId());
        reportRepository.save(report);
        revisionRepository.save(rev);
        cacheEvictionService.evictAllEarthquakeCaches();

        mockMvc.perform(get("/son-depremler"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string(HttpHeaders.LOCATION, "/"));

        mockMvc.perform(get("/son-depremler/istanbul"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("/son-depremler/istanbul")));

        mockMvc.perform(get("/son-depremler/ISTANBUL"))
                .andExpect(status().isMovedPermanently())
                .andExpect(header().string(HttpHeaders.LOCATION, "/son-depremler/istanbul"));

        mockMvc.perform(get("/deprem/afad:12345"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("/deprem/afad%3A12345")));
    }

    @Test
    void unknownProvinceReturns404ForJsonAndHtmlAcceptHeaders() throws Exception {
        mockMvc.perform(get("/son-depremler/unknown-city")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:deprem:not-found"));

        mockMvc.perform(get("/son-depremler/unknown-city")
                        .accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotFound());
    }

    @Test
    void methodNotAllowedAndUnsupportedMediaTypeReturnStructuredProblemDetail() throws Exception {
        mockMvc.perform(delete("/api/v1/earthquakes"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.type").value("urn:deprem:method-not-allowed"));

        mockMvc.perform(post("/api/v1/earthquakes/afad:12345/felt-reports")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("not-json"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.type").value("urn:deprem:unsupported-media-type"));
    }
}
