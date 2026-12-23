package com.nakshatra.auth.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.nakshatra.auth.dto.ForgotPasswordRequest;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.PasswordResetTokenRepository;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.rate-limit.enabled=true",
            "app.rate-limit.trust-forward-headers=false",
            "app.rate-limit.rules.forgot-password.capacity=3",
            "app.rate-limit.rules.forgot-password.refill-seconds=3600",
            "app.rate-limit.rules.login.capacity=20",
            "app.rate-limit.rules.login.refill-seconds=900",
            "app.rate-limit.rules.oauth-link.capacity=2",
            "app.rate-limit.rules.oauth-link.refill-seconds=900"
        })
class RateLimitIntegrationTest {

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
    private FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration;

    @LocalServerPort
    private int port;

    @BeforeEach
    void cleanDatabase() {
        passwordResetTokenRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        verificationTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void enforcesHttp429WithRetryAfterAndIgnoresSpoofedForwardHeaders() {
        for (int i = 0; i < 3; i++) {
            ResponseEntity<String> ok = restTemplate.postForEntity(
                    url("/api/v1/auth/forgot-password"),
                    new ForgotPasswordRequest("nobody" + i + "@example.com"),
                    String.class);
            assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        // 4th request even with spoofed X-Forwarded-For must be rate-limited (429)
        var headers = new HttpHeaders();
        headers.add("X-Forwarded-For", "198.51.100.77");
        ResponseEntity<String> limited = restTemplate.postForEntity(
                url("/api/v1/auth/forgot-password"),
                new HttpEntity<>(new ForgotPasswordRequest("spoof@example.com"), headers),
                String.class);

        assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
        assertThat(limited.getBody()).contains("\"success\":false", "Too many requests");
    }

    @Test
    void preservesAccountLevelLoginLockoutAndAllowsNormalLoginWithinRateLimit() {
        var lockedUser = new User("rl-lockout@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        lockedUser.setEmailVerifiedAt(Instant.now());
        lockedUser.addRole(Role.APPLICANT);
        userRepository.saveAndFlush(lockedUser);

        var normalUser = new User("rl-normal@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        normalUser.setEmailVerifiedAt(Instant.now());
        normalUser.addRole(Role.APPLICANT);
        userRepository.saveAndFlush(normalUser);

        for (int i = 0; i < 5; i++) {
            ResponseEntity<String> fail = restTemplate.postForEntity(
                    url("/api/v1/auth/login"),
                    new LoginRequest("rl-lockout@example.com", "WrongPass1!"),
                    String.class);
            assertThat(fail.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        assertThat(userRepository.findByEmailIgnoreCase("rl-lockout@example.com").orElseThrow().getLockedUntil())
                .isNotNull();

        // Normal user can still log in successfully under the 20/15m IP rate limit
        ResponseEntity<String> ok = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("rl-normal@example.com", "S3cur3P@ss!"),
                String.class);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void filterExecutesOnceInsideSecurityChainAndUsesUserKeyForAuthenticatedOAuthLink() {
        assertThat(rateLimitFilterRegistration.isEnabled()).isFalse();

        var userA = new User("rl-oauth-a@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        userA.setEmailVerifiedAt(Instant.now());
        userA.addRole(Role.APPLICANT);
        userA = userRepository.saveAndFlush(userA);

        var userB = new User("rl-oauth-b@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        userB.setEmailVerifiedAt(Instant.now());
        userB.addRole(Role.APPLICANT);
        userB = userRepository.saveAndFlush(userB);

        var headersA = new HttpHeaders();
        headersA.set(HttpHeaders.COOKIE, loginCookie(userA.getEmail()));

        // Capacity = 2: first two requests pass RateLimitFilter (proving filter runs once, after session auth)
        for (int i = 0; i < 2; i++) {
            ResponseEntity<String> resp = restTemplate.postForEntity(
                    url("/api/v1/auth/oauth2/google/link/start"),
                    new HttpEntity<>("{}", headersA),
                    String.class);
            assertThat(resp.getStatusCode()).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        }

        // 3rd request from User A hits 429
        ResponseEntity<String> limitedA = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/start"),
                new HttpEntity<>("{}", headersA),
                String.class);
        assertThat(limitedA.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // User B from the same IP (127.0.0.1) still has an independent user:<principal> bucket
        var headersB = new HttpHeaders();
        headersB.set(HttpHeaders.COOKIE, loginCookie(userB.getEmail()));
        ResponseEntity<String> okB = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/start"),
                new HttpEntity<>("{}", headersB),
                String.class);
        assertThat(okB.getStatusCode()).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    private String loginCookie(String email) {
        var response = restTemplate.postForEntity(url("/api/v1/auth/login"),
                new LoginRequest(email, "S3cur3P@ss!"), String.class);
        return com.nakshatra.auth.SessionTestClient.cookie(response);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
