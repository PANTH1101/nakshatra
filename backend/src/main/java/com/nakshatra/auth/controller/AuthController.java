package com.nakshatra.auth.controller;

import com.nakshatra.auth.config.SessionAuthenticationFilter;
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
import com.nakshatra.auth.service.UserService;
import com.nakshatra.common.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for authentication endpoints.
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "User registration, email verification, login, session restoration, and logout")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private final ThreadPoolExecutor verificationResends;
    private final UserService userService;
    private final EmailVerificationService emailVerificationService;
    private final PasswordResetService passwordResetService;

    public AuthController(
            ThreadPoolExecutor verificationResends,
            UserService userService,
            EmailVerificationService emailVerificationService,
            PasswordResetService passwordResetService) {
        this.verificationResends = verificationResends;
        this.userService = Objects.requireNonNull(userService, "userService must not be null");
        this.emailVerificationService = Objects.requireNonNull(
                emailVerificationService, "emailVerificationService must not be null");
        this.passwordResetService = Objects.requireNonNull(
                passwordResetService, "passwordResetService must not be null");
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
    public ResponseEntity<ApiResponse<LoginResponse>> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        var login = userService.login(request);
        SessionAuthenticationFilter.start(httpRequest, login);
        return ResponseEntity.ok(ApiResponse.success("Login successful.", login));
    }

    @GetMapping("/me")
    public ApiResponse<LoginResponse> me(HttpServletRequest request) {
        var login = (LoginResponse) request.getAttribute(LoginResponse.class.getName());
        return ApiResponse.success("Session active.", login);
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        return ApiResponse.success("Logged out successfully.", null);
    }

    @PostMapping("/verify-email")
    @Operation(summary = "Verify user email", description = "Validates an emailed verification code or an existing link token and activates the account.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Email verified successfully"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid, used, or expired verification code or token")
    })
    public ResponseEntity<ApiResponse<Void>> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        if (request.token() != null) {
            emailVerificationService.verifyEmail(request.token());
        } else {
            emailVerificationService.verifyCode(request.email(), request.code());
        }
        return ResponseEntity.ok(
                ApiResponse.success("Email verified successfully. You can now log in.", null));
    }

    @PostMapping("/resend-verification")
    @Operation(summary = "Resend verification email", description = "Issues a new verification code for an eligible pending account.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Generic confirmation returned regardless of email registration or verification state"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Missing or invalid email format")
    })
    public ResponseEntity<ApiResponse<Void>> resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        try {
            verificationResends.execute(() -> {
                try {
                    emailVerificationService.resendVerification(request.email());
                } catch (RuntimeException failure) {
                    // The service transaction rolls back. Never include the email or code in logs.
                    log.warn("Verification resend failed ({})", failure.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException busy) {
            log.warn("Verification resend queue is full or shutting down");
        }
        return ResponseEntity.ok(ApiResponse.success(
                "If this email is registered and not yet verified, a new verification code will be sent when eligible.",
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
    @Operation(summary = "Reset password", description = "Validates the one-time reset token, updates the password, invalidates active reset tokens, and invalidates all sessions.")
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
