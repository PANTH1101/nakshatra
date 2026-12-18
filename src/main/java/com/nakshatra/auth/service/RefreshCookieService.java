package com.nakshatra.auth.service;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

/**
 * Builds and extracts {@code HttpOnly} refresh-token cookies with consistent security attributes.
 */
@Service
public class RefreshCookieService {

    private final String cookieName;
    private final String cookiePath;
    private final boolean cookieSecure;
    private final String sameSite;
    private final Duration maxAge;

    public RefreshCookieService(
            @Value("${app.refresh-token.cookie-name:refresh_token}") String cookieName,
            @Value("${app.refresh-token.cookie-path:/api/v1/auth}") String cookiePath,
            @Value("${app.refresh-token.cookie-secure:true}") boolean cookieSecure,
            @Value("${app.refresh-token.cookie-same-site:Lax}") String sameSite,
            @Value("${app.refresh-token.expiration-days:7}") long expirationDays) {
        this.cookieName = Objects.requireNonNull(cookieName, "cookieName must not be null");
        this.cookiePath = Objects.requireNonNull(cookiePath, "cookiePath must not be null");
        this.cookieSecure = cookieSecure;
        this.sameSite = Objects.requireNonNull(sameSite, "sameSite must not be null");
        this.maxAge = Duration.ofDays(expirationDays);
    }

    public ResponseCookie createRefreshCookie(String rawToken) {
        return ResponseCookie.from(cookieName, rawToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(sameSite)
                .path(cookiePath)
                .maxAge(maxAge)
                .build();
    }

    public ResponseCookie clearRefreshCookie() {
        return ResponseCookie.from(cookieName, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(sameSite)
                .path(cookiePath)
                .maxAge(0)
                .build();
    }

    public Optional<String> extractRefreshToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName())) {
                String value = cookie.getValue();
                return (value == null || value.isBlank()) ? Optional.empty() : Optional.of(value);
            }
        }
        return Optional.empty();
    }
}
