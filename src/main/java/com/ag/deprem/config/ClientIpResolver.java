package com.ag.deprem.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Enumeration;
import java.util.regex.Pattern;

/**
 * Resolves the effective client IP address from servlet requests while strictly
 * gating proxy headers behind explicit deployment trust flags and validating
 * IPv4/IPv6 literal syntax.
 */
@Component
public class ClientIpResolver {

    private static final int MAX_IP_LITERAL_LENGTH = 45;
    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
    );
    private static final Pattern IPV6_HEX_GROUP = Pattern.compile("^[0-9a-fA-F]{1,4}$");

    private final boolean trustXRealIp;
    private final boolean trustCfConnectingIp;
    private final boolean trustXForwardedFor;

    @Autowired
    public ClientIpResolver(
            @Value("${app.security.trust-x-real-ip:false}") boolean trustXRealIp,
            @Value("${app.security.trust-cf-connecting-ip:false}") boolean trustCfConnectingIp,
            @Value("${app.security.trust-x-forwarded-for:false}") boolean trustXForwardedFor) {
        this.trustXRealIp = trustXRealIp;
        this.trustCfConnectingIp = trustCfConnectingIp;
        this.trustXForwardedFor = trustXForwardedFor;
    }

    public String extractClientIp(HttpServletRequest request) {
        if (trustXRealIp) {
            // The Compose Nginx ingress overwrites X-Real-IP with its verified peer/Cloudflare address.
            String validXRealIp = parseValidIpLiteral(request.getHeader("X-Real-IP"));
            if (validXRealIp != null) {
                return validXRealIp;
            }
        }

        if (trustCfConnectingIp) {
            // Only trust CF-Connecting-IP when origin accepts traffic exclusively via Cloudflare.
            String validCfIp = parseValidIpLiteral(request.getHeader("CF-Connecting-IP"));
            if (validCfIp != null) {
                return validCfIp;
            }
        }

        if (trustXForwardedFor) {
            // Only trust X-Forwarded-For behind a proxy (e.g. Render edge) that strictly appends the peer IP.
            Enumeration<String> forwardedForHeaders = request.getHeaders("X-Forwarded-For");
            String forwardedFor = null;
            while (forwardedForHeaders != null && forwardedForHeaders.hasMoreElements()) {
                forwardedFor = forwardedForHeaders.nextElement();
            }
            if (forwardedFor != null) {
                String rightmostIp = forwardedFor.substring(forwardedFor.lastIndexOf(',') + 1);
                String validForwardedIp = parseValidIpLiteral(rightmostIp);
                if (validForwardedIp != null) {
                    return validForwardedIp;
                }
            }
        }

        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr != null && !remoteAddr.isBlank()) ? remoteAddr.trim() : "unknown";
    }

    public static String parseValidIpLiteral(String raw) {
        if (raw == null) {
            return null;
        }
        String candidate = raw.trim();
        if (candidate.isEmpty() || candidate.length() > MAX_IP_LITERAL_LENGTH) {
            return null;
        }
        if (IPV4_PATTERN.matcher(candidate).matches()) {
            return candidate;
        }
        if (isValidIpv6Literal(candidate)) {
            return candidate;
        }
        return null;
    }

    private static boolean isValidIpv6Literal(String candidate) {
        if (candidate.indexOf(':') < 0) {
            return false;
        }
        int doubleColonIdx = candidate.indexOf("::");
        boolean hasCompression = doubleColonIdx >= 0;
        if (hasCompression && candidate.indexOf("::", doubleColonIdx + 2) >= 0) {
            return false;
        }
        if (candidate.startsWith(":") && !candidate.startsWith("::")) {
            return false;
        }
        if (candidate.endsWith(":") && !candidate.endsWith("::")) {
            return false;
        }

        String[] halves = hasCompression
                ? new String[]{candidate.substring(0, doubleColonIdx), candidate.substring(doubleColonIdx + 2)}
                : new String[]{candidate};

        int totalGroups = 0;
        for (int halfIdx = 0; halfIdx < halves.length; halfIdx++) {
            String half = halves[halfIdx];
            if (half.isEmpty()) {
                continue;
            }
            String[] tokens = half.split(":", -1);
            boolean isLastHalf = (halfIdx == halves.length - 1);
            for (int i = 0; i < tokens.length; i++) {
                String token = tokens[i];
                boolean isLastToken = isLastHalf && (i == tokens.length - 1);
                if (isLastToken && token.indexOf('.') >= 0) {
                    if (!IPV4_PATTERN.matcher(token).matches()) {
                        return false;
                    }
                    totalGroups += 2;
                } else {
                    if (!IPV6_HEX_GROUP.matcher(token).matches()) {
                        return false;
                    }
                    totalGroups++;
                }
            }
        }

        return hasCompression ? totalGroups < 8 : totalGroups == 8;
    }
}
