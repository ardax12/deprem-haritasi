package com.ag.deprem.service;

import com.ag.deprem.model.dto.EarthquakeDetailDto;
import com.ag.deprem.model.dto.EarthquakeItemDto;
import com.ag.deprem.model.dto.MagnitudeDto;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server-side HTML metadata, Schema.org JSON-LD, and crawler-fallback renderer
 * for canonical SPA routes (/, /son-depremler/{slug}, /deprem/{id}).
 */
@Service
public class SeoHtmlRenderer {

    private static final String STATIC_INDEX_LOCATION = "classpath:/static/index.html";
    private static final String FALLBACK_START_MARKER = "<div id=\"crawler-fallback\"";
    private static final String FALLBACK_END_SENTINEL = "<span id=\"crawler-fallback-end\" hidden></span>";
    private static final String DEFAULT_OG_IMAGE_PATH = "/seo/deprem-haritasi-og.png";

    private static final ZoneId ISTANBUL_ZONE = ZoneId.of("Europe/Istanbul");
    private static final DateTimeFormatter TSI_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss", Locale.ROOT);
    private static final DateTimeFormatter UTC_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);

    private static final Pattern TITLE_PATTERN = Pattern.compile("<title>.*?</title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern META_DESC_PATTERN = Pattern.compile("<meta\\s+name=\"description\"[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern CANONICAL_PATTERN = Pattern.compile("<link\\s+rel=\"canonical\"[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREFLANG_TR_PATTERN = Pattern.compile("<link\\s+rel=\"alternate\"\\s+hreflang=\"tr\"[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREFLANG_DEFAULT_PATTERN = Pattern.compile("<link\\s+rel=\"alternate\"\\s+hreflang=\"x-default\"[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern JSON_LD_PATTERN = Pattern.compile(
            "<script\\s+id=\"schema-org-seo\"\\s+type=\"application/ld\\+json\">.*?</script>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE
    );

    private static final String FALLBACK_TEMPLATE = """
            <!doctype html>
            <html lang="tr">
              <head>
                <meta charset="UTF-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover" />
                <title>Türkiye Deprem Haritası ve Canlı Depremler | AFAD ve Kandilli Verileri</title>
                <meta name="description" content="AFAD ve Kandilli Rasathanesi verileriyle Türkiye ve yakın çevresindeki güncel depremleri interaktif harita ve anlık liste üzerinden takip edin." />
                <meta name="robots" content="index, follow, max-image-preview:large, max-snippet:-1" />
                <link rel="canonical" href="https://depremharitasi.net/" />
                <link rel="alternate" hreflang="tr" href="https://depremharitasi.net/" />
                <link rel="alternate" hreflang="x-default" href="https://depremharitasi.net/" />
                <meta property="og:type" content="website" />
                <meta property="og:site_name" content="Türkiye Deprem Haritası" />
                <meta property="og:locale" content="tr_TR" />
                <meta property="og:url" content="https://depremharitasi.net/" />
                <meta property="og:title" content="Türkiye Deprem Haritası ve Canlı Depremler | AFAD ve Kandilli Verileri" />
                <meta property="og:description" content="AFAD ve Kandilli Rasathanesi verileriyle Türkiye ve yakın çevresindeki güncel depremleri interaktif harita ve anlık liste üzerinden takip edin." />
                <meta property="og:image" content="https://depremharitasi.net/seo/deprem-haritasi-og.png" />
                <meta property="og:image:type" content="image/png" />
                <meta property="og:image:width" content="1200" />
                <meta property="og:image:height" content="630" />
                <meta property="og:image:alt" content="Türkiye Deprem Haritası ve Canlı Depremler | AFAD ve Kandilli Verileri" />
                <meta name="twitter:card" content="summary_large_image" />
                <meta name="twitter:url" content="https://depremharitasi.net/" />
                <meta name="twitter:title" content="Türkiye Deprem Haritası ve Canlı Depremler | AFAD ve Kandilli Verileri" />
                <meta name="twitter:description" content="AFAD ve Kandilli Rasathanesi verileriyle Türkiye ve yakın çevresindeki güncel depremleri interaktif harita ve anlık liste üzerinden takip edin." />
                <meta name="twitter:image" content="https://depremharitasi.net/seo/deprem-haritasi-og.png" />
                <meta name="twitter:image:alt" content="Türkiye Deprem Haritası ve Canlı Depremler | AFAD ve Kandilli Verileri" />
                <script id="schema-org-seo" type="application/ld+json">{}</script>
              </head>
              <body>
                <div id="root">
                  <div id="crawler-fallback"></div><span id="crawler-fallback-end" hidden></span>
                </div>
              </body>
            </html>
            """;

    private final ResourceLoader resourceLoader;
    private final ObjectMapper objectMapper;
    private volatile String cachedTemplate;

    public SeoHtmlRenderer(ResourceLoader resourceLoader, ObjectMapper objectMapper) {
        this.resourceLoader = resourceLoader;
        this.objectMapper = objectMapper;
    }

    public String renderHomePage(String baseUrl, List<EarthquakeItemDto> recentEvents) {
        String canonicalUrl = baseUrl + "/";
        String title = "Türkiye Deprem Haritası ve Canlı Son Depremler | AFAD ve Kandilli Verileri";
        String description = "AFAD ve Boğaziçi Üniversitesi Kandilli Rasathanesi açık verileriyle Türkiye ve yakın çevresindeki güncel depremleri canlı harita, odak derinliği, büyüklük ve revizyon geçmişiyle izleyin.";

        List<Map<String, Object>> graph = new ArrayList<>();
        graph.add(buildOrganizationNode(baseUrl));
        graph.add(buildWebSiteNode(baseUrl));
        graph.add(buildWebApplicationNode(baseUrl));
        graph.add(buildDatasetNode(baseUrl, recentEvents));
        graph.add(buildBreadcrumbNode(List.of(Map.entry("Ana Sayfa", canonicalUrl))));
        graph.add(buildFaqPageNode(baseUrl));

        String fallbackHtml = buildHomeFallbackHtml(recentEvents);
        return applySeoMetadata(loadTemplate(), baseUrl, canonicalUrl, title, description, "website", graph, fallbackHtml);
    }

    public String renderProvincePage(String baseUrl,
                                     TurkishProvinceCatalog.ProvinceInfo province,
                                     List<EarthquakeItemDto> provinceEvents) {
        String canonicalUrl = baseUrl + "/son-depremler/" + province.slug();
        String title = province.name() + " Son Depremler - Canlı Deprem Haritası | AFAD ve Kandilli";
        String description = buildProvinceDescription(province, provinceEvents);

        List<Map<String, Object>> graph = new ArrayList<>();
        graph.add(buildOrganizationNode(baseUrl));
        graph.add(buildWebSiteNode(baseUrl));
        graph.add(buildWebApplicationNode(baseUrl));
        graph.add(buildCollectionPageNode(canonicalUrl, title, description, province));
        graph.add(buildBreadcrumbNode(List.of(
                Map.entry("Ana Sayfa", baseUrl + "/"),
                Map.entry(province.name() + " Son Depremler", canonicalUrl)
        )));

        String fallbackHtml = buildProvinceFallbackHtml(province, provinceEvents);
        return applySeoMetadata(loadTemplate(), baseUrl, canonicalUrl, title, description, "website", graph, fallbackHtml);
    }

    public String renderEventPage(String baseUrl, EarthquakeDetailDto detail) {
        EarthquakeItemDto item = detail.getCurrent();
        String canonicalUrl = baseUrl + "/deprem/" + TurkishProvinceCatalog.encodeEventPathSegment(item.getId());
        String displayLocation = resolveDisplayLocation(item);
        String magCompact = formatMagnitudeCompact(item.getMagnitude());
        String magWithScale = formatMagnitudeWithScale(item.getMagnitude());
        String depthText = formatDepth(item.getDepthKm());
        String sourceLabel = formatSourceLabel(item.getSource());
        String occurredTsiUtc = formatTsiWithUtc(item.getOccurredAt());

        String title = magCompact + " - " + displayLocation + " Depremi | Türkiye Deprem Haritası";
        String description = displayLocation + " bölgesinde " + occurredTsiUtc + " tarihinde gerçekleşen "
                + magWithScale + " büyüklüğündeki depremin odak derinliği (" + depthText
                + "), koordinatları ve " + sourceLabel + " sismik bülten kayıtları.";

        Optional<TurkishProvinceCatalog.ProvinceInfo> provinceOpt =
                TurkishProvinceCatalog.findByLocation(item.getProvince(), item.getPlace());

        List<Map.Entry<String, String>> crumbs = new ArrayList<>();
        crumbs.add(Map.entry("Ana Sayfa", baseUrl + "/"));
        provinceOpt.ifPresent(p -> crumbs.add(Map.entry(p.name() + " Son Depremler", baseUrl + "/son-depremler/" + p.slug())));
        crumbs.add(Map.entry(displayLocation + " Depremi", canonicalUrl));

        List<Map<String, Object>> graph = new ArrayList<>();
        graph.add(buildOrganizationNode(baseUrl));
        graph.add(buildWebSiteNode(baseUrl));
        graph.add(buildEventWebPageNode(canonicalUrl, title, description, item, displayLocation));
        graph.add(buildBreadcrumbNode(crumbs));

        String fallbackHtml = buildEventFallbackHtml(detail, displayLocation, provinceOpt.orElse(null));
        return applySeoMetadata(loadTemplate(), baseUrl, canonicalUrl, title, description, "article", graph, fallbackHtml);
    }

    private String applySeoMetadata(String template,
                                    String baseUrl,
                                    String canonicalUrl,
                                    String title,
                                    String description,
                                    String ogType,
                                    List<Map<String, Object>> jsonLdGraph,
                                    String fallbackInnerHtml) {
        String safeTitle = escapeHtml(title);
        String safeDesc = escapeHtml(description);
        String safeCanonical = escapeHtml(canonicalUrl);
        String safeOgImage = escapeHtml(baseUrl + DEFAULT_OG_IMAGE_PATH);

        String html = replaceFirst(template, TITLE_PATTERN, "<title>" + safeTitle + "</title>");
        html = replaceFirst(html, META_DESC_PATTERN, "<meta name=\"description\" content=\"" + safeDesc + "\" />");

        String canonicalAndHreflang = "<link rel=\"canonical\" href=\"" + safeCanonical + "\" />";
        if (!HREFLANG_TR_PATTERN.matcher(html).find()) {
            canonicalAndHreflang += "\n    <link rel=\"alternate\" hreflang=\"tr\" href=\"" + safeCanonical + "\" />"
                    + "\n    <link rel=\"alternate\" hreflang=\"x-default\" href=\"" + safeCanonical + "\" />";
        }
        html = replaceFirst(html, CANONICAL_PATTERN, canonicalAndHreflang);
        html = replaceFirst(html, HREFLANG_TR_PATTERN, "<link rel=\"alternate\" hreflang=\"tr\" href=\"" + safeCanonical + "\" />");
        html = replaceFirst(html, HREFLANG_DEFAULT_PATTERN, "<link rel=\"alternate\" hreflang=\"x-default\" href=\"" + safeCanonical + "\" />");

        html = replaceMetaByProperty(html, "og:type", ogType);
        html = replaceMetaByProperty(html, "og:url", canonicalUrl);
        html = replaceMetaByProperty(html, "og:title", title);
        html = replaceMetaByProperty(html, "og:description", description);
        html = replaceMetaByProperty(html, "og:image", baseUrl + DEFAULT_OG_IMAGE_PATH);
        html = replaceMetaByProperty(html, "og:image:alt", title);

        html = replaceMetaByName(html, "twitter:url", canonicalUrl);
        html = replaceMetaByName(html, "twitter:title", title);
        html = replaceMetaByName(html, "twitter:description", description);
        html = replaceMetaByName(html, "twitter:image", baseUrl + DEFAULT_OG_IMAGE_PATH);
        html = replaceMetaByName(html, "twitter:image:alt", title);

        String jsonLd = serializeJsonLd(jsonLdGraph);
        html = replaceFirst(
                html,
                JSON_LD_PATTERN,
                "<script id=\"schema-org-seo\" type=\"application/ld+json\">\n" + jsonLd + "\n    </script>"
        );

        // Replace fallback block safely between start marker and sentinel
        int startIdx = html.indexOf(FALLBACK_START_MARKER);
        int endIdx = html.indexOf(FALLBACK_END_SENTINEL);
        if (startIdx >= 0 && endIdx > startIdx) {
            String replacement = "<div id=\"crawler-fallback\" style=\"max-width: 900px; margin: 0 auto; padding: 24px; background-color: #090d16; color: #f8fafc; display: block;\">\n"
                    + fallbackInnerHtml
                    + "\n      </div>" + FALLBACK_END_SENTINEL;
            html = html.substring(0, startIdx) + replacement + html.substring(endIdx + FALLBACK_END_SENTINEL.length());
        } else if (safeOgImage.isEmpty()) {
            return html;
        }

        return html;
    }

    private String buildHomeFallbackHtml(List<EarthquakeItemDto> recentEvents) {
        StringBuilder sb = new StringBuilder();
        sb.append("<header style=\"margin-bottom: 24px;\">");
        sb.append("<h1 style=\"font-size: 1.65rem; font-weight: 700; color: #f8fafc; margin-bottom: 8px;\">Türkiye Deprem Haritası ve Canlı Son Depremler</h1>");
        sb.append("<p style=\"color: #94a3b8; font-size: 0.95rem; line-height: 1.6;\">AFAD ve Boğaziçi Üniversitesi Kandilli Rasathanesi kamuya açık verileriyle Türkiye ve yakın çevresindeki güncel depremleri harita, liste, odak derinliği ve büyüklük parametreleriyle inceleyin.</p>");
        sb.append("</header>");

        sb.append("<section id=\"ssr-recent-earthquakes\" style=\"margin-bottom: 24px;\">");
        sb.append("<h2 style=\"font-size: 1.15rem; color: #38bdf8; margin-bottom: 12px;\">Son Kaydedilen Depremler</h2>");
        appendEarthquakeListHtml(sb, recentEvents, "Henüz kayıtlı deprem verisi bulunmuyor.");
        sb.append("</section>");

        sb.append("<section style=\"margin-bottom: 24px;\">");
        sb.append("<h2 style=\"font-size: 1.15rem; color: #38bdf8; margin-bottom: 12px;\">81 İl İçin Son Depremler</h2>");
        sb.append("<nav aria-label=\"İllere Göre Son Depremler\" style=\"display: flex; flex-wrap: wrap; gap: 8px;\">");
        for (TurkishProvinceCatalog.ProvinceInfo p : TurkishProvinceCatalog.all()) {
            sb.append("<a href=\"/son-depremler/").append(p.slug())
                    .append("\" style=\"color: #38bdf8; text-decoration: none; background: #131c2e; padding: 6px 10px; border-radius: 6px; font-size: 0.85rem; border: 1px solid #1e293b;\">")
                    .append(escapeHtml(p.name())).append(" Son Depremler</a>");
        }
        sb.append("</nav>");
        sb.append("</section>");

        sb.append("<footer style=\"border-top: 1px solid #1e293b; padding-top: 16px; color: #94a3b8; font-size: 0.8rem; line-height: 1.6;\">");
        sb.append("<p>Bu platform bağımsız bir açık veri izleme arayüzüdür; resmi acil durum veya erken uyarı sistemi değildir. Veri kaynakları: AFAD, Boğaziçi Üniversitesi Kandilli Rasathanesi (KOERI-BDTİM), MTA ve OpenStreetMap.</p>");
        sb.append("</footer>");
        return sb.toString();
    }

    private String buildProvinceFallbackHtml(TurkishProvinceCatalog.ProvinceInfo province,
                                             List<EarthquakeItemDto> events) {
        StringBuilder sb = new StringBuilder();
        sb.append("<nav aria-label=\"İçerik yolu\" style=\"margin-bottom: 12px; font-size: 0.85rem; color: #94a3b8;\">");
        sb.append("<a href=\"/\" style=\"color: #38bdf8; text-decoration: none;\">Ana Sayfa</a> &rsaquo; ");
        sb.append("<span>").append(escapeHtml(province.name())).append(" Son Depremler</span>");
        sb.append("</nav>");

        sb.append("<header style=\"margin-bottom: 24px;\">");
        sb.append("<h1 style=\"font-size: 1.65rem; font-weight: 700; color: #f8fafc; margin-bottom: 8px;\">")
                .append(escapeHtml(province.name())).append(" Son Depremler ve Canlı Deprem Haritası</h1>");
        sb.append("<p style=\"color: #cbd5e1; font-size: 0.95rem; line-height: 1.6;\">")
                .append(escapeHtml(province.name())).append(" (").append(escapeHtml(province.region()))
                .append(") ve çevresinde AFAD ile Kandilli Rasathanesi tarafından kaydedilen güncel sismik hareketlilik. ")
                .append(escapeHtml(province.tectonicSummary())).append("</p>");
        sb.append("</header>");

        sb.append("<section id=\"ssr-recent-earthquakes\" style=\"margin-bottom: 24px;\">");
        sb.append("<h2 style=\"font-size: 1.15rem; color: #38bdf8; margin-bottom: 12px;\">")
                .append(escapeHtml(province.name())).append(" Güncel Deprem Kayıtları</h2>");
        appendEarthquakeListHtml(sb, events, province.name() + " için son 30 gün içinde eşleşen kayıt bulunamadı.");
        sb.append("</section>");

        List<TurkishProvinceCatalog.ProvinceInfo> regionPeers = TurkishProvinceCatalog.findByRegion(province.region());
        sb.append("<section style=\"margin-bottom: 24px;\">");
        sb.append("<h2 style=\"font-size: 1.1rem; color: #38bdf8; margin-bottom: 10px;\">")
                .append(escapeHtml(province.region())).append(" Bölgesi Diğer İller</h2>");
        sb.append("<nav aria-label=\"Bölge İlleri\" style=\"display: flex; flex-wrap: wrap; gap: 8px;\">");
        for (TurkishProvinceCatalog.ProvinceInfo peer : regionPeers) {
            if (peer.slug().equals(province.slug())) {
                continue;
            }
            sb.append("<a href=\"/son-depremler/").append(peer.slug())
                    .append("\" style=\"color: #38bdf8; text-decoration: none; background: #131c2e; padding: 6px 10px; border-radius: 6px; font-size: 0.85rem; border: 1px solid #1e293b;\">")
                    .append(escapeHtml(peer.name())).append(" Son Depremler</a>");
        }
        sb.append("</nav>");
        sb.append("</section>");

        sb.append("<footer style=\"border-top: 1px solid #1e293b; padding-top: 16px; color: #94a3b8; font-size: 0.8rem;\">");
        sb.append("<p>Bağımsız açık veri bilgilendirme platformudur; resmi acil durum uyarı sistemi değildir. Kaynaklar: AFAD, Kandilli Rasathanesi (KOERI), MTA, OpenStreetMap.</p>");
        sb.append("</footer>");
        return sb.toString();
    }

    private String buildEventFallbackHtml(EarthquakeDetailDto detail,
                                          String displayLocation,
                                          TurkishProvinceCatalog.ProvinceInfo province) {
        EarthquakeItemDto item = detail.getCurrent();
        String magWithScale = formatMagnitudeWithScale(item.getMagnitude());
        String depthText = formatDepth(item.getDepthKm());
        String timeText = formatTsiWithUtc(item.getOccurredAt());
        String sourceLabel = formatSourceLabel(item.getSource());
        String coords = String.format(Locale.ROOT, "%.4f°K, %.4f°D", item.getLatitude(), item.getLongitude());

        StringBuilder sb = new StringBuilder();
        sb.append("<nav aria-label=\"İçerik yolu\" style=\"margin-bottom: 12px; font-size: 0.85rem; color: #94a3b8;\">");
        sb.append("<a href=\"/\" style=\"color: #38bdf8; text-decoration: none;\">Ana Sayfa</a>");
        if (province != null) {
            sb.append(" &rsaquo; <a href=\"/son-depremler/").append(province.slug())
                    .append("\" style=\"color: #38bdf8; text-decoration: none;\">")
                    .append(escapeHtml(province.name())).append(" Son Depremler</a>");
        }
        sb.append(" &rsaquo; <span>").append(escapeHtml(displayLocation)).append("</span>");
        sb.append("</nav>");

        sb.append("<article style=\"background: #131c2e; padding: 20px; border-radius: 8px; border: 1px solid #1e293b; margin-bottom: 24px;\">");
        sb.append("<h1 style=\"font-size: 1.55rem; font-weight: 700; color: #f8fafc; margin-bottom: 12px;\">")
                .append(escapeHtml(magWithScale)).append(" - ").append(escapeHtml(displayLocation)).append(" Depremi</h1>");
        sb.append("<dl style=\"display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 12px; color: #cbd5e1; font-size: 0.9rem;\">");
        appendDefinitionItem(sb, "Büyüklük", magWithScale);
        appendDefinitionItem(sb, "Odak Derinliği", depthText);
        appendDefinitionItem(sb, "Tarih ve Saat", timeText);
        appendDefinitionItem(sb, "Koordinat", coords);
        appendDefinitionItem(sb, "Veri Kaynağı", sourceLabel);
        appendDefinitionItem(sb, "Revizyon", "Rev. " + item.getRevisionNumber());
        sb.append("</dl>");

        if (detail.getMatchedPartner() != null) {
            EarthquakeItemDto partner = detail.getMatchedPartner();
            sb.append("<p style=\"margin-top: 12px; color: #94a3b8; font-size: 0.875rem;\">Karşı Kurum Kaydı (")
                    .append(escapeHtml(formatSourceLabel(partner.getSource()))).append("): ")
                    .append(escapeHtml(formatMagnitudeWithScale(partner.getMagnitude()))).append(" · ")
                    .append(escapeHtml(formatDepth(partner.getDepthKm()))).append("</p>");
        }
        sb.append("</article>");

        sb.append("<footer style=\"border-top: 1px solid #1e293b; padding-top: 16px; color: #94a3b8; font-size: 0.8rem;\">");
        sb.append("<p>Bu kayıt AFAD / Kandilli Rasathanesi açık bültenlerinden derlenmiştir. Resmi acil durum yönlendirmesi değildir.</p>");
        sb.append("</footer>");
        return sb.toString();
    }

    private void appendEarthquakeListHtml(StringBuilder sb, List<EarthquakeItemDto> events, String emptyMessage) {
        if (events == null || events.isEmpty()) {
            sb.append("<p style=\"color: #94a3b8; font-size: 0.9rem;\">").append(escapeHtml(emptyMessage)).append("</p>");
            return;
        }
        sb.append("<ul style=\"list-style: none; padding: 0; margin: 0; display: grid; gap: 10px;\">");
        for (EarthquakeItemDto item : events) {
            String encodedId = TurkishProvinceCatalog.encodeEventPathSegment(item.getId());
            String displayLocation = resolveDisplayLocation(item);
            String magWithScale = formatMagnitudeWithScale(item.getMagnitude());
            String depthText = formatDepth(item.getDepthKm());
            String timeText = formatTsiWithUtc(item.getOccurredAt());
            String sourceLabel = formatSourceLabel(item.getSource());

            sb.append("<li style=\"background: #131c2e; border: 1px solid #1e293b; border-radius: 6px; padding: 12px;\">");
            sb.append("<a href=\"/deprem/").append(encodedId)
                    .append("\" style=\"color: #f8fafc; text-decoration: none; font-weight: 600; display: block; margin-bottom: 4px;\">")
                    .append(escapeHtml(magWithScale)).append(" — ").append(escapeHtml(displayLocation)).append("</a>");
            sb.append("<div style=\"color: #94a3b8; font-size: 0.82rem;\">")
                    .append(escapeHtml(timeText)).append(" · Derinlik: ").append(escapeHtml(depthText))
                    .append(" · Kaynak: ").append(escapeHtml(sourceLabel)).append("</div>");
            sb.append("</li>");
        }
        sb.append("</ul>");
    }

    private void appendDefinitionItem(StringBuilder sb, String label, String value) {
        sb.append("<div><dt style=\"color: #94a3b8; font-size: 0.8rem;\">")
                .append(escapeHtml(label))
                .append("</dt><dd style=\"margin: 2px 0 0; font-weight: 600; color: #f8fafc;\">")
                .append(escapeHtml(value))
                .append("</dd></div>");
    }

    private String buildProvinceDescription(TurkishProvinceCatalog.ProvinceInfo province,
                                            List<EarthquakeItemDto> events) {
        if (events != null && !events.isEmpty()) {
            EarthquakeItemDto latest = events.get(0);
            return province.name() + " ve çevresindeki son depremler: En güncel kayıt "
                    + formatMagnitudeWithScale(latest.getMagnitude()) + " ("
                    + resolveDisplayLocation(latest) + ", derinlik " + formatDepth(latest.getDepthKm())
                    + "). AFAD ve Kandilli canlı fay haritası ile anlık izleyin.";
        }
        return province.name() + " ve çevresinde meydana gelen güncel depremler, son sarsıntı listesi, odak derinliği ve AFAD / Kandilli canlı fay haritası.";
    }

    private Map<String, Object> buildOrganizationNode(String baseUrl) {
        Map<String, Object> logo = new LinkedHashMap<>();
        logo.put("@type", "ImageObject");
        logo.put("url", baseUrl + "/icons/icon-512.png");

        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "Organization");
        node.put("@id", baseUrl + "/#organization");
        node.put("name", "Türkiye Deprem Haritası");
        node.put("url", baseUrl + "/");
        node.put("logo", logo);
        return node;
    }

    private Map<String, Object> buildWebSiteNode(String baseUrl) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "WebSite");
        node.put("@id", baseUrl + "/#website");
        node.put("url", baseUrl + "/");
        node.put("name", "Türkiye Deprem Haritası");
        node.put("alternateName", List.of("Deprem Haritası", "Türkiye Canlı Deprem İzleme", "AFAD ve Kandilli Deprem Haritası"));
        node.put("inLanguage", "tr-TR");
        node.put("publisher", Map.of("@id", baseUrl + "/#organization"));
        return node;
    }

    private Map<String, Object> buildWebApplicationNode(String baseUrl) {
        Map<String, Object> offer = new LinkedHashMap<>();
        offer.put("@type", "Offer");
        offer.put("price", "0");
        offer.put("priceCurrency", "TRY");
        offer.put("url", baseUrl + "/");

        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "WebApplication");
        node.put("@id", baseUrl + "/#webapp");
        node.put("name", "Türkiye Deprem Haritası");
        node.put("alternateName", "AFAD ve Kandilli Güncel Deprem İzleme Haritası");
        node.put("url", baseUrl + "/");
        node.put("description", "AFAD ve Kandilli Rasathanesi (KOERI-BDTİM) açık verileriyle Türkiye ve yakın çevresindeki güncel depremleri harita ve liste üzerinden takip edin.");
        node.put("applicationCategory", "UtilitiesApplication");
        node.put("operatingSystem", "All");
        node.put("inLanguage", "tr-TR");
        node.put("offers", offer);
        return node;
    }

    private Map<String, Object> buildDatasetNode(String baseUrl, List<EarthquakeItemDto> recentEvents) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "Dataset");
        node.put("@id", baseUrl + "/#dataset");
        node.put("name", "Türkiye Güncel Deprem Kataloğu (AFAD & Kandilli Rasathanesi)");
        node.put("description", "AFAD Deprem Dairesi ve Boğaziçi Üniversitesi Kandilli Rasathanesi açık bültenlerinden derlenen Türkiye ve çevresi güncel deprem kayıtları, büyüklük ölçekleri, odak derinlikleri ve revizyon geçmişi.");
        node.put("url", baseUrl + "/");
        node.put("inLanguage", "tr-TR");
        node.put("isAccessibleForFree", true);
        node.put("creator", Map.of("@id", baseUrl + "/#organization"));
        node.put("spatialCoverage", Map.of("@type", "Place", "name", "Türkiye"));
        node.put("distribution", List.of(
                Map.of(
                        "@type", "DataDownload",
                        "encodingFormat", "application/json",
                        "contentUrl", baseUrl + "/archive/manifest.json"
                )
        ));
        if (recentEvents != null && !recentEvents.isEmpty() && recentEvents.get(0).getOccurredAt() != null) {
            node.put("dateModified", recentEvents.get(0).getOccurredAt().toString());
        }
        return node;
    }

    private Map<String, Object> buildCollectionPageNode(String canonicalUrl,
                                                        String title,
                                                        String description,
                                                        TurkishProvinceCatalog.ProvinceInfo province) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "CollectionPage");
        node.put("@id", canonicalUrl + "#webpage");
        node.put("url", canonicalUrl);
        node.put("name", title);
        node.put("description", description);
        node.put("inLanguage", "tr-TR");
        node.put("isPartOf", Map.of("@id", canonicalUrl.substring(0, canonicalUrl.indexOf("/son-depremler")) + "/#website"));
        node.put("about", Map.of(
                "@type", "AdministrativeArea",
                "name", province.name(),
                "containedInPlace", Map.of("@type", "Country", "name", "Türkiye")
        ));
        return node;
    }

    private Map<String, Object> buildEventWebPageNode(String canonicalUrl,
                                                      String title,
                                                      String description,
                                                      EarthquakeItemDto item,
                                                      String displayLocation) {
        Map<String, Object> geo = new LinkedHashMap<>();
        geo.put("@type", "GeoCoordinates");
        geo.put("latitude", item.getLatitude());
        geo.put("longitude", item.getLongitude());

        Map<String, Object> place = new LinkedHashMap<>();
        place.put("@type", "Place");
        place.put("name", displayLocation);
        place.put("geo", geo);

        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "WebPage");
        node.put("@id", canonicalUrl + "#webpage");
        node.put("url", canonicalUrl);
        node.put("name", title);
        node.put("description", description);
        node.put("inLanguage", "tr-TR");
        if (item.getOccurredAt() != null) {
            node.put("datePublished", item.getOccurredAt().toString());
        }
        if (item.getRetrievedAt() != null) {
            node.put("dateModified", item.getRetrievedAt().toString());
        }
        node.put("about", place);
        return node;
    }

    private Map<String, Object> buildBreadcrumbNode(List<Map.Entry<String, String>> crumbs) {
        List<Map<String, Object>> elements = new ArrayList<>();
        for (int i = 0; i < crumbs.size(); i++) {
            Map<String, Object> el = new LinkedHashMap<>();
            el.put("@type", "ListItem");
            el.put("position", i + 1);
            el.put("name", crumbs.get(i).getKey());
            el.put("item", crumbs.get(i).getValue());
            elements.add(el);
        }
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "BreadcrumbList");
        node.put("itemListElement", elements);
        return node;
    }

    private Map<String, Object> buildFaqPageNode(String baseUrl) {
        List<Map<String, Object>> questions = List.of(
                faqItem(
                        "Türkiye Deprem Haritası verileri nereden alınmaktadır?",
                        "Haritada sunulan tüm sarsıntı verileri, T.C. İçişleri Bakanlığı Afet ve Acil Durum Yönetimi Başkanlığı (AFAD) Deprem Dairesi Başkanlığı ve Boğaziçi Üniversitesi Kandilli Rasathanesi (KOERI-BDTİM) açık servislerinden otomatik olarak derlenmektedir."
                ),
                faqItem(
                        "AFAD ile Kandilli Rasathanesi deprem verileri arasında neden fark olabilir?",
                        "AFAD ve Kandilli Rasathanesi farklı sismik istasyon ağlarına ve farklı jeolojik hesaplama modellerine sahiptir. Depremin ilk anlarında otomatik hesaplamalar farklılık gösterebilir; sismologların manuel revizyonları sonrasında veriler birbirine yaklaşır."
                ),
                faqItem(
                        "Deprem büyüklük türleri (Mw, ML, Md) ne anlama gelir?",
                        "Mw (Moment Büyüklüğü), açığa çıkan fiziksel enerjiyi ölçen en güvenilir büyüklük birimidir. ML (Yerel Büyüklük / Richter), yerel sismografların genliğine dayanır. Md (Süreye Bağlı Büyüklük) ise sarsıntı sinyalinin süresinden hesaplanır."
                ),
                faqItem(
                        "Deprem haritası verileri ne sıklıkla güncellenir?",
                        "Arka planda AFAD verileri 2 dakikada bir, Kandilli Rasathanesi verileri ise 3 dakikada bir otomatik olarak taranır. Kullanıcılar ayrıca arayüzdeki 'Yenile' butonuyla istedikleri an güncel verileri sorgulayabilir."
                ),
                faqItem(
                        "Deprem izleme haritası mobil cihazlarda ve çevrimdışı çalışır mı?",
                        "Evet. Proje Aşamalı Web Uygulaması (PWA) olarak geliştirilmiştir. Akıllı telefonunuza ana ekran uygulaması olarak yüklenebilir ve internet kesintilerinde cihaz hafızasına alınan son depremleri göstermeye devam eder."
                )
        );
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("@type", "FAQPage");
        node.put("@id", baseUrl + "/#faq");
        node.put("mainEntity", questions);
        return node;
    }

    private Map<String, Object> faqItem(String question, String answer) {
        Map<String, Object> accepted = new LinkedHashMap<>();
        accepted.put("@type", "Answer");
        accepted.put("text", answer);

        Map<String, Object> q = new LinkedHashMap<>();
        q.put("@type", "Question");
        q.put("name", question);
        q.put("acceptedAnswer", accepted);
        return q;
    }

    private String serializeJsonLd(List<Map<String, Object>> graph) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("@context", "https://schema.org");
        root.put("@graph", graph);
        try {
            String json = objectMapper.writeValueAsString(root);
            // Prevent </script> injection inside inline JSON-LD script blocks
            return json.replace("</", "<\\/");
        } catch (Exception e) {
            return "{}";
        }
    }

    private String loadTemplate() {
        String existing = cachedTemplate;
        if (existing != null) {
            return existing;
        }
        Resource resource = resourceLoader.getResource(STATIC_INDEX_LOCATION);
        if (resource.exists()) {
            try (InputStream is = resource.getInputStream()) {
                String loaded = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                if (!loaded.isBlank()) {
                    cachedTemplate = loaded;
                    return loaded;
                }
            } catch (IOException ignored) {
                // Fall through to built-in HTML shell
            }
        }
        return FALLBACK_TEMPLATE;
    }

    private static String replaceFirst(String input, Pattern pattern, String replacement) {
        Matcher matcher = pattern.matcher(input);
        if (!matcher.find()) {
            return input;
        }
        return matcher.replaceFirst(Matcher.quoteReplacement(replacement));
    }

    private static String replaceMetaByProperty(String html, String property, String content) {
        Pattern pattern = Pattern.compile(
                "<meta\\s+property=\"" + Pattern.quote(property) + "\"[^>]*>",
                Pattern.CASE_INSENSITIVE
        );
        return replaceFirst(html, pattern, "<meta property=\"" + property + "\" content=\"" + escapeHtml(content) + "\" />");
    }

    private static String replaceMetaByName(String html, String name, String content) {
        Pattern pattern = Pattern.compile(
                "<meta\\s+name=\"" + Pattern.quote(name) + "\"[^>]*>",
                Pattern.CASE_INSENSITIVE
        );
        return replaceFirst(html, pattern, "<meta name=\"" + name + "\" content=\"" + escapeHtml(content) + "\" />");
    }

    private static String resolveDisplayLocation(EarthquakeItemDto item) {
        if (item.getDisplayLocation() != null && !item.getDisplayLocation().isBlank()) {
            return item.getDisplayLocation().trim();
        }
        if (item.getPlace() != null && !item.getPlace().isBlank()) {
            return item.getPlace().trim();
        }
        if (item.getProvince() != null && !item.getProvince().isBlank()) {
            return item.getProvince().trim();
        }
        return "Türkiye";
    }

    private static String formatMagnitudeCompact(MagnitudeDto mag) {
        if (mag == null || mag.getValue() == null) {
            return "Büyüklük Raporlanmadı";
        }
        return String.format(Locale.ROOT, "%.1f", mag.getValue());
    }

    private static String formatMagnitudeWithScale(MagnitudeDto mag) {
        if (mag == null || mag.getValue() == null) {
            return "Raporlanmadı";
        }
        String value = String.format(Locale.ROOT, "%.1f", mag.getValue());
        if (mag.getType() != null && !mag.getType().isBlank()) {
            return value + " " + mag.getType().trim();
        }
        return value;
    }

    private static String formatDepth(Double depthKm) {
        if (depthKm == null) {
            return "Raporlanmadı";
        }
        return String.format(Locale.ROOT, "%.1f km", depthKm);
    }

    private static String formatSourceLabel(String source) {
        if ("KOERI".equalsIgnoreCase(source)) {
            return "Kandilli Rasathanesi";
        }
        if ("AFAD".equalsIgnoreCase(source)) {
            return "AFAD";
        }
        return source != null ? source : "Bilinmiyor";
    }

    private static String formatTsiWithUtc(Instant occurredAt) {
        if (occurredAt == null) {
            return "Bilinmiyor";
        }
        String tsi = TSI_FORMATTER.format(occurredAt.atZone(ISTANBUL_ZONE));
        String utc = UTC_FORMATTER.format(occurredAt.atZone(ZoneOffset.UTC));
        return tsi + " TSİ (" + utc + " UTC)";
    }

    static String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
