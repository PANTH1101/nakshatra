package com.nakshatra.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.nakshatra.auth.dto.ForgotPasswordRequest;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.dto.ResetPasswordRequest;
import com.nakshatra.auth.entity.PasswordResetToken;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.PasswordResetTokenRepository;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.auth.service.EmailService;
import com.nakshatra.auth.service.PasswordResetService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthPasswordResetIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("nakshatra_test")
            .withUsername("nakshatra")
            .withPassword("test-password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @org.junit.jupiter.api.BeforeEach
    void configureBrowserHeaders() {
        com.nakshatra.auth.SessionTestClient.configure(restTemplate);
    }

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserVerificationTokenRepository verificationTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PasswordResetService passwordResetService;

    @MockitoBean
    private EmailService emailService;

    @LocalServerPort
    private int port;

    private AtomicReference<String> capturedRawResetToken;

    @BeforeEach
    void setUp() {
        capturedRawResetToken = new AtomicReference<>();
        doAnswer(invocation -> {
            capturedRawResetToken.set(invocation.getArgument(1));
            return null;
        }).when(emailService).sendPasswordResetEmail(anyString(), anyString());

        passwordResetTokenRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        verificationTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void fullResetFlowUpdatesPasswordRevokesRefreshTokensAndRejectsOldPassword() {
        User user = createUser("reset-flow@example.com", "OldP@ssw0rd1!", UserStatus.ACTIVE, Instant.now());

        // Login first to obtain an active session
        ResponseEntity<String> loginResponse = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("reset-flow@example.com", "OldP@ssw0rd1!"),
                String.class);
        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        String oldSessionCookie = com.nakshatra.auth.SessionTestClient.cookie(loginResponse);

        // Forgot password creates 30-minute hashed token and dispatches email
        Instant before = Instant.now();
        ResponseEntity<String> forgotResponse = restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("RESET-FLOW@Example.COM"),
                String.class);
        assertThat(forgotResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(forgotResponse.getBody()).contains("If this email is registered, a password-reset link has been sent.");

        String rawResetToken = capturedRawResetToken.get();
        assertThat(rawResetToken).isNotBlank();
        List<PasswordResetToken> storedTokens = passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId());
        assertThat(storedTokens).hasSize(1);
        assertThat(storedTokens.getFirst().getTokenHash()).isEqualTo(sha256Hex(rawResetToken));
        assertThat(storedTokens.getFirst().getExpiresAt())
                .isAfter(before.plus(Duration.ofMinutes(29)))
                .isBeforeOrEqualTo(Instant.now().plus(Duration.ofMinutes(30)).plusSeconds(10));

        // Reset password succeeds, does not issue tokens, and revokes active refresh sessions
        ResponseEntity<String> resetResponse = restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest(rawResetToken, "N3wP@ssw0rd2!"),
                String.class);
        assertThat(resetResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resetResponse.getBody()).doesNotContain("accessToken");
        assertThat(resetResponse.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();

        assertThat(passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId())).isEmpty();
        assertThat(refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(user.getId())).isEmpty();

        // Old session is now rejected
        var sessionHeaders = new HttpHeaders();
        sessionHeaders.add(HttpHeaders.COOKIE, oldSessionCookie);
        ResponseEntity<String> sessionAfterReset = restTemplate.exchange(
                url("/api/v1/auth/me"), org.springframework.http.HttpMethod.GET, new HttpEntity<>(sessionHeaders), String.class);
        assertThat(sessionAfterReset.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Old password fails; new password succeeds
        ResponseEntity<String> oldPwLogin = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("reset-flow@example.com", "OldP@ssw0rd1!"),
                String.class);
        assertThat(oldPwLogin.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<String> newPwLogin = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("reset-flow@example.com", "N3wP@ssw0rd2!"),
                String.class);
        assertThat(newPwLogin.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Reusing already-used reset token fails
        ResponseEntity<String> reuseResponse = restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest(rawResetToken, "An0th3rP@ss3!"),
                String.class);
        assertThat(reuseResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void forgotPasswordReturnsGenericResponseAndNoOpsForUnknownUnverifiedAndSuspendedAccounts() {
        createUser("pending-reset@example.com", "OldP@ssw0rd1!", UserStatus.PENDING_VERIFICATION, null);
        createUser("suspended-reset@example.com", "OldP@ssw0rd1!", UserStatus.SUSPENDED, Instant.now());

        ResponseEntity<String> unknown = restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("unknown@example.com"),
                String.class);
        ResponseEntity<String> pending = restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("pending-reset@example.com"),
                String.class);
        ResponseEntity<String> suspended = restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("suspended-reset@example.com"),
                String.class);

        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pending.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(suspended.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unknown.getBody()).contains("If this email is registered, a password-reset link has been sent.");
        assertThat(pending.getBody()).contains("If this email is registered, a password-reset link has been sent.");
        assertThat(suspended.getBody()).contains("If this email is registered, a password-reset link has been sent.");

        verify(emailService, never()).sendPasswordResetEmail(anyString(), anyString());
    }

    @Test
    void rejectsInvalidExpiredSupersededWeakPasswordAndIneligibleAccountResets() {
        User active = createUser("invalid-reset@example.com", "OldP@ssw0rd1!", UserStatus.ACTIVE, Instant.now());
        User pending = createUser("still-pending@example.com", "OldP@ssw0rd1!", UserStatus.PENDING_VERIFICATION, null);
        User suspended = createUser("still-suspended@example.com", "OldP@ssw0rd1!", UserStatus.SUSPENDED, Instant.now());

        // Unknown token
        assertThat(restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest("non-existent-token", "N3wP@ssw0rd2!"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Weak password
        assertThat(restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest("some-token", "weak"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Expired token
        String rawExpired = "raw-expired-reset-token";
        passwordResetTokenRepository.saveAndFlush(new PasswordResetToken(
                active, sha256Hex(rawExpired), Instant.now().minusSeconds(60)));
        assertThat(restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest(rawExpired, "N3wP@ssw0rd2!"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Superseded token
        restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("invalid-reset@example.com"),
                String.class);
        String firstToken = capturedRawResetToken.get();
        restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("invalid-reset@example.com"),
                String.class);
        assertThat(restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest(firstToken, "N3wP@ssw0rd2!"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Unverified / suspended users cannot reset or become active
        String rawPendingToken = "raw-pending-reset";
        passwordResetTokenRepository.saveAndFlush(new PasswordResetToken(
                pending, sha256Hex(rawPendingToken), Instant.now().plus(Duration.ofMinutes(30))));
        assertThat(restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest(rawPendingToken, "N3wP@ssw0rd2!"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(userRepository.findById(pending.getId()).orElseThrow().getStatus())
                .isEqualTo(UserStatus.PENDING_VERIFICATION);

        String rawSuspendedToken = "raw-suspended-reset";
        passwordResetTokenRepository.saveAndFlush(new PasswordResetToken(
                suspended, sha256Hex(rawSuspendedToken), Instant.now().plus(Duration.ofMinutes(30))));
        assertThat(restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest(rawSuspendedToken, "N3wP@ssw0rd2!"),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void concurrentResetAllowsOnlyOneSuccess() throws Exception {
        createUser("concurrent-reset@example.com", "OldP@ssw0rd1!", UserStatus.ACTIVE, Instant.now());
        restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("concurrent-reset@example.com"),
                String.class);
        String rawToken = capturedRawResetToken.get();

        var latch = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> f1 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/reset-password"),
                        new ResetPasswordRequest(rawToken, "N3wP@ssw0rd2!"),
                        String.class);
            });
            Future<ResponseEntity<String>> f2 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/reset-password"),
                        new ResetPasswordRequest(rawToken, "N3wP@ssw0rd3!"),
                        String.class);
            });
            latch.countDown();

            List<HttpStatus> statuses = List.of(
                    HttpStatus.valueOf(f1.get().getStatusCode().value()),
                    HttpStatus.valueOf(f2.get().getStatusCode().value()));
            assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void concurrentForgotPasswordLeavesOnlyOneActiveToken() throws Exception {
        User user = createUser("concurrent-forgot@example.com", "OldP@ssw0rd1!", UserStatus.ACTIVE, Instant.now());

        var latch = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> f1 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/forgot-password"),
                        new ForgotPasswordRequest("concurrent-forgot@example.com"),
                        String.class);
            });
            Future<ResponseEntity<String>> f2 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/forgot-password"),
                        new ForgotPasswordRequest("concurrent-forgot@example.com"),
                        String.class);
            });
            latch.countDown();

            assertThat(f1.get().getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(f2.get().getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        assertThat(passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId())).hasSize(1);
    }

    @Test
    void forgotPasswordRollsBackWhenEmailDispatchFails() {
        User user = createUser("email-fail-reset@example.com", "OldP@ssw0rd1!", UserStatus.ACTIVE, Instant.now());
        restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("email-fail-reset@example.com"),
                String.class);
        String originalToken = capturedRawResetToken.get();

        doThrow(new IllegalStateException("SMTP down"))
                .when(emailService).sendPasswordResetEmail(eq("email-fail-reset@example.com"), anyString());

        assertThatThrownBy(() -> passwordResetService.requestPasswordReset("email-fail-reset@example.com"))
                .isInstanceOf(IllegalStateException.class);

        List<PasswordResetToken> active = passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId());
        assertThat(active).hasSize(1);
        assertThat(active.getFirst().getTokenHash()).isEqualTo(sha256Hex(originalToken));
    }

    @Test
    void passwordResetInvalidatesSessionDespiteConcurrentRead() throws Exception {
        User user = createUser("race-reset-refresh@example.com", "OldP@ssw0rd1!", UserStatus.ACTIVE, Instant.now());

        ResponseEntity<String> loginResponse = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("race-reset-refresh@example.com", "OldP@ssw0rd1!"),
                String.class);
        String oldSessionCookie = com.nakshatra.auth.SessionTestClient.cookie(loginResponse);

        restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("race-reset-refresh@example.com"),
                String.class);
        String rawResetToken = capturedRawResetToken.get();

        var latch = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> resetFuture = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/reset-password"),
                        new ResetPasswordRequest(rawResetToken, "N3wP@ssw0rd2!"),
                        String.class);
            });
            Future<ResponseEntity<String>> sessionFuture = executor.submit(() -> {
                latch.await();
                var headers = new HttpHeaders();
                headers.add(HttpHeaders.COOKIE, oldSessionCookie);
                return restTemplate.exchange(
                url("/api/v1/auth/me"), org.springframework.http.HttpMethod.GET, new HttpEntity<>(headers), String.class);
            });
            latch.countDown();

            assertThat(resetFuture.get().getStatusCode()).isEqualTo(HttpStatus.OK);
            HttpStatus sessionStatus = HttpStatus.valueOf(sessionFuture.get().getStatusCode().value());
            assertThat(sessionStatus).isIn(HttpStatus.OK, HttpStatus.UNAUTHORIZED);
        }

        var check = new HttpHeaders();
        check.set(HttpHeaders.COOKIE, oldSessionCookie);
        assertThat(restTemplate.exchange(url("/api/v1/auth/me"), org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(check), String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // Regardless of which thread acquired the user row lock first, zero active refresh tokens remain.
        assertThat(refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(user.getId())).isEmpty();
    }

    @Test
    void rejectsMultibyteUtf8PasswordExceeding72BytesOnReset() {
        createUser("utf8-reset@example.com", "OldP@ssw0rd1!", UserStatus.ACTIVE, Instant.now());
        restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new ForgotPasswordRequest("utf8-reset@example.com"),
                String.class);
        String rawResetToken = capturedRawResetToken.get();

        String over72Utf8Bytes = "Aa1!" + "\uD83D\uDE00".repeat(20);
        ResponseEntity<String> response = restTemplate.postForEntity(
                url("/api/v1/auth/reset-password"),
                new ResetPasswordRequest(rawResetToken, over72Utf8Bytes),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("Validation failed", "newPassword");
    }

    private User createUser(String email, String rawPassword, UserStatus status, Instant emailVerifiedAt) {
        var user = new User(email, passwordEncoder.encode(rawPassword), status);
        user.setEmailVerifiedAt(emailVerifiedAt);
        user.addRole(Role.APPLICANT);
        return userRepository.saveAndFlush(user);
    }


    private static String sha256Hex(String rawToken) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
