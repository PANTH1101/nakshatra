package com.nakshatra.auth.controller;

import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.dto.LoginResponse;
import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.dto.RegisterResponse;
import com.nakshatra.auth.service.RefreshCookieService;
import com.nakshatra.auth.service.RefreshTokenService;
import com.nakshatra.auth.service.UserService;
import com.nakshatra.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for authentication endpoints.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final UserService userService;
    private final RefreshTokenService refreshTokenService;
    private final RefreshCookieService refreshCookieService;

    public AuthController(
            UserService userService,
            RefreshTokenService refreshTokenService,
            RefreshCookieService refreshCookieService) {
        this.userService = Objects.requireNonNull(userService, "userService must not be null");
        this.refreshTokenService = Objects.requireNonNull(
                refreshTokenService, "refreshTokenService must not be null");
        this.refreshCookieService = Objects.requireNonNull(
                refreshCookieService, "refreshCookieService must not be null");
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<RegisterResponse>> register(@Valid @RequestBody RegisterRequest request) {
        var response = userService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(
                        "Registration successful. Please check your email to verify your account.",
                        response));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@Valid @RequestBody LoginRequest request) {
        var result = userService.login(request);
        var cookie = refreshCookieService.createRefreshCookie(result.rawRefreshToken());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(ApiResponse.success("Login successful.", result.loginResponse()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<LoginResponse>> refresh(HttpServletRequest request) {
        var rawToken = refreshCookieService.extractRefreshToken(request).orElse(null);
        var result = refreshTokenService.rotate(rawToken);
        var cookie = refreshCookieService.createRefreshCookie(result.rawRefreshToken());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(ApiResponse.success("Token refreshed.", result.loginResponse()));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(HttpServletRequest request) {
        refreshCookieService.extractRefreshToken(request)
                .ifPresent(refreshTokenService::revokeOnLogout);
        var clearedCookie = refreshCookieService.clearRefreshCookie();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearedCookie.toString())
                .body(ApiResponse.success("Logged out successfully.", null));
    }
}
