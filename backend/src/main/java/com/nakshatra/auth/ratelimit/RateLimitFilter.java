package com.nakshatra.auth.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.common.response.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces HTTP-layer Bucket4j rate limits on authentication endpoints.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Map<String, String> POST_ROUTE_KEYS = Map.of(
            "/api/v1/auth/register", "register",
            "/api/v1/auth/login", "login",
            "/api/v1/auth/resend-verification", "resend-verification",
            "/api/v1/auth/verify-email", "verify-email",
            "/api/v1/auth/forgot-password", "forgot-password",
            "/api/v1/auth/reset-password", "reset-password",
            "/api/v1/auth/oauth2/google/link/start", "oauth-link",
            "/api/v1/auth/oauth2/google/link/complete", "oauth-link");

    private static final Map<String, String> GET_ROUTE_KEYS = Map.of(
            "/api/v1/auth/oauth2/google", "oauth-start",
            "/api/v1/auth/oauth2/google/callback", "oauth-callback");

    private final RateLimitService rateLimitService;
    private final ClientIpResolver clientIpResolver;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(
            RateLimitService rateLimitService,
            ClientIpResolver clientIpResolver,
            ObjectMapper objectMapper) {
        this.rateLimitService = Objects.requireNonNull(rateLimitService, "rateLimitService must not be null");
        this.clientIpResolver = Objects.requireNonNull(clientIpResolver, "clientIpResolver must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (isRoleResource(request,"interviews") || isRoleResource(request,"offers")) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        }
        String routeKey = resolveRouteKey(request);
        if (routeKey == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientKey = resolveClientKey(request, routeKey);
        var decision = rateLimitService.tryConsume(routeKey, clientKey);
        if (!decision.allowed()) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(
                    response.getWriter(),
                    ApiResponse.failure("Too many requests. Please try again later.", List.of()));
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String resolveClientKey(HttpServletRequest request, String routeKey) {
        if ("oauth-link".equals(routeKey) || "interview-write".equals(routeKey) || "offer-write".equals(routeKey)) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getPrincipal() != null) {
                return "user:" + auth.getPrincipal();
            }
        }
        return "ip:" + clientIpResolver.resolve(request);
    }

    private static String resolveRouteKey(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if ("PATCH".equals(request.getMethod()) || "POST".equals(request.getMethod())) {
            if (isRoleResource(request,"interviews")) return "interview-write";
            if (isRoleResource(request,"offers")) return "offer-write";
        }
        if (HttpMethod.POST.matches(request.getMethod())) {
            return POST_ROUTE_KEYS.get(uri);
        }
        if (HttpMethod.GET.matches(request.getMethod())) {
            return GET_ROUTE_KEYS.get(uri);
        }
        return null;
    }

    private static boolean isRoleResource(HttpServletRequest request, String resource) {
        // Use the decoded path consumed by MVC, including encoded spellings of a route segment.
        String path = request.getServletPath();
        if (path.isEmpty()) path = org.springframework.web.util.UriUtils.decode(
                request.getRequestURI(), java.nio.charset.StandardCharsets.UTF_8);
        return (path.startsWith("/api/v1/applicant/") || path.startsWith("/api/v1/recruiter/"))
                && (path.contains("/" + resource + "/") || path.endsWith("/" + resource));
    }
}
