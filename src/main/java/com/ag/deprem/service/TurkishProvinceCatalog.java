package com.ag.deprem.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Authoritative catalog of Türkiye's 81 provinces for canonical SEO routing,
 * dynamic sitemaps, IndexNow notifications, and server-rendered metadata.
 */
public final class TurkishProvinceCatalog {

    public record ProvinceInfo(
            int plate,
            String name,
            String slug,
            String region,
            String tectonicSummary
    ) {}

    private static final String MARMARA_TECTONIC =
            "Marmara bölgesi, Kuzey Anadolu Fay Hattı'nın (KAF) kuzey ve güney kolları ile Marmara Denizi içindeki aktif segmentlerin etkisi altındadır.";
    private static final String EGE_TECTONIC =
            "Ege bölgesi, Batı Anadolu açılma rejimi kapsamında Gediz, Büyük Menderes ve Küçük Menderes graben sistemlerindeki normal faylarla karakterizedir.";
    private static final String AKDENIZ_TECTONIC =
            "Akdeniz bölgesi, Doğu Anadolu Fay Hattı'nın güney uzantıları, Ölü Deniz Fayı, Kıbrıs Yayı ve Isparta Açısı tektonik sistemlerinin etkileşim alanındadır.";
    private static final String IC_ANADOLU_TECTONIC =
            "İç Anadolu bölgesi, Tuz Gölü Fayı, Ecemiş Fay Zonu ve çevreleyen ana levha sınırlarının ikincil kırık sistemlerinden etkilenmektedir.";
    private static final String KARADENIZ_TECTONIC =
            "Karadeniz bölgesi, özellikle güney kesimlerinde Kuzey Anadolu Fay Hattı'nın (KAF) ana sağ-yanal doğrultu atımlı segmentlerinin etki alanında yer alır.";
    private static final String DOGU_ANADOLU_TECTONIC =
            "Doğu Anadolu bölgesi, Kuzey Anadolu ve Doğu Anadolu fay kuşaklarının Karlıova üçlü ekleminde kesiştiği sıkışma rejimi içinde yüksek sismik aktivite gösterir.";
    private static final String GUNEYDOGU_TECTONIC =
            "Güneydoğu Anadolu bölgesi, Arap ve Anadolu levhaları arasındaki Bitlis-Zagros kenet kuşağı ve Doğu Anadolu Fay Zonu'nun etkisi altındadır.";

