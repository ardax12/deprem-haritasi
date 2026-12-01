package com.ag.deprem.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.nio.charset.Charset;
import java.time.Duration;
import java.time.Instant;

@Service
public class KoeriApiClient {

    public static class KoeriApiException extends RuntimeException {
        public KoeriApiException(String message) {
            super(message);
        }
        public KoeriApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final class NonRetryableKoeriException extends RuntimeException {
        NonRetryableKoeriException(String message) {
            super(message);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(KoeriApiClient.class);
    private static final Charset WINDOWS_1254 = Charset.forName("windows-1254");
    private static final int MAX_RETRIES = 3;
    static final int DEFAULT_MAX_RESPONSE_BYTES = 5 * 1024 * 1024; // 5 MB

    private final RestClient restClient;
    private final String koeriPageUrl;
    private final SourceStatusTracker statusTracker;
    private final int maxResponseBytes;
    private final long retryBaseDelayMs;

    @Autowired
    public KoeriApiClient(@Value("${koeri.page.url:http://www.koeri.boun.edu.tr/scripts/lst0.asp}") String koeriPageUrl,
                          @Value("${koeri.http.connect-timeout-ms:10000}") int connectTimeoutMs,
                          @Value("${koeri.http.read-timeout-ms:20000}") int readTimeoutMs,
                          SourceStatusTracker statusTracker) {
        this(koeriPageUrl, connectTimeoutMs, readTimeoutMs, statusTracker, DEFAULT_MAX_RESPONSE_BYTES, 1_000L);
    }

    KoeriApiClient(String koeriPageUrl,
                   int connectTimeoutMs,
                   int readTimeoutMs,
                   SourceStatusTracker statusTracker,
                   int maxResponseBytes,
                   long retryBaseDelayMs) {
        this.koeriPageUrl = koeriPageUrl;
        this.statusTracker = statusTracker;
        this.maxResponseBytes = maxResponseBytes;
        this.retryBaseDelayMs = Math.max(0L, retryBaseDelayMs);

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.USER_AGENT, "Mozilla/5.0 (compatible; DepremIzleme/2026; +https://depremharitasi.net)")
                .defaultHeader(HttpHeaders.ACCEPT, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .defaultHeader(HttpHeaders.ACCEPT_LANGUAGE, "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
                .build();
    }

    public String fetchRawPage() {
        Instant now = Instant.now();
        statusTracker.recordAttempt("KOERI", now);

        log.info("Fetching KOERI recent earthquakes from '{}'", koeriPageUrl);

        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                byte[] responseBytes = restClient.get()
                        .uri(koeriPageUrl)
                        .exchange((req, res) -> {
                            HttpStatusCode status = res.getStatusCode();
                            if (status.is3xxRedirection()) {
                                throw new NonRetryableKoeriException("Unexpected HTTP redirect from KOERI (" + status.value() + ")");
                            }
                            if (status.is4xxClientError() && status.value() != 429) {
                                throw new NonRetryableKoeriException("KOERI client error HTTP " + status.value());
                            }
                            if (!status.is2xxSuccessful()) {
                                throw new IllegalStateException("KOERI transient HTTP " + status.value());
                            }
                            long declaredLength = res.getHeaders().getContentLength();
                            return BoundedHttpBodyReader.readBounded(res.getBody(), declaredLength, maxResponseBytes, "KOERI");
                        });

                if (responseBytes == null || responseBytes.length == 0) {
                    throw new IllegalStateException("Empty response body from KOERI");
                }

                String pageContent = new String(responseBytes, WINDOWS_1254);
                log.info("Successfully fetched KOERI page ({} bytes, attempt {})", responseBytes.length, attempt);
                return pageContent;
            } catch (NonRetryableKoeriException | BoundedHttpBodyReader.ResponseTooLargeException e) {
                statusTracker.recordFailure("KOERI", Instant.now(), e.getMessage());
                log.error("Non-retryable KOERI error: {}", e.getMessage());
                throw new KoeriApiException("KOERI veri alım hatası: " + e.getMessage(), e);
            } catch (Exception e) {
                lastException = e;
                log.warn("Attempt {}/{} failed to fetch from KOERI: {}", attempt, MAX_RETRIES, e.getMessage());
                if (attempt < MAX_RETRIES && retryBaseDelayMs > 0L) {
                    try {
                        Thread.sleep(attempt * retryBaseDelayMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        String errorMsg = lastException != null ? lastException.getMessage() : "Unknown KOERI error";
        statusTracker.recordFailure("KOERI", Instant.now(), errorMsg);
        log.error("All {} attempts to fetch from KOERI failed: {}", MAX_RETRIES, errorMsg);
        throw new KoeriApiException("KOERI veri alım hatası: " + errorMsg, lastException);
    }
}
