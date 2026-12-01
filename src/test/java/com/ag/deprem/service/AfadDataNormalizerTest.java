package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import com.ag.deprem.model.dto.NormalizedReportDto;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AfadDataNormalizerTest {

    private AfadDataNormalizer normalizer;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        normalizer = new AfadDataNormalizer();
        objectMapper = new ObjectMapper();
    }

    @Test
    void testNormalizeValidSampleEvents() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/fixtures/afad/afad_sample_events.json")) {
            assertNotNull(is, "Fixture file not found");
            List<AfadRawEventDto> rawEvents = objectMapper.readValue(is, new TypeReference<>() {});
            assertEquals(2, rawEvents.size());

            NormalizedReportDto first = normalizer.normalize(rawEvents.get(0));
            assertTrue(first.isValid());
            assertEquals("AFAD", first.getSource());
            assertEquals("731199", first.getSourceEventId());
            assertEquals(37.7725, first.getLatitude());
            assertEquals(36.15617, first.getLongitude());
            assertEquals(7.0, first.getDepthKm());
            assertEquals(2.1, first.getMagnitudeValue());
            assertEquals("ML", first.getMagnitudeType());
            assertEquals("Saimbeyli (Adana)", first.getLocationText());
            assertEquals(Instant.parse("2026-10-12T00:18:23Z"), first.getOccurredAt());
            assertNotNull(first.getNormalizedHash());
            assertNotNull(first.getSourcePayloadHash());
        }
    }

    @Test
    void testNormalizeMissingMagnitudeAndDepth() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/fixtures/afad/afad_missing_magnitude_event.json")) {
            assertNotNull(is);
            List<AfadRawEventDto> rawEvents = objectMapper.readValue(is, new TypeReference<>() {});
            NormalizedReportDto dto = normalizer.normalize(rawEvents.get(0));

            assertTrue(dto.isValid(), "Record with valid coords and date must be valid even without magnitude");
            assertNull(dto.getMagnitudeValue());
            assertNull(dto.getDepthKm());
            assertTrue(dto.getDataQualityNotes().stream().anyMatch(n -> n.contains("magnitude")));
        }
    }

    @Test
    void testNormalizeInvalidCoordinatesAndTimestamp() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/fixtures/afad/afad_invalid_events.json")) {
            assertNotNull(is);
            List<AfadRawEventDto> rawEvents = objectMapper.readValue(is, new TypeReference<>() {});

            // First: latitude = 120.5 (> 90)
            NormalizedReportDto invCoord = normalizer.normalize(rawEvents.get(0));
            assertFalse(invCoord.isValid());
            assertTrue(invCoord.getDataQualityNotes().stream().anyMatch(n -> n.contains("latitude")));

            // Second: date = "gecersiz-tarih"
            NormalizedReportDto invDate = normalizer.normalize(rawEvents.get(1));
            assertFalse(invDate.isValid());
            assertTrue(invDate.getDataQualityNotes().stream().anyMatch(n -> n.contains("occurred date")));
        }
    }

    @Test
    void testRevisionCreatesDifferentNormalizedHash() throws Exception {
        try (InputStream isSample = getClass().getResourceAsStream("/fixtures/afad/afad_sample_events.json");
             InputStream isUpdated = getClass().getResourceAsStream("/fixtures/afad/afad_updated_event.json")) {

            List<AfadRawEventDto> samples = objectMapper.readValue(isSample, new TypeReference<>() {});
            List<AfadRawEventDto> updated = objectMapper.readValue(isUpdated, new TypeReference<>() {});

            NormalizedReportDto original = normalizer.normalize(samples.get(0));
            NormalizedReportDto revised = normalizer.normalize(updated.get(0));

            assertEquals(original.getSourceEventId(), revised.getSourceEventId());
            assertNotEquals(original.getMagnitudeValue(), revised.getMagnitudeValue());
            assertNotEquals(original.getNormalizedHash(), revised.getNormalizedHash());
        }
    }

    @Test
    void testIsoOffsetTimestampsAndAdminFieldsAffectNormalizedHash() {
        AfadRawEventDto withZ = new AfadRawEventDto();
        withZ.setEventId("740001");
        withZ.setDate("2026-10-12T05:30:00Z");
        withZ.setLatitude("38.4");
        withZ.setLongitude("27.1");
        withZ.setMagnitude("3.1");
        withZ.setType("ML");
        withZ.setDepth("10.0");
        withZ.setLocation("Bornova (İzmir)");
        withZ.setProvince("İzmir");

        AfadRawEventDto withOffset = new AfadRawEventDto();
        withOffset.setEventId("740001");
        withOffset.setDate("2026-10-12T08:30:00+03:00");
        withOffset.setLatitude("38.4");
        withOffset.setLongitude("27.1");
        withOffset.setMagnitude("3.1");
        withOffset.setType("ML");
        withOffset.setDepth("10.0");
        withOffset.setLocation("Bornova (İzmir)");
        withOffset.setProvince("Manisa");

        NormalizedReportDto dtoZ = normalizer.normalize(withZ);
        NormalizedReportDto dtoOffset = normalizer.normalize(withOffset);

        assertTrue(dtoZ.isValid());
        assertTrue(dtoOffset.isValid());
        assertEquals(Instant.parse("2026-10-12T05:30:00Z"), dtoZ.getOccurredAt());
        assertEquals(dtoZ.getOccurredAt(), dtoOffset.getOccurredAt());
        assertNotEquals(dtoZ.getNormalizedHash(), dtoOffset.getNormalizedHash(),
                "Changing province must change AFAD normalizedHash");
    }

    @Test
    void testRejectsNonFiniteNumbersAndEnforcesColumnLengthLimits() {
        AfadRawEventDto nanCoords = new AfadRawEventDto();
        nanCoords.setEventId("740010");
        nanCoords.setDate("2026-10-12T05:30:00Z");
        nanCoords.setLatitude("NaN");
        nanCoords.setLongitude("27.1");
        assertFalse(normalizer.normalize(nanCoords).isValid(), "NaN latitude must be rejected");

        AfadRawEventDto infLon = new AfadRawEventDto();
        infLon.setEventId("740011");
        infLon.setDate("2026-10-12T05:30:00Z");
        infLon.setLatitude("38.4");
        infLon.setLongitude("Infinity");
        assertFalse(normalizer.normalize(infLon).isValid(), "Infinity longitude must be rejected");

        AfadRawEventDto overlongId = new AfadRawEventDto();
        overlongId.setEventId("E".repeat(65));
        overlongId.setDate("2026-10-12T05:30:00Z");
        overlongId.setLatitude("38.4");
        overlongId.setLongitude("27.1");
        assertFalse(normalizer.normalize(overlongId).isValid(), "Overlong sourceEventId (> 64) must be rejected");

        AfadRawEventDto overlongFieldsAndNanOpt = new AfadRawEventDto();
        overlongFieldsAndNanOpt.setEventId("740012");
        overlongFieldsAndNanOpt.setDate("2026-10-12T05:30:00Z");
        overlongFieldsAndNanOpt.setLatitude("38.4");
        overlongFieldsAndNanOpt.setLongitude("27.1");
        overlongFieldsAndNanOpt.setMagnitude("NaN");
        overlongFieldsAndNanOpt.setDepth("-Infinity");
        overlongFieldsAndNanOpt.setType("M".repeat(32));
        overlongFieldsAndNanOpt.setLocation("L".repeat(700));
        overlongFieldsAndNanOpt.setCountry("C".repeat(200));
        overlongFieldsAndNanOpt.setProvince("P".repeat(200));
        overlongFieldsAndNanOpt.setDistrict("D".repeat(200));
        overlongFieldsAndNanOpt.setNeighborhood("N".repeat(200));

        NormalizedReportDto normalized = normalizer.normalize(overlongFieldsAndNanOpt);
        assertTrue(normalized.isValid());
        assertNull(normalized.getMagnitudeValue(), "NaN magnitude must become null");
        assertNull(normalized.getDepthKm(), "-Infinity depth must become null");
        assertEquals(16, normalized.getMagnitudeType().length());
        assertEquals(512, normalized.getLocationText().length());
        assertEquals(128, normalized.getCountry().length());
        assertEquals(128, normalized.getProvince().length());
        assertEquals(128, normalized.getDistrict().length());
        assertEquals(128, normalized.getNeighborhood().length());
    }
}
