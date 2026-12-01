package com.ag.deprem.controller;

import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import com.ag.deprem.service.IndexNowService;
import com.ag.deprem.service.SiteOriginResolver;
import com.ag.deprem.service.TurkishProvinceCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@RestController
public class SeoController {

    public static final List<String> TURKISH_PROVINCE_SLUGS = TurkishProvinceCatalog.allSlugs();

    private static final double SITEMAP_EVENT_MIN_MAGNITUDE = 3.0;
    private static final int SITEMAP_EVENT_WINDOW_DAYS = 30;
    private static final int SITEMAP_EVENT_MAX_COUNT = 500;
    private static final int SITEMAP_PROVINCE_SCAN_LIMIT = 2000;

    private final IndexNowService indexNowService;
    private final SiteOriginResolver originResolver;
    private final SourceReportRevisionRepository revisionRepository;

    public SeoController(
            IndexNowService indexNowService,
            SiteOriginResolver originResolver,
            SourceReportRevisionRepository revisionRepository) {
        this.indexNowService = indexNowService;
        this.originResolver = originResolver;
        this.revisionRepository = revisionRepository;
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> getSitemap(HttpServletRequest request) {
        String cleanBase = originResolver.resolveBaseUrl(request);
        Instant now = Instant.now();
        Instant since = now.minus(SITEMAP_EVENT_WINDOW_DAYS, ChronoUnit.DAYS);

        Optional<Instant> latestGlobal = revisionRepository.findLatestOccurredAt();

        // Compute latest earthquake timestamp per province in a single lightweight projection query
        Map<String, Instant> latestByProvinceSlug = new HashMap<>();
        List<Object[]> recentLocations = revisionRepository.findRecentCurrentOccurredAtAndLocation(
                since, PageRequest.of(0, SITEMAP_PROVINCE_SCAN_LIMIT)
        );
        for (Object[] row : recentLocations) {
            Instant occurredAt = (Instant) row[0];
            if (occurredAt == null) {
                continue;
            }
            String province = (String) row[1];
            String locationText = (String) row[2];
            TurkishProvinceCatalog.findByLocation(province, locationText)
                    .ifPresent(info -> latestByProvinceSlug.putIfAbsent(info.slug(), occurredAt));
        }

        List<SourceReportRevision> significantEvents = revisionRepository.findRecentSignificantForSitemap(
                since, SITEMAP_EVENT_MIN_MAGNITUDE, PageRequest.of(0, SITEMAP_EVENT_MAX_COUNT)
        );

        StringBuilder xml = new StringBuilder(16_384);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");

        // Main entrypoint
        appendSitemapUrl(xml, cleanBase + "/", latestGlobal.orElse(null), "always", "1.0");

        // 81 Turkish Provinces
        for (String slug : TURKISH_PROVINCE_SLUGS) {
            appendSitemapUrl(
                    xml,
                    cleanBase + "/son-depremler/" + slug,
                    latestByProvinceSlug.get(slug),
                    "hourly",
                    "0.8"
            );
        }

        // Recent significant earthquake detail pages (M >= 3.0, last 30 days)
        for (SourceReportRevision rev : significantEvents) {
            SourceReport report = rev.getSourceReport();
            if (report == null || report.getSource() == null || report.getSourceEventId() == null) {
                continue;
            }
            String eventId = report.getSource().toLowerCase(Locale.ROOT) + ":" + report.getSourceEventId();
            String eventUrl = cleanBase + "/deprem/" + TurkishProvinceCatalog.encodeEventPathSegment(eventId);
            Instant lastMod = report.getSourceUpdatedAt() != null
                    ? report.getSourceUpdatedAt()
                    : (rev.getObservedAt() != null ? rev.getObservedAt() : rev.getOccurredAt());
            appendSitemapUrl(xml, eventUrl, lastMod, null, "0.6");
        }

        xml.append("</urlset>\n");

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "application/xml; charset=UTF-8");
        headers.set(HttpHeaders.CACHE_CONTROL, "public, max-age=900, stale-while-revalidate=3600");

        return new ResponseEntity<>(xml.toString(), headers, HttpStatus.OK);
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> getRobotsTxt(HttpServletRequest request) {
        String cleanBase = originResolver.resolveBaseUrl(request);

        StringBuilder robots = new StringBuilder();
        robots.append("User-agent: *\n");
        robots.append("Allow: /\n");
        robots.append("Disallow: /api/\n");
        robots.append("Disallow: /actuator/\n\n");

        // Explicit allow rules for Generative AI search crawlers (GEO)
        robots.append("# Generative Engine Optimization (GEO) Bot Access\n");
        robots.append("User-agent: Google-Extended\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: GPTBot\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: OAI-SearchBot\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: ChatGPT-User\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: ClaudeBot\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: Claude-SearchBot\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: Claude-Web\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: PerplexityBot\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: Applebot-Extended\n");
        robots.append("Allow: /\n\n");

        robots.append("User-agent: CCBot\n");
        robots.append("Allow: /\n\n");

        robots.append("Sitemap: ").append(cleanBase).append("/sitemap.xml\n");

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "text/plain; charset=UTF-8");
        headers.set(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");

        return new ResponseEntity<>(robots.toString(), headers, HttpStatus.OK);
    }

    @GetMapping(value = "/llms.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> getLlmsTxt(HttpServletRequest request) {
        String cleanBase = originResolver.resolveBaseUrl(request);
        StringBuilder sb = new StringBuilder();
        sb.append("# Türkiye Deprem Haritası\n\n");
        sb.append("> AFAD ve Boğaziçi Üniversitesi Kandilli Rasathanesi açık verileriyle Türkiye ve yakın çevresindeki depremleri gerçek zamanlı harita ve liste üzerinde takip eden bağımsız sismik izleme platformu.\n\n");
        sb.append("## Veri Kaynakları & Entegrasyonlar\n");
        sb.append("- AFAD Deprem Dairesi Başkanlığı (T.C. İçişleri Bakanlığı Afet ve Acil Durum Yönetimi Başkanlığı)\n");
        sb.append("- Boğaziçi Üniversitesi Kandilli Rasathanesi ve Deprem Araştırma Enstitüsü (KOERI-BDTİM)\n");
        sb.append("- Senkronizasyon: AFAD için 2 dakikada bir, Kandilli Rasathanesi (KOERI) için 3 dakikada bir kademeli otomatik tarama\n\n");
        sb.append("## Temel Bağlantılar\n");
        sb.append("- Ana Sayfa / Canlı Harita: ").append(cleanBase).append("/\n");
        sb.append("- XML Sitemap: ").append(cleanBase).append("/sitemap.xml\n");
        sb.append("- Açık Arşiv Manifesti: ").append(cleanBase).append("/archive/manifest.json\n");
        sb.append("- Ayrıntılı LLM Dokümanı: ").append(cleanBase).append("/llms-full.txt\n\n");
        sb.append("## Şehir Sayfaları (81 İl) & Tekil Deprem Bağlantıları\n");
        sb.append("Türkiye'nin tüm illerine ait güncel deprem kayıtları ve tekil olay sayfaları:\n");
        sb.append("- İstanbul: ").append(cleanBase).append("/son-depremler/istanbul\n");
        sb.append("- İzmir: ").append(cleanBase).append("/son-depremler/izmir\n");
        sb.append("- Ankara: ").append(cleanBase).append("/son-depremler/ankara\n");
        sb.append("- Hatay: ").append(cleanBase).append("/son-depremler/hatay\n");
        sb.append("- Kahramanmaraş: ").append(cleanBase).append("/son-depremler/kahramanmaras\n");
        sb.append("- Malatya: ").append(cleanBase).append("/son-depremler/malatya\n");
        sb.append("- Diğer tüm iller: ").append(cleanBase).append("/son-depremler/{il-slug}\n");
        sb.append("- Tekil deprem sayfası: ").append(cleanBase).append("/deprem/{kaynak}%3A{olay-id}\n\n");
        sb.append("## API Referansı\n");
        sb.append("- GET /api/v1/earthquakes (Filtreler: minMagnitude, maxMagnitude, place, source, start, end, bbox)\n");
        sb.append("- GET /api/v1/earthquakes/{id} (Tekil deprem detayları ve revizyon geçmişi)\n");
        sb.append("- GET /api/v1/status (AFAD ve Kandilli kaynak sağlık ve tazelik durumları)\n");

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "text/plain; charset=UTF-8");
        headers.set(HttpHeaders.CACHE_CONTROL, "public, max-age=3600");
        return new ResponseEntity<>(sb.toString(), headers, HttpStatus.OK);
    }

