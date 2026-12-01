package com.ag.deprem.controller;

import com.ag.deprem.config.ClientIpResolver;
import com.ag.deprem.model.dto.FeltReportRequestDto;
import com.ag.deprem.model.dto.FeltReportSummaryDto;
import com.ag.deprem.service.FeltReportRateLimiter;
import com.ag.deprem.service.FeltReportService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/earthquakes/{id}/felt-reports")
public class FeltReportController {

    private final FeltReportService feltReportService;
    private final FeltReportRateLimiter rateLimiter;
    private final ClientIpResolver clientIpResolver;

    @Autowired
    public FeltReportController(FeltReportService feltReportService,
                                FeltReportRateLimiter rateLimiter,
                                ClientIpResolver clientIpResolver) {
        this.feltReportService = feltReportService;
        this.rateLimiter = rateLimiter;
        this.clientIpResolver = clientIpResolver;
    }

    public FeltReportController(FeltReportService feltReportService, boolean trustXRealIp) {
        this(feltReportService, new FeltReportRateLimiter(10), new ClientIpResolver(trustXRealIp, false, false));
    }

    public FeltReportController(FeltReportService feltReportService,
                                boolean trustXRealIp,
                                boolean trustCfConnectingIp) {
        this(feltReportService, new FeltReportRateLimiter(10), new ClientIpResolver(trustXRealIp, trustCfConnectingIp, false));
    }

    public FeltReportController(FeltReportService feltReportService,
                                boolean trustXRealIp,
                                boolean trustCfConnectingIp,
                                boolean trustXForwardedFor) {
        this(feltReportService, new FeltReportRateLimiter(10), new ClientIpResolver(trustXRealIp, trustCfConnectingIp, trustXForwardedFor));
    }

    @PostMapping
    public ResponseEntity<FeltReportSummaryDto> submitFeltReport(
            @PathVariable String id,
            @Valid @RequestBody FeltReportRequestDto request,
            HttpServletRequest servletRequest) {

        String clientIp = clientIpResolver.extractClientIp(servletRequest);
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

        String clientIp = clientIpResolver.extractClientIp(servletRequest);
        FeltReportSummaryDto summary = feltReportService.getSummary(id, clientIp);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(summary);
    }

    static String parseValidIpLiteral(String raw) {
        return ClientIpResolver.parseValidIpLiteral(raw);
    }
}
