package com.ag.deprem.service;

import com.ag.deprem.model.dto.AfadRawEventDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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

    private record FetchStepResult(byte[] body, URI redirectTarget) {
    }

    private static final Logger log = LoggerFactory.getLogger(AfadApiClient.class);
    private static final DateTimeFormatter AFAD_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final int MAX_RETRIES = 3;
    static final int MAX_REDIRECTS = 3;
    static final int DEFAULT_MAX_RESPONSE_BYTES = 10 * 1024 * 1024; // 10 MB
    static final String DEFAULT_AFAD_API_URL = "https://deprem.afad.gov.tr/apiv2/event/filter";
    static final Set<String> DEFAULT_ALLOWED_REDIRECT_DOMAINS = Set.of("afad.gov.tr");

    private final RestClient restClient;
    private final String afadApiUrl;
    private final ObjectMapper objectMapper;
    private final int maxResponseBytes;
    private final long retryBaseDelayMs;
    private final Set<String> allowedRedirectDomains;
    private final boolean requireHttpsRedirects;

    @Autowired
    public AfadApiClient(
            @Value("${afad.api.url:" + DEFAULT_AFAD_API_URL + "}") String afadApiUrl,
            @Value("${afad.api.allowed-redirect-domains:afad.gov.tr}") String allowedRedirectDomains,
            ObjectMapper objectMapper) {
        this(afadApiUrl, objectMapper, 10_000, 20_000, DEFAULT_MAX_RESPONSE_BYTES, 1_000L,
                parseAllowedDomains(allowedRedirectDomains), true);
    }

    AfadApiClient(String afadApiUrl,
                  ObjectMapper objectMapper,
                  int connectTimeoutMs,
                  int readTimeoutMs,
                  int maxResponseBytes,
                  long retryBaseDelayMs) {
        this(afadApiUrl, objectMapper, connectTimeoutMs, readTimeoutMs, maxResponseBytes, retryBaseDelayMs,
                DEFAULT_ALLOWED_REDIRECT_DOMAINS, true);
    }

    AfadApiClient(String afadApiUrl,
                  ObjectMapper objectMapper,
                  int connectTimeoutMs,
                  int readTimeoutMs,
                  int maxResponseBytes,
                  long retryBaseDelayMs,
                  Set<String> allowedRedirectDomains,
                  boolean requireHttpsRedirects) {
        this.afadApiUrl = afadApiUrl;
        this.objectMapper = objectMapper;
        this.maxResponseBytes = maxResponseBytes;
        this.retryBaseDelayMs = Math.max(0L, retryBaseDelayMs);
        this.allowedRedirectDomains = normalizeAllowedDomains(allowedRedirectDomains);
        this.requireHttpsRedirects = requireHttpsRedirects;

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.USER_AGENT, "DepremIzleme/2026 (+https://depremharitasi.net)")
                .defaultHeader(HttpHeaders.ACCEPT, "application/json")
                .build();
    }

    public List<AfadRawEventDto> fetchEvents(Instant start, Instant end) {
        String startStr = AFAD_DATE_FORMAT.format(start);
        String endStr = AFAD_DATE_FORMAT.format(end);
        URI initialUri = UriComponentsBuilder.fromUriString(afadApiUrl)
                .queryParam("start", startStr)
                .queryParam("end", endStr)
                .encode()
                .build()
                .toUri();

        log.info("Fetching AFAD events from '{}' to '{}'", startStr, endStr);

        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                byte[] bodyBytes = fetchBodyWithSafeRedirects(initialUri);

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

    private byte[] fetchBodyWithSafeRedirects(URI initialUri) {
        URI currentUri = initialUri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            final URI requestUri = currentUri;
            FetchStepResult step = restClient.get()
                    .uri(requestUri)
                    .exchange((req, res) -> {
                        HttpStatusCode status = res.getStatusCode();
                        if (status.is3xxRedirection()) {
                            String location = res.getHeaders().getFirst(HttpHeaders.LOCATION);
                            URI nextUri = resolveAllowedRedirect(requestUri, location);
                            return new FetchStepResult(null, nextUri);
                        }
                        if (status.is4xxClientError() && status.value() != 429) {
                            throw new NonRetryableAfadException("AFAD client error HTTP " + status.value());
                        }
                        if (!status.is2xxSuccessful()) {
                            throw new IllegalStateException("AFAD transient HTTP " + status.value());
                        }
                        long declaredLength = res.getHeaders().getContentLength();
                        byte[] body = BoundedHttpBodyReader.readBounded(res.getBody(), declaredLength, maxResponseBytes, "AFAD");
                        return new FetchStepResult(body, null);
                    });

            if (step == null || step.redirectTarget() == null) {
                return step != null ? step.body() : null;
            }
            if (hop == MAX_REDIRECTS) {
                throw new NonRetryableAfadException("AFAD exceeded maximum HTTP redirects (" + MAX_REDIRECTS + ")");
            }
            log.debug("Following allowlisted AFAD redirect ({}/{}) to host '{}'",
                    hop + 1, MAX_REDIRECTS, step.redirectTarget().getHost());
            currentUri = step.redirectTarget();
        }
        throw new NonRetryableAfadException("AFAD exceeded maximum HTTP redirects (" + MAX_REDIRECTS + ")");
    }

    URI resolveAllowedRedirect(URI currentUri, String locationHeader) {
        if (locationHeader == null || locationHeader.isBlank()) {
            throw new NonRetryableAfadException("AFAD HTTP redirect missing Location header");
        }
        URI candidate;
        try {
            candidate = currentUri.resolve(locationHeader.trim());
        } catch (IllegalArgumentException ex) {
            throw new NonRetryableAfadException("Invalid HTTP redirect Location from AFAD", ex);
        }

        String currentScheme = currentUri.getScheme() == null ? "" : currentUri.getScheme().toLowerCase(Locale.ROOT);
        String targetScheme = candidate.getScheme() == null ? "" : candidate.getScheme().toLowerCase(Locale.ROOT);
        boolean schemeAllowed = "https".equals(targetScheme)
                || (!requireHttpsRedirects && "http".equals(targetScheme) && !"https".equals(currentScheme));
        if (!schemeAllowed) {
            throw new NonRetryableAfadException("Unexpected HTTP redirect from AFAD with disallowed scheme (" + targetScheme + ")");
        }

        if (candidate.getRawUserInfo() != null) {
            throw new NonRetryableAfadException("Unexpected HTTP redirect from AFAD containing userInfo");
        }

        String targetHost = normalizeHost(candidate.getHost());
        if (targetHost == null || !isAllowedRedirectHost(targetHost)) {
            throw new NonRetryableAfadException("Unexpected HTTP redirect from AFAD to disallowed host (" + targetHost + ")");
        }
        return candidate;
    }

    private boolean isAllowedRedirectHost(String targetHost) {
        for (String domain : allowedRedirectDomains) {
            if (targetHost.equals(domain) || targetHost.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> parseAllowedDomains(String rawDomains) {
        if (rawDomains == null || rawDomains.isBlank()) {
            return DEFAULT_ALLOWED_REDIRECT_DOMAINS;
        }
        Set<String> parsed = new LinkedHashSet<>();
        for (String token : rawDomains.split(",")) {
            String normalized = normalizeHost(token);
            if (normalized != null) {
                parsed.add(normalized);
            }
        }
        return parsed.isEmpty() ? DEFAULT_ALLOWED_REDIRECT_DOMAINS : Collections.unmodifiableSet(parsed);
    }

    private static Set<String> normalizeAllowedDomains(Set<String> rawDomains) {
        if (rawDomains == null || rawDomains.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String domain : rawDomains) {
            String host = normalizeHost(domain);
            if (host != null) {
                normalized.add(host);
            }
        }
        return Collections.unmodifiableSet(normalized);
    }

    private static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        String trimmed = host.trim().toLowerCase(Locale.ROOT);
        while (trimmed.startsWith(".")) {
            trimmed = trimmed.substring(1);
        }
        while (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? null : trimmed;
    }
}