    private static final List<ProvinceInfo> PROVINCES = List.of(
            new ProvinceInfo(1, "Adana", "adana", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(2, "Adıyaman", "adiyaman", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(3, "Afyonkarahisar", "afyonkarahisar", "Ege", EGE_TECTONIC),
            new ProvinceInfo(4, "Ağrı", "agri", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(5, "Amasya", "amasya", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(6, "Ankara", "ankara", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(7, "Antalya", "antalya", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(8, "Artvin", "artvin", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(9, "Aydın", "aydin", "Ege", EGE_TECTONIC),
            new ProvinceInfo(10, "Balıkesir", "balikesir", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(11, "Bilecik", "bilecik", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(12, "Bingöl", "bingol", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(13, "Bitlis", "bitlis", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(14, "Bolu", "bolu", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(15, "Burdur", "burdur", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(16, "Bursa", "bursa", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(17, "Çanakkale", "canakkale", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(18, "Çankırı", "cankiri", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(19, "Çorum", "corum", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(20, "Denizli", "denizli", "Ege", EGE_TECTONIC),
            new ProvinceInfo(21, "Diyarbakır", "diyarbakir", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(22, "Edirne", "edirne", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(23, "Elazığ", "elazig", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(24, "Erzincan", "erzincan", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(25, "Erzurum", "erzurum", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(26, "Eskişehir", "eskisehir", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(27, "Gaziantep", "gaziantep", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(28, "Giresun", "giresun", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(29, "Gümüşhane", "gumushane", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(30, "Hakkari", "hakkari", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(31, "Hatay", "hatay", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(32, "Isparta", "isparta", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(33, "Mersin", "mersin", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(34, "İstanbul", "istanbul", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(35, "İzmir", "izmir", "Ege", EGE_TECTONIC),
            new ProvinceInfo(36, "Kars", "kars", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(37, "Kastamonu", "kastamonu", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(38, "Kayseri", "kayseri", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(39, "Kırklareli", "kirklareli", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(40, "Kırşehir", "kirsehir", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(41, "Kocaeli", "kocaeli", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(42, "Konya", "konya", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(43, "Kütahya", "kutahya", "Ege", EGE_TECTONIC),
            new ProvinceInfo(44, "Malatya", "malatya", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(45, "Manisa", "manisa", "Ege", EGE_TECTONIC),
            new ProvinceInfo(46, "Kahramanmaraş", "kahramanmaras", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(47, "Mardin", "mardin", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(48, "Muğla", "mugla", "Ege", EGE_TECTONIC),
            new ProvinceInfo(49, "Muş", "mus", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(50, "Nevşehir", "nevsehir", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(51, "Niğde", "nigde", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(52, "Ordu", "ordu", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(53, "Rize", "rize", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(54, "Sakarya", "sakarya", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(55, "Samsun", "samsun", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(56, "Siirt", "siirt", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(57, "Sinop", "sinop", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(58, "Sivas", "sivas", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(59, "Tekirdağ", "tekirdag", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(60, "Tokat", "tokat", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(61, "Trabzon", "trabzon", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(62, "Tunceli", "tunceli", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(63, "Şanlıurfa", "sanliurfa", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(64, "Uşak", "usak", "Ege", EGE_TECTONIC),
            new ProvinceInfo(65, "Van", "van", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(66, "Yozgat", "yozgat", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(67, "Zonguldak", "zonguldak", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(68, "Aksaray", "aksaray", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(69, "Bayburt", "bayburt", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(70, "Karaman", "karaman", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(71, "Kırıkkale", "kirikkale", "İç Anadolu", IC_ANADOLU_TECTONIC),
            new ProvinceInfo(72, "Batman", "batman", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(73, "Şırnak", "sirnak", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(74, "Bartın", "bartin", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(75, "Ardahan", "ardahan", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(76, "Iğdır", "igdir", "Doğu Anadolu", DOGU_ANADOLU_TECTONIC),
            new ProvinceInfo(77, "Yalova", "yalova", "Marmara", MARMARA_TECTONIC),
            new ProvinceInfo(78, "Karabük", "karabuk", "Karadeniz", KARADENIZ_TECTONIC),
            new ProvinceInfo(79, "Kilis", "kilis", "Güneydoğu Anadolu", GUNEYDOGU_TECTONIC),
            new ProvinceInfo(80, "Osmaniye", "osmaniye", "Akdeniz", AKDENIZ_TECTONIC),
            new ProvinceInfo(81, "Düzce", "duzce", "Karadeniz", KARADENIZ_TECTONIC)
    );

    private static final List<String> ALL_SLUGS = PROVINCES.stream()
            .map(ProvinceInfo::slug)
            .toList();

    private static final Map<String, ProvinceInfo> BY_SLUG;
    private static final Map<String, ProvinceInfo> BY_FOLDED_KEY;

    static {
        Map<String, ProvinceInfo> slugMap = new LinkedHashMap<>();
        Map<String, ProvinceInfo> foldedMap = new LinkedHashMap<>();
        for (ProvinceInfo info : PROVINCES) {
            slugMap.put(info.slug(), info);
            foldedMap.put(info.slug(), info);
            foldedMap.put(TurkishTextNormalizer.fold(info.name()), info);
        }
        // Common Turkish province aliases found in AFAD/KOERI bulletins
        addAlias(foldedMap, slugMap, "antep", "gaziantep");
        addAlias(foldedMap, slugMap, "maras", "kahramanmaras");
        addAlias(foldedMap, slugMap, "urfa", "sanliurfa");
        addAlias(foldedMap, slugMap, "afyon", "afyonkarahisar");
        addAlias(foldedMap, slugMap, "icel", "mersin");
        addAlias(foldedMap, slugMap, "izmit", "kocaeli");
        addAlias(foldedMap, slugMap, "adapazari", "sakarya");
        addAlias(foldedMap, slugMap, "antakya", "hatay");
        addAlias(foldedMap, slugMap, "dersim", "tunceli");

        BY_SLUG = Collections.unmodifiableMap(slugMap);
        BY_FOLDED_KEY = Collections.unmodifiableMap(foldedMap);
    }

    private static void addAlias(Map<String, ProvinceInfo> foldedMap,
                                 Map<String, ProvinceInfo> slugMap,
                                 String alias,
                                 String targetSlug) {
        ProvinceInfo target = slugMap.get(targetSlug);
        if (target != null) {
            foldedMap.put(alias, target);
        }
    }

    private TurkishProvinceCatalog() {}

    public static List<ProvinceInfo> all() {
        return PROVINCES;
    }

    public static List<String> allSlugs() {
        return ALL_SLUGS;
    }

    public static Optional<ProvinceInfo> findBySlug(String slug) {
        if (slug == null || slug.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_SLUG.get(slug.trim().toLowerCase(Locale.ROOT)));
    }

    public static List<ProvinceInfo> findByRegion(String region) {
        if (region == null || region.isBlank()) {
            return List.of();
        }
        return PROVINCES.stream()
                .filter(p -> region.equals(p.region()))
                .toList();
    }

    /**
     * Resolves an earthquake's province field or free-text location description to a canonical province.
     */
    public static Optional<ProvinceInfo> findByLocation(String province, String locationText) {
        Optional<ProvinceInfo> direct = matchFoldedText(province);
        if (direct.isPresent()) {
            return direct;
        }
        return matchFoldedText(locationText);
    }

    private static Optional<ProvinceInfo> matchFoldedText(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String folded = TurkishTextNormalizer.fold(raw.trim());
        if (folded.isEmpty()) {
            return Optional.empty();
        }
        ProvinceInfo exact = BY_FOLDED_KEY.get(folded);
        if (exact != null) {
            return Optional.of(exact);
        }
        // Check tokens separated by whitespace, parentheses, hyphens, commas, or slashes
        String[] tokens = folded.split("[^a-z]+");
        for (int i = tokens.length - 1; i >= 0; i--) {
            String token = tokens[i];
            if (token.length() < 3) {
                continue;
            }
            ProvinceInfo match = BY_FOLDED_KEY.get(token);
            if (match != null) {
                return Optional.of(match);
            }
        }
        return Optional.empty();
    }

    /**
     * Encodes an earthquake identifier (e.g. "afad:731199" -> "afad%3A731199") to match
     * JavaScript's encodeURIComponent so SSR canonicals, sitemaps, IndexNow, and SPA share links agree.
     */
    public static String encodeEventPathSegment(String eventId) {
        if (eventId == null) {
            return "";
        }
        return URLEncoder.encode(eventId.trim(), StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("%7E", "~");
    }
}
