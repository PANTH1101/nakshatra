package com.nakshatra.auth.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

/**
 * Resolves the client IP address for rate limiting.
 * Ignores {@code X-Forwarded-For} unless {@code app.rate-limit.trust-forward-headers=true}
 * AND {@code request.getRemoteAddr()} matches a configured {@code app.rate-limit.trusted-proxies} IP/CIDR.
 */
@Component
public class ClientIpResolver {

    private static final String X_FORWARDED_FOR = "X-Forwarded-For";
    private static final Pattern IP_LITERAL_CHARS = Pattern.compile("^[0-9a-fA-F.:]+$");

    private final RateLimitProperties properties;

    public ClientIpResolver(RateLimitProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddr = normalizeIp(request.getRemoteAddr());
        if (remoteAddr == null) {
            return "unknown";
        }

        if (properties.isTrustForwardHeaders() && isTrustedProxy(remoteAddr)) {
            String forwarded = request.getHeader(X_FORWARDED_FOR);
            if (forwarded != null && !forwarded.isBlank()) {
                String candidate = forwarded.split(",")[0].trim();
                String validForwarded = normalizeIp(candidate);
                if (validForwarded != null) {
                    return validForwarded;
                }
            }
        }
        return remoteAddr;
    }

    private boolean isTrustedProxy(String remoteAddr) {
        List<String> trustedProxies = properties.getTrustedProxies();
        if (trustedProxies == null || trustedProxies.isEmpty()) {
            return false;
        }
        for (String cidrOrIp : trustedProxies) {
            if (cidrOrIp != null && !cidrOrIp.isBlank()) {
                try {
                    if (new IpAddressMatcher(cidrOrIp.trim()).matches(remoteAddr)) {
                        return true;
                    }
                } catch (IllegalArgumentException ignored) {
                    // Ignore malformed CIDR entry rather than failing open
                }
            }
        }
        return false;
    }

    private static String normalizeIp(String candidate) {
        if (candidate == null || candidate.isBlank() || candidate.length() > 45) {
            return null;
        }
        String trimmed = candidate.trim();
        if (!IP_LITERAL_CHARS.matcher(trimmed).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(trimmed).getHostAddress();
        } catch (UnknownHostException ex) {
            return null;
        }
    }
}
