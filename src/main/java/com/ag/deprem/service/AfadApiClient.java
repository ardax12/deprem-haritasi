package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;

@Service
public class AfadApiClient {

    public static class AfadApiException extends RuntimeException {
        public AfadApiException(String message) {
            super(message);
        }
        public AfadApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final class NonRetryableAfadException extends RuntimeException {
        NonRetryableAfadException(String message) {
            super(message);
        }
        NonRetryableAfadException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(AfadApiClient.class);
    private static final DateTimeFormatter AFAD_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final int MAX_RETRIES = 3;
    static final int DEFAULT_MAX_RESPONSE_BYTES = 10 * 1024 * 1024; // 10 MB

    private final RestClient restClient;
    private final String afadApiUrl;
    private final ObjectMapper objectMapper;
    private final int maxResponseBytes;
    private final long retryBaseDelayMs;

    @Autowired
    public AfadApiClient(
            @Value("${afad.api.url:https://deprem.afad.gov.tr/apiv2/event/filter}") String afadApiUrl,
            ObjectMapper objectMapper) {
        this(afadApiUrl, objectMapper, 10_000, 20_000, DEFAULT_MAX_RESPONSE_BYTES, 1_000L);
    }

    AfadApiClient(String afadApiUrl,
                  ObjectMapper objectMapper,
                  int connectTimeoutMs,
                  int readTimeoutMs,
                  int maxResponseBytes,
                  long retryBaseDelayMs) {
        this.afadApiUrl = afadApiUrl;
        this.objectMapper = objectMapper;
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
                .build();
    }

    public List<AfadRawEventDto> fetchEvents(Instant start, Instant end) {
        String startStr = AFAD_DATE_FORMAT.format(start);
        String endStr = AFAD_DATE_FORMAT.format(end);

        log.info("Fetching AFAD events from '{}' to '{}'", startStr, endStr);

        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                byte[] bodyBytes = restClient.get()
                        .uri(afadApiUrl + "?start={start}&end={end}", startStr, endStr)
                        .exchange((req, res) -> {
                            HttpStatusCode status = res.getStatusCode();
                            if (status.is3xxRedirection()) {
                                throw new NonRetryableAfadException("Unexpected HTTP redirect from AFAD (" + status.value() + ")");
                            }
                            if (status.is4xxClientError() && status.value() != 429) {
                                throw new NonRetryableAfadException("AFAD client error HTTP " + status.value());
                            }
                            if (!status.is2xxSuccessful()) {
                                throw new IllegalStateException("AFAD transient HTTP " + status.value());
                            }
                            long declaredLength = res.getHeaders().getContentLength();
                            return BoundedHttpBodyReader.readBounded(res.getBody(), declaredLength, maxResponseBytes, "AFAD");
                        });

                List<AfadRawEventDto> events;
                if (bodyBytes == null || bodyBytes.length == 0) {
                    events = Collections.emptyList();
                } else {
                    try {
                        events = objectMapper.readValue(bodyBytes, new TypeReference<List<AfadRawEventDto>>() {});
                    } catch (Exception parseEx) {
                        throw new NonRetryableAfadException("AFAD JSON parse error: " + parseEx.getMessage(), parseEx);
                    }
                    if (events == null) {
                        events = Collections.emptyList();
                    }
                }

                log.info("Successfully fetched {} events from AFAD (attempt {})", events.size(), attempt);
                return events;
            } catch (NonRetryableAfadException | BoundedHttpBodyReader.ResponseTooLargeException e) {
                log.error("Non-retryable AFAD error for interval [{} to {}]: {}", startStr, endStr, e.getMessage());
                throw new AfadApiException("AFAD API bağlantı hatası: " + e.getMessage(), e);
            } catch (Exception e) {
                lastException = e;
                log.warn("Attempt {}/{} failed to fetch from AFAD [{} to {}]: {}",
                        attempt, MAX_RETRIES, startStr, endStr, e.getMessage());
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

        String errorMsg = lastException != null ? lastException.getMessage() : "Unknown AFAD error";
        log.error("All {} attempts to fetch from AFAD failed for interval [{} to {}]: {}",
                MAX_RETRIES, startStr, endStr, errorMsg);
        throw new AfadApiException("AFAD API bağlantı hatası: " + errorMsg, lastException);
    }
}
