package com.ag.deprem.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

@Component
public class AdminApiKeyInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AdminApiKeyInterceptor.class);
    public static final String ADMIN_KEY_HEADER = "X-Admin-Key";
    public static final int MIN_ADMIN_KEY_LENGTH = 32;
    private static final long RATE_LIMIT_WINDOW_MILLIS = 60_000L;

    private final String configuredAdminKey;
    private final ClientIpResolver clientIpResolver;
    private final int maxRequestsPerMinute;
    private final Cache<String, Deque<Long>> requestWindows;

    @Autowired
    public AdminApiKeyInterceptor(
            @Value("${app.admin.api-key:}") String configuredAdminKey,
            ClientIpResolver clientIpResolver,
            @Value("${app.security.admin-rate-limit-per-minute:10}") int maxRequestsPerMinute) {
        this.configuredAdminKey = configuredAdminKey != null ? configuredAdminKey.trim() : "";
        this.clientIpResolver = clientIpResolver;
        this.maxRequestsPerMinute = Math.max(1, maxRequestsPerMinute);
        this.requestWindows = Caffeine.newBuilder()
                .maximumSize(5_000)
                .expireAfterAccess(Duration.ofMinutes(2))
                .build();

        if (!this.configuredAdminKey.isEmpty() && this.configuredAdminKey.length() < MIN_ADMIN_KEY_LENGTH) {
            log.error("SECURITY ERROR: APP_ADMIN_API_KEY is shorter than {} characters. Administrative endpoints will remain locked until a strong key is configured.",
                    MIN_ADMIN_KEY_LENGTH);
        }
    }

    public AdminApiKeyInterceptor(String configuredAdminKey) {
        this(configuredAdminKey, new ClientIpResolver(false, false, false), 10);
    }

    AdminApiKeyInterceptor(String configuredAdminKey, int maxRequestsPerMinute) {
        this(configuredAdminKey, new ClientIpResolver(false, false, false), maxRequestsPerMinute);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // Skip pre-flight CORS requests
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        if (configuredAdminKey.isEmpty()) {
            log.warn("Blocked administrative request to '{}': APP_ADMIN_API_KEY is not configured", request.getRequestURI());
            sendErrorResponse(response, HttpStatus.SERVICE_UNAVAILABLE, "urn:deprem:auth-error", "Yetkilendirme Hatası",
                    "Yönetici API anahtarı sistemde yapılandırılmamış. İşlem reddedildi.");
            return false;
        }

        if (configuredAdminKey.length() < MIN_ADMIN_KEY_LENGTH) {
            log.warn("Blocked administrative request to '{}': APP_ADMIN_API_KEY does not meet minimum length ({})",
                    request.getRequestURI(), MIN_ADMIN_KEY_LENGTH);
            sendErrorResponse(response, HttpStatus.SERVICE_UNAVAILABLE, "urn:deprem:auth-error", "Yetkilendirme Hatası",
                    "Yönetici API anahtarı güvenlik gereksinimini (en az " + MIN_ADMIN_KEY_LENGTH + " karakter) karşılamıyor. İşlem reddedildi.");
            return false;
        }

        String clientIp = clientIpResolver.extractClientIp(request);
        if (!tryAcquireRateLimit(clientIp)) {
            log.warn("Rate-limited administrative request to '{}' from client IP '{}'", request.getRequestURI(), clientIp);
            response.setHeader("Retry-After", "60");
            sendErrorResponse(response, HttpStatus.TOO_MANY_REQUESTS, "urn:deprem:rate-limit-exceeded", "İstek Limiti Aşıldı",
                    "Çok fazla yönetici isteği gönderildi. Lütfen bir dakika sonra tekrar deneyin.");
            return false;
        }

        String providedKey = request.getHeader(ADMIN_KEY_HEADER);
        if (providedKey == null || providedKey.isBlank()) {
            log.warn("Unauthorized administrative request to '{}': missing X-Admin-Key header", request.getRequestURI());
            sendErrorResponse(response, HttpStatus.UNAUTHORIZED, "urn:deprem:auth-error", "Yetkilendirme Hatası",
                    "X-Admin-Key başlığı eksik.");
            return false;
        }

        byte[] expectedBytes = configuredAdminKey.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = providedKey.trim().getBytes(StandardCharsets.UTF_8);

        if (!MessageDigest.isEqual(expectedBytes, providedBytes)) {
            log.warn("Forbidden administrative request to '{}': invalid X-Admin-Key", request.getRequestURI());
            sendErrorResponse(response, HttpStatus.UNAUTHORIZED, "urn:deprem:auth-error", "Yetkilendirme Hatası",
                    "Geçersiz X-Admin-Key anahtarı.");
            return false;
        }

        return true;
    }

    private boolean tryAcquireRateLimit(String clientIp) {
        String key = (clientIp != null && !clientIp.isBlank()) ? clientIp.trim() : "unknown";
        long now = System.currentTimeMillis();
        Deque<Long> timestamps = requestWindows.get(key, ignored -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= RATE_LIMIT_WINDOW_MILLIS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerMinute) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    public void resetRateLimiter() {
        requestWindows.invalidateAll();
    }

    private void sendErrorResponse(HttpServletResponse response, HttpStatus status, String type, String title, String message) throws Exception {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        String json = String.format("{\"type\":\"%s\",\"title\":\"%s\",\"status\":%d,\"detail\":\"%s\"}",
                type, title, status.value(), message);
        response.getWriter().write(json);
    }
}