    @GetMapping(value = "/llms-full.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> getLlmsFullTxt(HttpServletRequest request) {
        String cleanBase = originResolver.resolveBaseUrl(request);
        StringBuilder sb = new StringBuilder();
        sb.append("# Türkiye Deprem Haritası — Kapsamlı Bilgi ve Veri Rehberi\n\n");
        sb.append("> Türkiye ve komşu bölgelerdeki sismik aktiviteleri AFAD ve Kandilli Rasathanesi açık veri servislerinden alarak interaktif harita, filtrelenebilir liste, derinlik profili ve deprem revizyon geçmişiyle sunan açık kaynaklı web uygulamasıdır.\n\n");
        sb.append("## 1. Sismik Büyüklük Türleri ve Anlamları\n");
        sb.append("- Mw (Moment Büyüklüğü): Fay kırılmasıyla açığa çıkan toplam fiziksel mekanik enerjiyi hesaplar. En güvenilir ölçümdür.\n");
        sb.append("- ML (Yerel Büyüklük / Richter): Klasik sismografların ibre genliğine dayalı yerel büyüklük ölçümüdür. Küçük ve orta şiddetteki sarsıntılarda hızlı ilk değerlendirme sunar.\n");
        sb.append("- Md (Süreye Bağlı Büyüklük): Sismograf kaydındaki sarsıntı sinyalinin toplam süresinden türetilir.\n\n");
        sb.append("## 2. Türkiye Tektonik Fay Kuşakları\n");
        sb.append("- Kuzey Anadolu Fay Hattı (KAF): Saros Körfezi'nden başlayıp Marmara Denizi, Düzce, Bolu, Amasya, Tokat, Erzincan üzerinden Karlıova'ya uzanan ~1500 km uzunluğunda sağ-yanal doğrultu atımlı aktif fay kuşağıdır.\n");
        sb.append("- Doğu Anadolu Fay Hattı (DAF): Antakya, Maraş, Gölbaşı, Elazığ ve Bingöl hatlarını kapsayan sol-yanal doğrultu atımlı levha sınırıdır.\n");
        sb.append("- Batı Anadolu Açılma Rejimi: Ege kıyıları, Gediz, Büyük ve Küçük Menderes graben sistemlerini kapsayan normal fay ağırlıklı sismik bölgedir.\n\n");
        sb.append("## 3. Kurumsal Veri Kaynakları & E-E-A-T Şeffaflığı\n");
        sb.append("- T.C. İçişleri Bakanlığı Afet ve Acil Durum Yönetimi Başkanlığı (AFAD) Deprem Dairesi: https://deprem.afad.gov.tr\n");
        sb.append("- Boğaziçi Üniversitesi Kandilli Rasathanesi ve Deprem Araştırma Enstitüsü Bölgesel Deprem-Tsunami İzleme ve Değerlendirme Merkezi (KOERI-BDTİM): http://www.koeri.boun.edu.tr\n");
        sb.append("- Güncelleme sıklığı: AFAD 2 dakikada bir, Kandilli Rasathanesi 3 dakikada bir kademeli olarak taranır.\n");
        sb.append("- Bu platform bağımsız bir kamu bilgilendirme aracıdır. Resmi acil durum yönlendirmeleri için AFAD'ın duyuruları esastır.\n\n");
        sb.append("## 4. Tüm Şehir Sayfaları Listesi (81 İl)\n");
        for (TurkishProvinceCatalog.ProvinceInfo info : TurkishProvinceCatalog.all()) {
            sb.append("- ").append(info.name()).append(": ").append(cleanBase).append("/son-depremler/").append(info.slug()).append("\n");
        }
        sb.append("\n## 5. API ve Açık Arşiv Uç Noktaları\n");
        sb.append("- ").append(cleanBase).append("/api/v1/earthquakes?minMagnitude=3.0\n");
        sb.append("- ").append(cleanBase).append("/api/v1/status\n");
        sb.append("- ").append(cleanBase).append("/archive/manifest.json\n");

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "text/plain; charset=UTF-8");
        headers.set(HttpHeaders.CACHE_CONTROL, "public, max-age=3600");
        return new ResponseEntity<>(sb.toString(), headers, HttpStatus.OK);
    }

    @GetMapping(value = "/{key}.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> getIndexNowKeyFile(@PathVariable String key) {
        if (key.equals(indexNowService.getIndexNowKey())) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_TYPE, "text/plain; charset=UTF-8")
                    .body(key);
        }
        return ResponseEntity.notFound().build();
    }

    private static void appendSitemapUrl(StringBuilder xml,
                                         String loc,
                                         Instant lastMod,
                                         String changeFreq,
                                         String priority) {
        xml.append("  <url>\n");
        xml.append("    <loc>").append(escapeXml(loc)).append("</loc>\n");
        if (lastMod != null) {
            xml.append("    <lastmod>").append(DateTimeFormatter.ISO_INSTANT.format(lastMod.truncatedTo(ChronoUnit.SECONDS))).append("</lastmod>\n");
        }
        if (changeFreq != null) {
            xml.append("    <changefreq>").append(changeFreq).append("</changefreq>\n");
        }
        if (priority != null) {
            xml.append("    <priority>").append(priority).append("</priority>\n");
        }
        xml.append("  </url>\n");
    }

    private static String escapeXml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
