package com.ag.deprem.service;

import com.ag.deprem.model.dto.LocationInfoDto;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LocationParser {

    private static final Pattern BRACKETED_PATTERN = Pattern.compile(
            "^(.*?)\\s*-\\s*\\[([0-9.,]+)\\s*km\\]\\s*(.*?)(?:\\s*\\((.*?)\\))?$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    // Matches ASCII-folded Turkish sea/gulf/strait names with word boundaries so land settlements
    // like Denizli, Körfez (Kocaeli), Karadeniz Ereğli, and Marmaraereğlisi are not misclassified.
    private static final Pattern SEA_BODY_PATTERN = Pattern.compile(
            ".*(?:^|[\\s(\\-])(?:denizi|akdeniz|karadeniz|ege\\s+denizi|marmara\\s+denizi|ege|korfezi|bogazi)(?:$|[\\s)\\-,]).*"
    );

    private static final Pattern LAKE_BODY_PATTERN = Pattern.compile(
            ".*(?:^|\\s)(?:van\\s+golu|hazar\\s+golu|iznik\\s+golu|beysehir\\s+golu|egirdir\\s+golu|egridir\\s+golu|sapanca\\s+golu|burdur\\s+golu|tuz\\s+golu|golu|gol|baraji|baraj)(?:\\s|$|\\(|-).*"
    );

    public LocationInfoDto parse(String place, String province, String district, String country) {
        LocationInfoDto info = new LocationInfoDto();

        if (place == null || place.isBlank()) {
            info.setIsOffshore(false);
            info.setEnvironment("land");
            info.setDisplayLocation(buildDefaultPlace(province, district, country));
            return info;
        }

        String trimmed = place.trim();
        Matcher matcher = BRACKETED_PATTERN.matcher(trimmed);

        if (matcher.matches()) {
            String region = matcher.group(1).trim();
            String distStr = matcher.group(2).trim().replace(',', '.');
            Double distanceKm = null;
            try {
                distanceKm = Double.parseDouble(distStr);
            } catch (NumberFormatException ignored) {}

            String nearDist = matcher.group(3).trim();
            String nearProv = (matcher.group(4) != null) ? matcher.group(4).trim() : null;

            StringBuilder nearest = new StringBuilder(nearDist);
            if (nearProv != null && !nearProv.isBlank()) {
                nearest.append(" (").append(nearProv).append(")");
            }

            info.setDistanceToCoastKm(distanceKm);
            info.setNearestSettlement(nearest.toString());

            String foldedRegion = foldTurkish(region);
            boolean isSea = SEA_BODY_PATTERN.matcher(foldedRegion).matches()
                    && !isKnownLandDistrict(foldedRegion, "", "");
            boolean isLake = LAKE_BODY_PATTERN.matcher(foldedRegion).matches();

            if (isSea) {
                info.setIsOffshore(true);
                info.setEnvironment("offshore");
                String distText = (distanceKm != null) ? (distanceKm + " km") : "";
                info.setDisplayLocation(region + " (Türkiye kıyısına • " + nearDist + " açıklarında • " + distText + ")");
            } else if (isLake) {
                info.setIsOffshore(false);
                info.setEnvironment("lake");
                String distText = (distanceKm != null) ? (distanceKm + " km") : "";
                info.setDisplayLocation(region + " (" + nearDist + " kıyısına • " + distText + ")");
            } else {
                info.setIsOffshore(false);
                info.setEnvironment("cross_border");
                String distText = (distanceKm != null) ? (distanceKm + " km") : "";
                info.setDisplayLocation(region + " (" + nearDist + " sınırında • " + distText + ")");
            }
            return info;
        }

        String foldedPlace = foldTurkish(trimmed);
        String foldedProvince = foldTurkish(province);
        String foldedDistrict = foldTurkish(district);

        // Check if pure sea without bracketed distance (e.g. "Ege Denizi", "Akdeniz", "Saros Körfezi")
        if (SEA_BODY_PATTERN.matcher(foldedPlace).matches()
                && !isKnownLandDistrict(foldedPlace, foldedProvince, foldedDistrict)) {
            info.setIsOffshore(true);
            info.setEnvironment("offshore");
            info.setDisplayLocation(trimmed + " (Açık Deniz)");
            if (district != null && !district.isBlank()) {
                info.setNearestSettlement(district + (province != null ? " (" + province + ")" : ""));
            }
            return info;
        }

        // Check if pure lake without bracketed distance (e.g. "Van Gölü", "Hazar Gölü")
        if (LAKE_BODY_PATTERN.matcher(foldedPlace).matches()) {
            info.setIsOffshore(false);
            info.setEnvironment("lake");
            info.setDisplayLocation(trimmed + " (Göl İçi)");
            if (district != null && !district.isBlank()) {
                info.setNearestSettlement(district + (province != null ? " (" + province + ")" : ""));
            }
            return info;
        }

        // Standard land earthquake
        info.setIsOffshore(false);
        info.setEnvironment("land");
        info.setDisplayLocation(trimmed);
        return info;
    }

    private boolean isKnownLandDistrict(String foldedPlace, String foldedProvince, String foldedDistrict) {
        boolean explicitSeaBody = foldedPlace.contains("denizi")
                || foldedPlace.contains("korfezi")
                || foldedPlace.contains("bogazi")
                || foldedPlace.contains("aciklari");
        if (explicitSeaBody) {
            return false;
        }
        // Denizli province/districts
        if (foldedProvince.contains("denizli") || foldedPlace.contains("denizli")) {
            return true;
        }
        // Karadeniz Ereğli (Zonguldak)
        if (foldedPlace.contains("karadeniz eregli") || foldedDistrict.contains("karadeniz eregli")) {
            return true;
        }
        // Marmaraereğlisi (Tekirdağ) & Marmara (Balıkesir)
        if (foldedPlace.contains("marmaraereglisi") || foldedPlace.contains("marmara ereglisi")) {
            return true;
        }
        // Akdeniz district of Mersin (e.g., "Akdeniz (Mersin)" or "MERSİN-AKDENİZ")
        if (foldedPlace.contains("akdeniz")
                && (foldedProvince.contains("mersin") || foldedPlace.contains("mersin") || "akdeniz".equals(foldedDistrict))) {
            return true;
        }
        // Körfez district of Kocaeli
        if (foldedPlace.contains("korfez")
                && (foldedProvince.contains("kocaeli") || foldedPlace.contains("kocaeli") || "korfez".equals(foldedDistrict))) {
            return true;
        }
        return false;
    }

    private static String foldTurkish(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        return input
                .replace('İ', 'i')
                .replace('I', 'i')
                .replace('ı', 'i')
                .replace('Ö', 'o')
                .replace('ö', 'o')
                .replace('Ü', 'u')
                .replace('ü', 'u')
                .replace('Ş', 's')
                .replace('ş', 's')
                .replace('Ç', 'c')
                .replace('ç', 'c')
                .replace('Ğ', 'g')
                .replace('ğ', 'g')
                .toLowerCase(Locale.ROOT);
    }

    private String buildDefaultPlace(String province, String district, String country) {
        if (district != null && province != null) {
            return district + " (" + province + ")";
        }
        if (province != null) return province;
        if (country != null) return country;
        return "Bilinmeyen Konum";
    }
}
