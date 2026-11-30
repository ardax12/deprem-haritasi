package com.ag.deprem.controller;

import com.ag.deprem.model.dto.FeltReportRequestDto;
import com.ag.deprem.model.dto.FeltReportSummaryDto;
import com.ag.deprem.service.FeltReportRateLimiter;
import com.ag.deprem.service.FeltReportService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Enumeration;

@RestController
@RequestMapping("/api/v1/earthquakes/{id}/felt-reports")
public class FeltReportController {

    private final FeltReportService feltReportService;
    private final FeltReportRateLimiter rateLimiter;
    private final boolean trustXRealIp;
    private final boolean trustCfConnectingIp;

    @Autowired
    public FeltReportController(FeltReportService feltReportService,
                                FeltReportRateLimiter rateLimiter,
                                @Value("${app.security.trust-x-real-ip:false}") boolean trustXRealIp,
                                @Value("${app.security.trust-cf-connecting-ip:false}") boolean trustCfConnectingIp) {
        this.feltReportService = feltReportService;
        this.rateLimiter = rateLimiter;
        this.trustXRealIp = trustXRealIp;
        this.trustCfConnectingIp = trustCfConnectingIp;
    }

    public FeltReportController(FeltReportService feltReportService, boolean trustXRealIp) {
        this(feltReportService, new FeltReportRateLimiter(10), trustXRealIp, false);
    }

    public FeltReportController(FeltReportService feltReportService,
                                boolean trustXRealIp,
                                boolean trustCfConnectingIp) {
        this(feltReportService, new FeltReportRateLimiter(10), trustXRealIp, trustCfConnectingIp);
    }

    @PostMapping
    public ResponseEntity<FeltReportSummaryDto> submitFeltReport(
            @PathVariable String id,
            @Valid @RequestBody FeltReportRequestDto request,
            HttpServletRequest servletRequest) {

        String clientIp = extractClientIp(servletRequest);
        if (!rateLimiter.tryAcquire(clientIp)) {
            throw new FeltReportRateLimiter.RateLimitExceededException(
                    "Çok fazla bildirim isteği gönderdiniz. Lütfen bir dakika sonra tekrar deneyin.",
                    60L
            );
        }

        FeltReportSummaryDto summary = feltReportService.submitReport(id, request, clientIp);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(summary);
    }

    @GetMapping("/summary")
    public ResponseEntity<FeltReportSummaryDto> getFeltSummary(
            @PathVariable String id,
            HttpServletRequest servletRequest) {

        String clientIp = extractClientIp(servletRequest);
        FeltReportSummaryDto summary = feltReportService.getSummary(id, clientIp);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(summary);
    }

    private String extractClientIp(HttpServletRequest request) {
        if (trustXRealIp) {
            // The Compose Nginx ingress overwrites X-Real-IP with its verified peer/Cloudflare address.
            String xRealIp = request.getHeader("X-Real-IP");
            if (xRealIp != null && !xRealIp.isBlank()) {
                return xRealIp.trim();
            }
        }

        if (trustCfConnectingIp) {
            // Only trust CF-Connecting-IP when origin accepts traffic exclusively via Cloudflare.
            String cfConnectingIp = request.getHeader("CF-Connecting-IP");
            if (cfConnectingIp != null && !cfConnectingIp.isBlank()) {
                return cfConnectingIp.trim();
            }
        }

        // The immediate ingress appends the rightmost hop. Read the last header
        // field as intermediaries can forward the same field on multiple lines.
        Enumeration<String> forwardedForHeaders = request.getHeaders("X-Forwarded-For");
        String forwardedFor = null;
        while (forwardedForHeaders.hasMoreElements()) {
            forwardedFor = forwardedForHeaders.nextElement();
        }
        if (forwardedFor != null) {
            String rightmostIp = forwardedFor.substring(forwardedFor.lastIndexOf(',') + 1).trim();
            if (!rightmostIp.isBlank()) {
                return rightmostIp;
            }
        }

        return request.getRemoteAddr();
    }
}
