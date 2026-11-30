package com.ag.deprem.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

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
        String key = (clientKey == null || clientKey.isBlank()) ? "unknown" : clientKey.trim();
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

    public void reset() {
        requestWindows.invalidateAll();
    }
}
