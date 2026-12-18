package com.nakshatra.auth.controller;

import com.nakshatra.auth.dto.GoogleLinkCompleteRequest;
import com.nakshatra.auth.dto.GoogleLinkStartRequest;
import com.nakshatra.auth.dto.GoogleLinkStartResponse;
import com.nakshatra.auth.dto.OAuth2LoginResponse;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.service.GoogleOAuth2Service;
import com.nakshatra.auth.service.RefreshCookieService;
import com.nakshatra.common.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for Google OAuth2 Authorization Code + PKCE login and authenticated account linking.
 */
@RestController
@RequestMapping("/api/v1/auth/oauth2/google")
@Tag(name = "Google OAuth2", description = "Google OAuth2 PKCE authentication and explicit account linking")
public class GoogleOAuth2Controller {

    private static final String OAUTH_BINDING_COOKIE = "oauth_binding";
    private static final String OAUTH_BINDING_PATH = "/api/v1/auth/oauth2/google";

    private final GoogleOAuth2Service googleOAuth2Service;
    private final RefreshCookieService refreshCookieService;
    private final boolean cookieSecure;
    private final long transactionTtlSeconds;

    public GoogleOAuth2Controller(
            GoogleOAuth2Service googleOAuth2Service,
            RefreshCookieService refreshCookieService,
            @Value("${app.refresh-token.cookie-secure:true}") boolean cookieSecure,
            @Value("${app.oauth2.google.transaction-ttl-seconds:300}") long transactionTtlSeconds) {
        this.googleOAuth2Service = Objects.requireNonNull(
                googleOAuth2Service, "googleOAuth2Service must not be null");
        this.refreshCookieService = Objects.requireNonNull(
                refreshCookieService, "refreshCookieService must not be null");
        this.cookieSecure = cookieSecure;
        this.transactionTtlSeconds = transactionTtlSeconds;
    }

    @GetMapping
    @Operation(summary = "Start Google OAuth2 login", description = "Redirects to Google's authorization endpoint with PKCE S256 and state.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "302", description = "Redirect to Google OAuth2"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid role supplied")
    })
    public ResponseEntity<Void> startGoogleLogin(@RequestParam Role role) {
        var result = googleOAuth2Service.startLogin(role);
        ResponseCookie bindingCookie = buildBindingCookie(result.browserBindingToken(), transactionTtlSeconds);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(result.authorizationUrl()))
                .header(HttpHeaders.SET_COOKIE, bindingCookie.toString())
                .build();
    }

    @GetMapping("/callback")
    @Operation(summary = "Google OAuth2 callback", description = "Exchanges authorization code with PKCE, validates Google ID token, and issues Nakshatra JWT + refresh cookie.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Authenticated via Google"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Existing password account requires explicit linking"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Invalid state, PKCE/ID token failure, or suspended account")
    })
    public ResponseEntity<ApiResponse<OAuth2LoginResponse>> callback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            HttpServletRequest request) {
        String bindingToken = extractBindingCookie(request);
        var result = googleOAuth2Service.handleCallback(code, state, error, bindingToken);
        ResponseCookie clearedBinding = buildBindingCookie("", 0);
        ResponseCookie refreshCookie = refreshCookieService.createRefreshCookie(result.rawRefreshToken());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearedBinding.toString())
                .header(HttpHeaders.SET_COOKIE, refreshCookie.toString())
                .body(ApiResponse.success("Google login successful.", result.loginResponse()));
    }

    @PostMapping("/link/start")
    @Operation(summary = "Start explicit Google account linking", description = "Authenticated user confirms current password (if set) to obtain a Google OAuth2 linking URL.")
    public ResponseEntity<ApiResponse<GoogleLinkStartResponse>> startLinking(
            Authentication authentication,
            @RequestBody(required = false) GoogleLinkStartRequest request) {
        UUID userId = (UUID) authentication.getPrincipal();
        String currentPassword = request != null ? request.currentPassword() : null;
        var result = googleOAuth2Service.startLinking(userId, currentPassword);
        ResponseCookie bindingCookie = buildBindingCookie(result.browserBindingToken(), transactionTtlSeconds);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, bindingCookie.toString())
                .body(ApiResponse.success(
                        "Google linking initiated.",
                        new GoogleLinkStartResponse(result.authorizationUrl())));
    }

    @PostMapping("/link/complete")
    @Operation(summary = "Complete explicit Google account linking", description = "Verifies Google identity and links it to the authenticated Nakshatra user.")
    public ResponseEntity<ApiResponse<Void>> completeLinking(
            Authentication authentication,
            @Valid @RequestBody GoogleLinkCompleteRequest request,
            HttpServletRequest httpRequest) {
        UUID userId = (UUID) authentication.getPrincipal();
        String bindingToken = extractBindingCookie(httpRequest);
        googleOAuth2Service.completeLinking(userId, request.code(), request.state(), bindingToken);
        ResponseCookie clearedBinding = buildBindingCookie("", 0);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearedBinding.toString())
                .body(ApiResponse.success("Google account linked successfully.", null));
    }

    private ResponseCookie buildBindingCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(OAUTH_BINDING_COOKIE, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path(OAUTH_BINDING_PATH)
                .maxAge(maxAgeSeconds)
                .build();
    }

    private static String extractBindingCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (OAUTH_BINDING_COOKIE.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
