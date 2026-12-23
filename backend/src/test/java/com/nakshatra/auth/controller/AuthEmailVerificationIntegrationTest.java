package com.nakshatra.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.dto.ResendVerificationRequest;
import com.nakshatra.auth.dto.VerifyEmailRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.entity.UserVerificationToken;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.auth.service.EmailService;
import com.nakshatra.auth.service.EmailVerificationService;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
class AuthEmailVerificationIntegrationTest {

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
    private UserVerificationTokenRepository verificationTokenRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private EmailVerificationService emailVerificationService;

    @MockitoBean
    private EmailService emailService;

    @LocalServerPort
    private int port;

    private AtomicReference<String> capturedRawToken;

    @BeforeEach
    void setUp() {
        capturedRawToken = new AtomicReference<>();
        doAnswer(invocation -> {
            capturedRawToken.set(invocation.getArgument(1));
            return null;
        }).when(emailService).sendVerificationEmail(anyString(), anyString());

        refreshTokenRepository.deleteAll();
        verificationTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void unverifiedUserCannotLogInUntilEmailIsVerifiedThenLogsInSuccessfully() {
        registerUser("verify-flow@example.com");
        String rawToken = capturedRawToken.get();

        // Unverified user cannot log in
        ResponseEntity<String> unverifiedLogin = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("verify-flow@example.com", "S3cur3P@ss!"),
                String.class);
        assertThat(unverifiedLogin.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Verify email activates account and marks token used
        ResponseEntity<String> verifyResponse = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest(rawToken),
                String.class);
        assertThat(verifyResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verifyResponse.getBody()).contains("\"success\":true");

        User verifiedUser = userRepository.findByEmailIgnoreCase("verify-flow@example.com").orElseThrow();
        assertThat(verifiedUser.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(verifiedUser.getEmailVerifiedAt()).isNotNull();
        assertThat(verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(verifiedUser.getId())).isEmpty();

        // Already-used token cannot be reused
        ResponseEntity<String> reuseResponse = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest(rawToken),
                String.class);
        assertThat(reuseResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Verified user can now log in
        ResponseEntity<String> verifiedLogin = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("verify-flow@example.com", "S3cur3P@ss!"),
                String.class);
        assertThat(verifiedLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verifiedLogin.getBody()).contains("userId").doesNotContain("accessToken");
    }

