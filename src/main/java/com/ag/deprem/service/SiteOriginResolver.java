package com.ag.deprem.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Resolves the canonical public site origin safely without trusting spoofable
 * proxy headers or unallowlisted Host values.
 */
@Component
public class SiteOriginResolver {

    private final String configuredBaseUrl;
    private final Set<String> allowedHosts;
    private final String fallbackOrigin;

    public SiteOriginResolver(
            @Value("${app.site.base-url:}") String baseUrl,
            @Value("${app.site.allowed-hosts:depremharitasi.net,www.depremharitasi.net,localhost,127.0.0.1}") List<String> allowedHosts) {
        this.configuredBaseUrl = baseUrl != null ? baseUrl.trim().replaceAll("/+$", "") : "";
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        if (allowedHosts != null) {
            for (String host : allowedHosts) {
                if (host != null && !host.isBlank()) {
                    String candidate = host.trim().toLowerCase(Locale.ROOT);
                    if (candidate.matches("^[a-z0-9.-]+$")) {
                        normalized.add(candidate);
                    }
                }
            }
        }
        this.allowedHosts = Collections.unmodifiableSet(normalized);
        this.fallbackOrigin = normalized.stream()
                .filter(h -> !"localhost".equals(h) && !"127.0.0.1".equals(h))
                .findFirst()
                .map(h -> "https://" + h)
                .orElse("https://depremharitasi.net");
    }

    public String resolveBaseUrl(HttpServletRequest request) {
        if (!configuredBaseUrl.isEmpty()) {
            return configuredBaseUrl;
        }
        if (request == null) {
            return fallbackOrigin;
        }

        String host = request.getServerName();
        String normalizedHost = host != null ? host.trim().toLowerCase(Locale.ROOT) : "";
        if (normalizedHost.isEmpty()
                || !normalizedHost.matches("^[a-z0-9.-]+$")
                || !allowedHosts.contains(normalizedHost)) {
            return fallbackOrigin;
        }

        String proto = request.getScheme();
        if (proto == null || (!"http".equalsIgnoreCase(proto) && !"https".equalsIgnoreCase(proto))) {
            proto = "https";
        }
        proto = proto.toLowerCase(Locale.ROOT);

        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(proto) && port == 80)
                || ("https".equals(proto) && port == 443)
                || port <= 0;
        return defaultPort
                ? (proto + "://" + normalizedHost)
                : (proto + "://" + normalizedHost + ":" + port);
    }
}
