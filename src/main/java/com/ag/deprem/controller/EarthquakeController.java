package com.ag.deprem.controller;

import com.ag.deprem.model.dto.EarthquakeDetailDto;
import com.ag.deprem.model.dto.EarthquakesListResponseDto;
import com.ag.deprem.service.EarthquakeQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1/earthquakes")
public class EarthquakeController {

    private final EarthquakeQueryService queryService;

    public EarthquakeController(EarthquakeQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping
    public ResponseEntity<EarthquakesListResponseDto> listEarthquakes(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant end,
            @RequestParam(required = false) String window,
            @RequestParam(required = false) Double minMagnitude,
            @RequestParam(required = false) Double maxMagnitude,
            @RequestParam(required = false) String magnitudeType,
            @RequestParam(required = false) Double minDepthKm,
            @RequestParam(required = false) Double maxDepthKm,
            @RequestParam(required = false) String bbox,
            @RequestParam(required = false) String place,
            @RequestParam(required = false) String source,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "200") int pageSize,
            @RequestParam(required = false) String sort) {

        if (place != null && place.trim().length() > 100) {
            throw new IllegalArgumentException("Parametre 'place' en fazla 100 karakter olabilir");
        }
        if (page < 0) {
            throw new IllegalArgumentException("Parametre 'page' negatif olamaz");
        }
        int boundedPageSize = Math.min(Math.max(pageSize, 1), 500);
        String normalizedSource = EarthquakeQueryService.normalizeAndValidateSource(source);
        String normalizedWindow = EarthquakeQueryService.normalizeAndValidateWindow(window);
        String normalizedPlace = (place != null && !place.isBlank()) ? place.trim() : null;
        String normalizedMagnitudeType = (magnitudeType != null && !magnitudeType.isBlank()) ? magnitudeType.trim() : null;
        String normalizedBbox = (bbox != null && !bbox.isBlank()) ? bbox.trim() : null;
        String normalizedSort = (sort != null && !sort.isBlank()) ? sort.trim() : null;

        EarthquakesListResponseDto response = queryService.queryEarthquakes(
                start, end, normalizedWindow, minMagnitude, maxMagnitude, normalizedMagnitudeType,
                minDepthKm, maxDepthKm, normalizedBbox, normalizedPlace, normalizedSource,
                page, boundedPageSize, normalizedSort
        );

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(60, TimeUnit.SECONDS)
                        .sMaxAge(30, TimeUnit.SECONDS)
                        .cachePublic()
                        .staleWhileRevalidate(180, TimeUnit.SECONDS))
                .body(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<EarthquakeDetailDto> getEarthquakeDetail(@PathVariable String id) {
        EarthquakeDetailDto detail = queryService.getEarthquakeDetail(id)
                .orElseThrow(() -> new NoSuchElementException("Earthquake not found with ID: " + id));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(60, TimeUnit.SECONDS)
                        .sMaxAge(30, TimeUnit.SECONDS)
                        .cachePublic()
                        .staleWhileRevalidate(180, TimeUnit.SECONDS))
                .body(detail);
    }
}