    @Test
    void rejectsInvalidAndExpiredTokens() {
        registerUser("expired-verify@example.com");
        User user = userRepository.findByEmailIgnoreCase("expired-verify@example.com").orElseThrow();

        ResponseEntity<String> invalid = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest("non-existent-token"),
                String.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        String rawExpired = "raw-expired-verification-token";
        verificationTokenRepository.saveAndFlush(new UserVerificationToken(
                user, sha256Hex(rawExpired), Instant.now().minusSeconds(60)));
        ResponseEntity<String> expired = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest(rawExpired),
                String.class);
        assertThat(expired.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void resendInvalidatesPreviousTokenAndReturnsGenericResponseForAllEmails() {
        registerUser("resend@example.com");
        String firstToken = capturedRawToken.get();

        ResponseEntity<String> resend = restTemplate.postForEntity(
                url("/api/v1/auth/resend-verification"),
                new ResendVerificationRequest("RESEND@Example.COM"),
                String.class);
        assertThat(resend.getStatusCode()).isEqualTo(HttpStatus.OK);
        String secondToken = capturedRawToken.get();
        assertThat(secondToken).isNotBlank().isNotEqualTo(firstToken);

        // First token is superseded and rejected
        ResponseEntity<String> supersededVerify = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest(firstToken),
                String.class);
        assertThat(supersededVerify.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Second token succeeds
        ResponseEntity<String> secondVerify = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest(secondToken),
                String.class);
        assertThat(secondVerify.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Generic 200 OK for already-verified and unknown emails
        ResponseEntity<String> alreadyVerified = restTemplate.postForEntity(
                url("/api/v1/auth/resend-verification"),
                new ResendVerificationRequest("resend@example.com"),
                String.class);
        ResponseEntity<String> unknownEmail = restTemplate.postForEntity(
                url("/api/v1/auth/resend-verification"),
                new ResendVerificationRequest("unknown@example.com"),
                String.class);
        assertThat(alreadyVerified.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unknownEmail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(alreadyVerified.getBody()).contains("If this email is registered and not yet verified");
        assertThat(unknownEmail.getBody()).contains("If this email is registered and not yet verified");
    }

    @Test
    void concurrentVerificationAllowsOnlyOneSuccess() throws Exception {
        registerUser("concurrent-verify@example.com");
        String rawToken = capturedRawToken.get();

        var latch = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> f1 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/verify-email"), new VerifyEmailRequest(rawToken), String.class);
            });
            Future<ResponseEntity<String>> f2 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/verify-email"), new VerifyEmailRequest(rawToken), String.class);
            });
            latch.countDown();

            List<HttpStatus> statuses = List.of(
                    HttpStatus.valueOf(f1.get().getStatusCode().value()),
                    HttpStatus.valueOf(f2.get().getStatusCode().value()));
            assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void concurrentResendLeavesOnlyOneActiveToken() throws Exception {
        registerUser("concurrent-resend@example.com");
        User user = userRepository.findByEmailIgnoreCase("concurrent-resend@example.com").orElseThrow();

        var latch = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> f1 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/resend-verification"),
                        new ResendVerificationRequest("concurrent-resend@example.com"),
                        String.class);
            });
            Future<ResponseEntity<String>> f2 = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/resend-verification"),
                        new ResendVerificationRequest("concurrent-resend@example.com"),
                        String.class);
            });
            latch.countDown();

            assertThat(f1.get().getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(f2.get().getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        List<UserVerificationToken> active = verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId());
        assertThat(active).hasSize(1);
    }

    @Test
    void verificationVersusResendRaceMaintainsConsistentState() throws Exception {
        registerUser("race-verify-resend@example.com");
        String firstToken = capturedRawToken.get();
        User user = userRepository.findByEmailIgnoreCase("race-verify-resend@example.com").orElseThrow();

        var latch = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> verifyFuture = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/verify-email"),
                        new VerifyEmailRequest(firstToken),
                        String.class);
            });
            Future<ResponseEntity<String>> resendFuture = executor.submit(() -> {
                latch.await();
                return restTemplate.postForEntity(
                        url("/api/v1/auth/resend-verification"),
                        new ResendVerificationRequest("race-verify-resend@example.com"),
                        String.class);
            });
            latch.countDown();

            HttpStatus verifyStatus = HttpStatus.valueOf(verifyFuture.get().getStatusCode().value());
            HttpStatus resendStatus = HttpStatus.valueOf(resendFuture.get().getStatusCode().value());
            assertThat(resendStatus).isEqualTo(HttpStatus.OK);

            User updated = userRepository.findByEmailIgnoreCase("race-verify-resend@example.com").orElseThrow();
            List<UserVerificationToken> active = verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId());
            if (verifyStatus == HttpStatus.OK) {
                assertThat(updated.getStatus()).isEqualTo(UserStatus.ACTIVE);
                assertThat(active).isEmpty();
            } else {
                assertThat(verifyStatus).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(updated.getStatus()).isEqualTo(UserStatus.PENDING_VERIFICATION);
                assertThat(active).hasSize(1);
            }
        }
    }

    @Test
    void resendRollsBackInvalidationAndNewTokenWhenEmailDispatchFails() {
        registerUser("resend-fail@example.com");
        String originalToken = capturedRawToken.get();
        User user = userRepository.findByEmailIgnoreCase("resend-fail@example.com").orElseThrow();

        doThrow(new IllegalStateException("SMTP down"))
                .when(emailService).sendVerificationEmail(eq("resend-fail@example.com"), anyString());

        assertThatThrownBy(() -> emailVerificationService.resendVerification("resend-fail@example.com"))
                .isInstanceOf(IllegalStateException.class);

        List<UserVerificationToken> active = verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId());
        assertThat(active).hasSize(1);
        assertThat(active.getFirst().getTokenHash()).isEqualTo(sha256Hex(originalToken));
    }

    @Test
    void rejectsVerificationForSuspendedOrAlreadyActiveUserAndResendIsNoOpForSuspended() {
        registerUser("suspended-verify@example.com");
        String suspendedToken = capturedRawToken.get();
        User suspended = userRepository.findByEmailIgnoreCase("suspended-verify@example.com").orElseThrow();
        suspended.setStatus(UserStatus.SUSPENDED);
        userRepository.saveAndFlush(suspended);

        ResponseEntity<String> suspendedVerify = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest(suspendedToken),
                String.class);
        assertThat(suspendedVerify.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(userRepository.findByEmailIgnoreCase("suspended-verify@example.com").orElseThrow().getStatus())
                .isEqualTo(UserStatus.SUSPENDED);

        ResponseEntity<String> suspendedResend = restTemplate.postForEntity(
                url("/api/v1/auth/resend-verification"),
                new ResendVerificationRequest("suspended-verify@example.com"),
                String.class);
        assertThat(suspendedResend.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(suspendedResend.getBody()).contains("If this email is registered and not yet verified");

        // Already-active user cannot reuse an unused token
        registerUser("active-verify@example.com");
        User active = userRepository.findByEmailIgnoreCase("active-verify@example.com").orElseThrow();
        active.setStatus(UserStatus.ACTIVE);
        active.setEmailVerifiedAt(Instant.now());
        userRepository.saveAndFlush(active);

        String extraUnused = "unused-token-for-active-user";
        verificationTokenRepository.saveAndFlush(new UserVerificationToken(
                active, sha256Hex(extraUnused), Instant.now().plus(Duration.ofHours(24))));
        ResponseEntity<String> activeVerify = restTemplate.postForEntity(
                url("/api/v1/auth/verify-email"),
                new VerifyEmailRequest(extraUnused),
                String.class);
        assertThat(activeVerify.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private void registerUser(String email) {
        ResponseEntity<String> response = restTemplate.postForEntity(
                url("/api/v1/auth/register"),
                new RegisterRequest(email, "S3cur3P@ss!", Role.APPLICANT),
                String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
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
