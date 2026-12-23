package com.nakshatra.auth.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.common.response.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces Fetch-Metadata and {@code Origin} CSRF protection on cookie-bearing refresh and logout endpoints.
 * Rejects {@code cross-site} requests, untrusted {@code same-site} sibling subdomains, and mismatched {@code Origin} headers.
 */
@Component
public class RefreshCsrfFilter extends OncePerRequestFilter {

    private static final String SEC_FETCH_SITE = "Sec-Fetch-Site";
    private static final String CROSS_SITE = "cross-site";
    private static final String SAME_SITE = "same-site";

    private final ObjectMapper objectMapper;
    private final Set<String> allowedOrigins;

    public RefreshCsrfFilter(
            ObjectMapper objectMapper,
            @Value("${app.auth.csrf-allowed-origins:}") List<String> allowedOrigins) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.allowedOrigins = allowedOrigins == null
                ? Set.of()
                : allowedOrigins.stream()
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        return !"/api/v1/auth/refresh".equals(uri) && !"/api/v1/auth/logout".equals(uri);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String fetchSite = request.getHeader(SEC_FETCH_SITE);
        String origin = request.getHeader(HttpHeaders.ORIGIN);

        if (fetchSite != null && CROSS_SITE.equalsIgnoreCase(fetchSite.trim())) {
            reject(response);
            return;
        }

        if (fetchSite != null && SAME_SITE.equalsIgnoreCase(fetchSite.trim())) {
            if (origin == null || !isAllowedOrigin(request, origin)) {
                reject(response);
                return;
            }
        } else if (origin != null && !isAllowedOrigin(request, origin)) {
            reject(response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean isAllowedOrigin(HttpServletRequest request, String originHeader) {
        String normalizedOrigin = originHeader.trim();
        if (allowedOrigins.contains(normalizedOrigin)) {
            return true;
        }
        try {
            URI originUri = URI.create(normalizedOrigin);
            if (originUri.getScheme() == null || originUri.getHost() == null) {
                return false;
            }
            int originPort = effectivePort(originUri.getScheme(), originUri.getPort());
            int requestPort = effectivePort(request.getScheme(), request.getServerPort());
            return originUri.getScheme().equalsIgnoreCase(request.getScheme())
                    && originUri.getHost().equalsIgnoreCase(request.getServerName())
                    && originPort == requestPort;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static int effectivePort(String scheme, int port) {
        if (port > 0) {
            return port;
        }
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(
                response.getWriter(),
                ApiResponse.failure("Cross-site request blocked", List.of()));
    }
}
