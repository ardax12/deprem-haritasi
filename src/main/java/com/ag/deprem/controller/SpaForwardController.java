package com.ag.deprem.controller;

import com.ag.deprem.model.dto.EarthquakeDetailDto;
import com.ag.deprem.model.dto.EarthquakeItemDto;
import com.ag.deprem.service.EarthquakeQueryService;
import com.ag.deprem.service.SeoHtmlRenderer;
import com.ag.deprem.service.SiteOriginResolver;
import com.ag.deprem.service.TurkishProvinceCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.net.URI;
import java.util.List;
import java.util.NoSuchElementException;

@Controller
public class SpaForwardController {

    private static final String HTML_UTF8 = "text/html; charset=UTF-8";
    private static final String CACHE_CONTROL_DYNAMIC_PAGE = "public, max-age=60, stale-while-revalidate=300";
    private static final String CACHE_CONTROL_EVENT_PAGE = "public, max-age=300, stale-while-revalidate=600";

    private final EarthquakeQueryService queryService;
    private final SeoHtmlRenderer seoHtmlRenderer;
    private final SiteOriginResolver originResolver;

    public SpaForwardController(EarthquakeQueryService queryService,
                                SeoHtmlRenderer seoHtmlRenderer,
                                SiteOriginResolver originResolver) {
        this.queryService = queryService;
        this.seoHtmlRenderer = seoHtmlRenderer;
        this.originResolver = originResolver;
    }

    @GetMapping(value = "/")
    public ResponseEntity<String> renderHomePage(HttpServletRequest request) {
        String baseUrl = originResolver.resolveBaseUrl(request);
        List<EarthquakeItemDto> recentEvents = queryService.queryEarthquakes(
                null, null, "7d", null, null, null, null, null, null, null, null, 0, 20, "time:desc"
        ).getItems();
        String html = seoHtmlRenderer.renderHomePage(baseUrl, recentEvents);
        return htmlResponse(html, CACHE_CONTROL_DYNAMIC_PAGE);
    }

    @GetMapping(value = {"/son-depremler", "/son-depremler/"})
    public ResponseEntity<Void> redirectSonDepremlerRoot() {
        return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
                .location(URI.create("/"))
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                .build();
    }

    @GetMapping(value = {"/son-depremler/{slug}", "/son-depremler/{slug}/"})
    public ResponseEntity<?> renderProvinceRoute(@PathVariable String slug, HttpServletRequest request) {
        TurkishProvinceCatalog.ProvinceInfo province = TurkishProvinceCatalog.findBySlug(slug)
                .orElseThrow(() -> new NoSuchElementException("İl bulunamadı: " + slug));

        String canonicalPath = "/son-depremler/" + province.slug();
        String requestUri = request != null ? request.getRequestURI() : canonicalPath;
        if (!canonicalPath.equals(requestUri)) {
            return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
                    .location(URI.create(canonicalPath))
                    .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                    .build();
        }

        String baseUrl = originResolver.resolveBaseUrl(request);
        List<EarthquakeItemDto> provinceEvents = queryService.queryEarthquakes(
                null, null, "30d", null, null, null, null, null, null, province.name(), null, 0, 20, "time:desc"
        ).getItems();
        String html = seoHtmlRenderer.renderProvincePage(baseUrl, province, provinceEvents);
        return htmlResponse(html, CACHE_CONTROL_DYNAMIC_PAGE);
    }

    @GetMapping(value = {"/deprem/{id}", "/deprem/{id}/"})
    public ResponseEntity<?> renderEventRoute(@PathVariable String id, HttpServletRequest request) {
        String normalizedId = normalizeEventId(id);
        EarthquakeDetailDto detail = queryService.getEarthquakeDetail(normalizedId)
                .orElseThrow(() -> new NoSuchElementException("Deprem kaydı bulunamadı: " + normalizedId));

        String requestUri = request != null ? request.getRequestURI() : "";
        if (requestUri.endsWith("/")) {
            String canonicalPath = "/deprem/" + TurkishProvinceCatalog.encodeEventPathSegment(detail.getCurrent().getId());
            return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
                    .location(URI.create(canonicalPath))
                    .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                    .build();
        }

        String baseUrl = originResolver.resolveBaseUrl(request);
        String html = seoHtmlRenderer.renderEventPage(baseUrl, detail);
        return htmlResponse(html, CACHE_CONTROL_EVENT_PAGE);
    }

    private static String normalizeEventId(String rawId) {
        if (rawId == null) {
            return "";
        }
        String trimmed = rawId.trim();
        if (trimmed.contains("%3A") || trimmed.contains("%3a")) {
            return trimmed.replace("%3A", ":").replace("%3a", ":");
        }
        return trimmed;
    }

    private ResponseEntity<String> htmlResponse(String html, String cacheControl) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, HTML_UTF8);
        headers.set(HttpHeaders.CACHE_CONTROL, cacheControl);
        return new ResponseEntity<>(html, headers, HttpStatus.OK);
    }
}
