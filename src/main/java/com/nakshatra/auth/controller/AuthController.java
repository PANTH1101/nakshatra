package com.nakshatra.auth.controller;

import com.nakshatra.auth.dto.ForgotPasswordRequest;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.dto.LoginResponse;
import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.dto.RegisterResponse;
import com.nakshatra.auth.dto.ResendVerificationRequest;
import com.nakshatra.auth.dto.ResetPasswordRequest;
import com.nakshatra.auth.dto.VerifyEmailRequest;
import com.nakshatra.auth.service.EmailVerificationService;
import com.nakshatra.auth.service.PasswordResetService;
import com.nakshatra.auth.service.RefreshCookieService;
import com.nakshatra.auth.service.RefreshTokenService;
import com.nakshatra.auth.service.UserService;
import com.nakshatra.common.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "Authentication", description = "User registration, email verification, login, token refresh, and logout")
public class AuthController {

    private final UserService userService;
    private final EmailVerificationService emailVerificationService;
    private final PasswordResetService passwordResetService;
    private final RefreshTokenService refreshTokenService;
    private final RefreshCookieService refreshCookieService;

    public AuthController(
            UserService userService,
            EmailVerificationService emailVerificationService,
            PasswordResetService passwordResetService,
            RefreshTokenService refreshTokenService,
            RefreshCookieService refreshCookieService) {
        this.userService = Objects.requireNonNull(userService, "userService must not be null");
        this.emailVerificationService = Objects.requireNonNull(
                emailVerificationService, "emailVerificationService must not be null");
        this.passwordResetService = Objects.requireNonNull(
                passwordResetService, "passwordResetService must not be null");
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

    @PostMapping("/verify-email")
    @Operation(summary = "Verify user email", description = "Validates the one-time verification token and activates the user account.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Email verified successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid, used, or expired verification token")
    })
    public ResponseEntity<ApiResponse<Void>> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        emailVerificationService.verifyEmail(request.token());
        return ResponseEntity.ok(
                ApiResponse.success("Email verified successfully. You can now log in.", null));
    }

    @PostMapping("/resend-verification")
    @Operation(summary = "Resend verification email", description = "Invalidates any active verification token for the pending account and sends a new 24-hour token.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Generic confirmation returned regardless of email registration or verification state"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Missing or invalid email format")
    })
    public ResponseEntity<ApiResponse<Void>> resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        emailVerificationService.resendVerification(request.email());
        return ResponseEntity.ok(ApiResponse.success(
                "If this email is registered and not yet verified, a new verification email has been sent.",
                null));
    }

    @PostMapping("/forgot-password")
    @Operation(summary = "Request password reset", description = "Sends a 30-minute password-reset link if the email belongs to an active, verified account.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Generic confirmation returned regardless of account existence or status"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Missing or invalid email format")
    })
    public ResponseEntity<ApiResponse<Void>> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordResetService.requestPasswordReset(request.email());
        return ResponseEntity.ok(ApiResponse.success(
                "If this email is registered, a password-reset link has been sent.",
                null));
    }

    @PostMapping("/reset-password")
    @Operation(summary = "Reset password", description = "Validates the one-time reset token, updates the password, invalidates active reset tokens, and revokes all active refresh tokens.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Password reset successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid/expired reset token or invalid new password")
    })
    public ResponseEntity<ApiResponse<Void>> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordResetService.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.ok(ApiResponse.success(
                "Password reset successfully. Please log in with your new password.",
                null));
    }
}
