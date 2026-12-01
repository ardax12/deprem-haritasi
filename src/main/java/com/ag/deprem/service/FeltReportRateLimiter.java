package com.ag.deprem.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;

/**
 * Lightweight bounded in-memory sliding-window rate limiter per client IP
 * protecting POST /felt-reports even when deployed without an Nginx edge proxy.
 */
@Service
public class FeltReportRateLimiter {

    public static class RateLimitExceededException extends RuntimeException {
        private final long retryAfterSeconds;

        public RateLimitExceededException(String message, long retryAfterSeconds) {
            super(message);
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long getRetryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    private static final long WINDOW_MILLIS = 60_000L;
    static final int MAX_KEY_LENGTH = 64;
    private final int maxRequestsPerMinute;
    private final Cache<String, Deque<Long>> requestWindows;

    public FeltReportRateLimiter(
            @Value("${app.security.felt-rate-limit-per-minute:10}") int maxRequestsPerMinute) {
        this.maxRequestsPerMinute = Math.max(1, maxRequestsPerMinute);
        this.requestWindows = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterAccess(Duration.ofMinutes(2))
                .build();
    }

    public boolean tryAcquire(String clientKey) {
        String key = normalizeKey(clientKey);
        long now = System.currentTimeMillis();
        Deque<Long> timestamps = requestWindows.get(key, ignored -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= WINDOW_MILLIS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerMinute) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    static String normalizeKey(String clientKey) {
        if (clientKey == null || clientKey.isBlank()) {
            return "unknown";
        }
        String trimmed = clientKey.trim();
        if (trimmed.length() <= MAX_KEY_LENGTH) {
            return trimmed;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(trimmed.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            return trimmed.substring(0, MAX_KEY_LENGTH);
        }
    }

    public void reset() {
        requestWindows.invalidateAll();
    }
}
