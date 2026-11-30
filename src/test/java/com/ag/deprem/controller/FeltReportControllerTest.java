package com.ag.deprem.controller;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.model.dto.FeltReportRequestDto;
import com.ag.deprem.repository.FeltReportRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.service.FeltReportService;
import com.ag.deprem.service.IngestionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class FeltReportControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @Autowired
    private IngestionService ingestionService;

    @Autowired
    private SourceReportRepository reportRepository;

    @Autowired
    private FeltReportRepository feltReportRepository;

    @Autowired
    private com.ag.deprem.repository.SourceReportRevisionRepository revisionRepository;

    @Autowired
    private com.ag.deprem.service.FeltReportRateLimiter rateLimiter;

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() throws Exception {
        rateLimiter.reset();
        feltReportRepository.deleteAll();
        reportRepository.deleteAll();
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        objectMapper = new ObjectMapper();

        try (InputStream is = getClass().getResourceAsStream("/fixtures/afad/afad_sample_events.json")) {
            List<AfadRawEventDto> samples = objectMapper.readValue(is, new TypeReference<>() {});
            ingestionService.ingestAfadEvents(samples);
        }

        // Make fixture event recent (< 48 hours) so reporting window is open
        reportRepository.findBySourceAndSourceEventId("AFAD", "731199").ifPresent(report -> {
            revisionRepository.findById(report.getCurrentRevisionId()).ifPresent(rev -> {
                rev.setOccurredAt(java.time.Instant.now().minus(2, java.time.temporal.ChronoUnit.HOURS));
                revisionRepository.save(rev);
            });
        });
    }

    @Test
    void testSubmitFeltReportAndRetrieveSummary() throws Exception {
        // Sample fixture event ID from afad_sample_events.json
        String eventId = "afad:731199";

        FeltReportRequestDto request = new FeltReportRequestDto();
        request.setFeltLevel("STRONG");
        request.setMotionType("RAPID_SHAKING");
        request.setReaction("FRIGHTENED");
        request.setSoundHeard(true);
        request.setBuildingFloor(3);
        request.setProvince("İzmir");
        request.setDistrict("Bornova");
        request.setLatitude(38.46);
        request.setLongitude(27.21);

        String json = objectMapper.writeValueAsString(request);

        // 1. Submit report
        mockMvc.perform(post("/api/v1/earthquakes/" + eventId + "/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("X-Forwarded-For", "203.0.113.195"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalReports").value(1))
                .andExpect(jsonPath("$.averageIntensity").isNumber())
                .andExpect(jsonPath("$.reportsByProvince[0].province").value("İzmir"));

        // 2. Fetch summary
        mockMvc.perform(get("/api/v1/earthquakes/" + eventId + "/felt-reports/summary")
                        .header("X-Forwarded-For", "203.0.113.195"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReports").value(1))
                .andExpect(jsonPath("$.alreadyReportedByClient").value(true));

        // 3. Duplicate submission from same IP should return 409 Conflict
        mockMvc.perform(post("/api/v1/earthquakes/" + eventId + "/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("X-Forwarded-For", "203.0.113.195"))
                .andExpect(status().isConflict());
    }

    @Test
    void testValidationFailuresOnInvalidPayload() throws Exception {
        String eventId = "afad:731199";

        // Invalid felt level
        FeltReportRequestDto req1 = new FeltReportRequestDto();
        req1.setFeltLevel("CATASTROPHIC_EXPLOSION"); // Invalid enum value
        mockMvc.perform(post("/api/v1/earthquakes/" + eventId + "/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:deprem:bad-request-validation"));

        // Oversized province (> 64 chars)
        FeltReportRequestDto req2 = new FeltReportRequestDto();
        req2.setFeltLevel("MODERATE");
        req2.setProvince("A".repeat(65));
        mockMvc.perform(post("/api/v1/earthquakes/" + eventId + "/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req2)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:deprem:bad-request-validation"));

        // Invalid latitude
        FeltReportRequestDto req3 = new FeltReportRequestDto();
        req3.setFeltLevel("WEAK");
        req3.setLatitude(120.0); // Out of [-90, 90]
        mockMvc.perform(post("/api/v1/earthquakes/" + eventId + "/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req3)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:deprem:bad-request-validation"));
    }

    @Test
    void testIpResolutionPrecedenceAndAntiSpoofing() throws Exception {
        String eventId = "afad:731199";

        FeltReportRequestDto request = new FeltReportRequestDto();
        request.setFeltLevel("WEAK");
        request.setProvince("Ankara");
        String json = objectMapper.writeValueAsString(request);

        // Ingress appends the authoritative address as a separate forwarded header field.
        // The backend uses 198.51.100.50.
        mockMvc.perform(post("/api/v1/earthquakes/" + eventId + "/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("X-Real-IP", "192.0.2.1")
                        .header("X-Forwarded-For", "1.2.3.4", "198.51.100.50"))
                .andExpect(status().isCreated());

        // The second submission changes both untrusted addresses.
        // The rightmost address is unchanged, so the duplicate check rejects it.
        mockMvc.perform(post("/api/v1/earthquakes/" + eventId + "/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("X-Real-IP", "192.0.2.2")
                        .header("X-Forwarded-For", "5.6.7.8, 198.51.100.50"))
                .andExpect(status().isConflict());
    }

    @Test
    void ignoresRealIpWithNoForwardedForHeader() throws Exception {
        String path = "/api/v1/earthquakes/afad:731199/felt-reports";
        String json = """
                {"feltLevel":"WEAK"}
                """;

        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("X-Real-IP", "192.0.2.1"))
                .andExpect(status().isCreated());

        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("X-Real-IP", "192.0.2.2"))
                .andExpect(status().isConflict());
    }

    @Test
    void prefersRealIpWhenTrustIsEnabled() {
        FeltReportService service = mock(FeltReportService.class);
        FeltReportController controller = new FeltReportController(service, true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Real-IP", "192.0.2.1");
        request.addHeader("CF-Connecting-IP", "192.0.2.2");
        request.addHeader("X-Forwarded-For", "192.0.2.3");

        controller.getFeltSummary("afad:731199", request);

        verify(service).getSummary("afad:731199", "192.0.2.1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"feltLevel\":\" \"}",
            "{\"feltLevel\":\"WEAK\",\"motionType\":\"ARBITRARY_SPAM\"}",
            "{\"feltLevel\":\"WEAK\",\"reaction\":\"ARBITRARY_SPAM\"}",
            "{\"feltLevel\":\"WEAK\",\"damageObserved\":\"ARBITRARY_SPAM\"}"
    })
    void rejectsMissingFeltLevelAndUnsupportedOptions(String json) throws Exception {
        mockMvc.perform(post("/api/v1/earthquakes/afad:731199/felt-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:deprem:bad-request-validation"));
    }

    @Test
    void ignoresSpoofedCfConnectingIpWhenTrustDisabledAndSetsNoStoreOnSummary() throws Exception {
        String path = "/api/v1/earthquakes/afad:731199/felt-reports";
        String json = "{\"feltLevel\":\"WEAK\"}";

        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("CF-Connecting-IP", "198.51.100.1"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store, private"));

        // Changing spoofed CF-Connecting-IP must NOT bypass duplicate check when trust-cf-connecting-ip=false
        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("CF-Connecting-IP", "198.51.100.2"))
                .andExpect(status().isConflict());

        mockMvc.perform(get(path + "/summary"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store, private"));
    }

    @Test
    void returns429WhenFeltReportBurstExceedsRateLimit() throws Exception {
        String path = "/api/v1/earthquakes/afad:731199/felt-reports";
        String json = "{\"feltLevel\":\"MODERATE\"}";

        // Default limit is 10/min; first request succeeds (201), next 9 hit duplicate check (409), 11th hits 429
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(post(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json)
                            .header("X-Forwarded-For", "203.0.113.77"))
                    .andExpect(i == 0 ? status().isCreated() : status().isConflict());
        }

        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .header("X-Forwarded-For", "203.0.113.77"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.type").value("urn:deprem:rate-limit-exceeded"));
    }
}
