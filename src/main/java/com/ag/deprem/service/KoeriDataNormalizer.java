package com.ag.deprem.service;

import com.ag.deprem.model.dto.KoeriRawEventDto;
import com.ag.deprem.model.dto.NormalizedReportDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class KoeriDataNormalizer {

    private static final Logger log = LoggerFactory.getLogger(KoeriDataNormalizer.class);

    private static final int MAX_SOURCE_EVENT_ID_LENGTH = 64;
    private static final int MAX_LOCATION_TEXT_LENGTH = 512;
    private static final int MAX_ADMIN_NAME_LENGTH = 128;
    private static final int MAX_SOLUTION_QUALITY_LENGTH = 64;

    private static final DateTimeFormatter KOERI_DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm:ss");
    private static final DateTimeFormatter UTC_COMPOSITE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final ZoneId TURKEY_ZONE = ZoneId.of("Europe/Istanbul");

    private static final Pattern PAREN_PROVINCE_PATTERN = Pattern.compile("^(.*?)\\s*\\(([^\\)]+)\\)\\s*$");

    public NormalizedReportDto normalize(KoeriRawEventDto raw) {
        if (raw == null) {
            return null;
        }

        NormalizedReportDto dto = new NormalizedReportDto();
        dto.setSource("KOERI");
        dto.setValid(true);

        // 1. Validate and parse timestamp (KOERI lst0.asp is in Turkey local time Europe/Istanbul, UTC+3)
        Instant occurredAt = parseTurkeyTimestamp(raw.getDate(), raw.getTime());
        if (occurredAt == null) {
            dto.setValid(false);
            dto.getDataQualityNotes().add("Invalid date/time: " + raw.getDate() + " " + raw.getTime());
            return dto;
        }
        dto.setOccurredAt(occurredAt);

        // 2. Validate coordinates
        Double latitude = parseDouble(raw.getLatitude());
        Double longitude = parseDouble(raw.getLongitude());

        if (latitude == null || latitude < -90.0 || latitude > 90.0) {
            dto.setValid(false);
            dto.getDataQualityNotes().add("Invalid latitude: " + raw.getLatitude());
            return dto;
        }

        if (longitude == null || longitude < -180.0 || longitude > 180.0) {
            dto.setValid(false);
            dto.getDataQualityNotes().add("Invalid longitude: " + raw.getLongitude());
            return dto;
        }

        dto.setLatitude(latitude);
        dto.setLongitude(longitude);

        // 3. Generate deterministic composite sourceEventId: koeri-yyyyMMddHHmmss-lat-lon (<= 64 chars)
        String utcTimeStr = UTC_COMPOSITE_FORMATTER.format(occurredAt);
        String eventId = String.format(Locale.ROOT, "koeri-%s-%.4f-%.4f", utcTimeStr, latitude, longitude);
        if (eventId.length() > MAX_SOURCE_EVENT_ID_LENGTH) {
            dto.setValid(false);
            dto.getDataQualityNotes().add("Generated event ID exceeds maximum length (" + MAX_SOURCE_EVENT_ID_LENGTH + ")");
            return dto;
        }
        dto.setSourceEventId(eventId);

        // 4. Depth
        Double depth = parseDouble(raw.getDepth());
        if (depth == null) {
            dto.getDataQualityNotes().add("Missing or unparseable depth");
        }
        dto.setDepthKm(depth);

        // 5. Magnitudes (MD, ML, MW)
        Double md = parseDouble(raw.getMd());
        Double ml = parseDouble(raw.getMl());
        Double mw = parseDouble(raw.getMw());

        dto.setMagMd(md);
        dto.setMagMl(ml);
        dto.setMagMw(mw);

        // Canonical magnitude selection hierarchy: Mw > ML > MD
        if (mw != null) {
            dto.setMagnitudeValue(mw);
            dto.setMagnitudeType("MW");
        } else if (ml != null) {
            dto.setMagnitudeValue(ml);
            dto.setMagnitudeType("ML");
        } else if (md != null) {
            dto.setMagnitudeValue(md);
            dto.setMagnitudeType("MD");
        } else {
            dto.setMagnitudeValue(null);
            dto.setMagnitudeType(null);
            dto.getDataQualityNotes().add("Missing magnitude values (MD, ML, MW all absent or -.-)");
        }

        // 6. Location and administrative divisions (parse before truncating locationText so trailing province is preserved)
        String cleanLocation = cleanText(raw.getLocation());
        parseLocationDetails(cleanLocation, dto);
        dto.setLocationText(truncate(cleanLocation, MAX_LOCATION_TEXT_LENGTH));
        dto.setCountry(truncate(dto.getCountry(), MAX_ADMIN_NAME_LENGTH));
        dto.setProvince(truncate(dto.getProvince(), MAX_ADMIN_NAME_LENGTH));
        dto.setDistrict(truncate(dto.getDistrict(), MAX_ADMIN_NAME_LENGTH));
        dto.setNeighborhood(truncate(dto.getNeighborhood(), MAX_ADMIN_NAME_LENGTH));

        // 7. Solution Quality
        String quality = truncate(cleanText(raw.getSolutionQuality()), MAX_SOLUTION_QUALITY_LENGTH);
        dto.setSolutionQuality(quality);

        boolean isRevision = quality != null && quality.toUpperCase(Locale.ROOT).contains("REV");
        dto.setIsEventUpdate(isRevision);

        // 8. Payload and Normalized Hashes
        dto.setSourcePayloadHash(computeRawHash(raw));
        dto.setNormalizedHash(computeNormalizedHash(dto));

        return dto;
    }

    private Instant parseTurkeyTimestamp(String dateStr, String timeStr) {
        if (dateStr == null || timeStr == null || dateStr.isBlank() || timeStr.isBlank()) {
            return null;
        }
        try {
            String combined = dateStr.trim() + " " + timeStr.trim();
            LocalDateTime ldt = LocalDateTime.parse(combined, KOERI_DATE_TIME_FORMATTER);
            return ldt.atZone(TURKEY_ZONE).toInstant();
        } catch (DateTimeParseException e) {
            log.debug("Failed to parse KOERI timestamp '{}/{}': {}", dateStr, timeStr, e.getMessage());
            return null;
        }
    }

    private static final java.util.Map<String, String> FOREIGN_COUNTRY_TOKENS = java.util.Map.ofEntries(
            java.util.Map.entry("YUNANISTAN", "Yunanistan"),
            java.util.Map.entry("GREECE", "Yunanistan"),
            java.util.Map.entry("BULGARISTAN", "Bulgaristan"),
            java.util.Map.entry("BULGARIA", "Bulgaristan"),
            java.util.Map.entry("IRAN", "İran"),
            java.util.Map.entry("IRAK", "Irak"),
            java.util.Map.entry("IRAQ", "Irak"),
            java.util.Map.entry("SURIYE", "Suriye"),
            java.util.Map.entry("SYRIA", "Suriye"),
            java.util.Map.entry("ERMENISTAN", "Ermenistan"),
            java.util.Map.entry("ARMENIA", "Ermenistan"),
            java.util.Map.entry("GURCISTAN", "Gürcistan"),
            java.util.Map.entry("GEORGIA", "Gürcistan"),
            java.util.Map.entry("AZERBAYCAN", "Azerbaycan"),
            java.util.Map.entry("AZERBAIJAN", "Azerbaycan"),
            java.util.Map.entry("KIBRIS", "Kıbrıs"),
            java.util.Map.entry("CYPRUS", "Kıbrıs"),
            java.util.Map.entry("ROMANYA", "Romanya"),
            java.util.Map.entry("ARNAVUTLUK", "Arnavutluk"),
            java.util.Map.entry("MAKEDONYA", "Kuzey Makedonya"),
            java.util.Map.entry("MISIR", "Mısır"),
            java.util.Map.entry("LUBNAN", "Lübnan"),
            java.util.Map.entry("ISRAIL", "İsrail"),
            java.util.Map.entry("ITALYA", "İtalya")
    );

    private static final java.util.List<String> OFFSHORE_BASIN_TOKENS = java.util.List.of(
            "EGE DENIZI", "AKDENIZ", "KARADENIZ", "MARMARA DENIZI",
            "GIRIT", "ONIKI ADALAR", "RODOS", "MIDILLI", "SAKIZ ADASI",
            "SISAM ADASI", "ISTANKOY", "KERPE ADASI", "KIBRIS ACIKLARI"
    );

    private void parseLocationDetails(String loc, NormalizedReportDto dto) {
        if (loc == null || loc.isBlank()) {
            dto.setCountry(null);
            return;
        }

        String asciiUpperFull = foldAsciiUpper(loc);
        String detectedForeign = detectForeignCountry(asciiUpperFull);

        Matcher matcher = PAREN_PROVINCE_PATTERN.matcher(loc);
        if (matcher.matches()) {
            String leftPart = matcher.group(1).trim();
            String parenPart = matcher.group(2).trim();
            String parenAscii = foldAsciiUpper(parenPart);

            String parenForeign = detectForeignCountry(parenAscii);
            boolean parenIsSea = isOffshoreBasin(parenAscii);

            if (parenForeign != null) {
                dto.setCountry(parenForeign);
                dto.setDistrict(leftPart);
            } else if (parenIsSea || detectedForeign != null) {
                dto.setCountry(detectedForeign);
                dto.setDistrict(leftPart);
            } else {
                dto.setProvince(parenPart);
                if (leftPart.contains("-")) {
                    String[] segments = leftPart.split("-");
                    if (segments.length >= 2) {
                        dto.setNeighborhood(segments[0].trim());
                        dto.setDistrict(segments[segments.length - 1].trim());
                    } else {
                        dto.setDistrict(leftPart);
                    }
                } else {
                    dto.setDistrict(leftPart);
                }
                dto.setCountry("Türkiye");
            }
        } else {
            dto.setDistrict(loc);
            if (detectedForeign != null) {
                dto.setCountry(detectedForeign);
            } else if (isOffshoreBasin(asciiUpperFull)) {
                dto.setCountry(null);
            } else {
                dto.setCountry("Türkiye");
            }
        }
    }

    private String detectForeignCountry(String asciiUpper) {
        for (java.util.Map.Entry<String, String> entry : FOREIGN_COUNTRY_TOKENS.entrySet()) {
            if (asciiUpper.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    private boolean isOffshoreBasin(String asciiUpper) {
        for (String token : OFFSHORE_BASIN_TOKENS) {
            if (asciiUpper.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private String foldAsciiUpper(String text) {
        return text.replace('İ', 'I')
                .replace('ı', 'I')
                .replace('Ş', 'S')
                .replace('ş', 'S')
                .replace('Ğ', 'G')
                .replace('ğ', 'G')
                .replace('Ü', 'U')
                .replace('ü', 'U')
                .replace('Ö', 'O')
                .replace('ö', 'O')
                .replace('Ç', 'C')
                .replace('ç', 'C')
                .toUpperCase(Locale.ROOT);
    }

    private Double parseDouble(String str) {
        if (str == null || str.isBlank()) {
            return null;
        }
        try {
            double value = Double.parseDouble(str.trim().replace(",", "."));
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String cleanText(String str) {
        if (str == null) {
            return null;
        }
        String trimmed = str.trim();
        if (trimmed.isEmpty() || trimmed.equals("-.-") || trimmed.equals("-")) {
            return null;
        }
        return trimmed.replaceAll("<[^>]*>", "").replaceAll("&[a-zA-Z]+;", " ");
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength).trim();
    }

    private String computeRawHash(KoeriRawEventDto raw) {
        String data = String.format("%s|%s|%s|%s|%s|%s|%s|%s|%s|%s",
                raw.getDate(), raw.getTime(), raw.getLatitude(), raw.getLongitude(),
                raw.getDepth(), raw.getMd(), raw.getMl(), raw.getMw(),
                raw.getLocation(), raw.getSolutionQuality());
        return sha256Hex(data);
    }

    public String computeNormalizedHash(NormalizedReportDto dto) {
        String data = String.format("%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s",
                dto.getSourceEventId(),
                dto.getOccurredAt(),
                dto.getLatitude(),
                dto.getLongitude(),
                dto.getDepthKm(),
                dto.getMagnitudeValue(),
                dto.getMagnitudeType(),
                dto.getMagMd(),
                dto.getMagMl(),
                dto.getMagMw(),
                dto.getLocationText(),
                dto.getSolutionQuality());
        return sha256Hex(data);
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
