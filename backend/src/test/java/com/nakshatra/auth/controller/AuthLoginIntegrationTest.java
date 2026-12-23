package com.nakshatra.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AuthLoginIntegrationTest.SecuredProbeController.class)
class AuthLoginIntegrationTest {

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
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserVerificationTokenRepository verificationTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    @LocalServerPort
    private int port;

    @BeforeEach
    void cleanDatabase() {
        refreshTokenRepository.deleteAll();
        verificationTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void activeVerifiedUserLogsInAndAccessesSecuredEndpointsByRole() throws Exception {
        createUser("applicant@example.com", "S3cur3P@ss!", UserStatus.ACTIVE, Instant.now(), Role.APPLICANT);

        ResponseEntity<String> loginResponse = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("Applicant@Example.COM", "S3cur3P@ss!"),
                String.class);

        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode root = objectMapper.readTree(loginResponse.getBody());
        assertThat(root.path("success").asBoolean()).isTrue();
        assertThat(root.path("data").path("role").asText()).isEqualTo("APPLICANT");
        assertThat(root.path("data").has("accessToken")).isFalse();
        assertThat(root.path("data").has("sessionVersion")).isFalse();

        // Unauthenticated request to secured endpoint -> 401
        ResponseEntity<String> unauth = restTemplate.getForEntity(url("/api/v1/probe/applicant"), String.class);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Authenticated APPLICANT -> 200 on applicant endpoint, 403 on recruiter endpoint
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.COOKIE, com.nakshatra.auth.SessionTestClient.cookie(loginResponse));
        ResponseEntity<String> applicantOk = restTemplate.exchange(
                url("/api/v1/probe/applicant"), HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(applicantOk.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> recruiterForbidden = restTemplate.exchange(
                url("/api/v1/probe/recruiter"), HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(recruiterForbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void invalidPasswordUnknownEmailUnverifiedAndSuspendedReturnSameGeneric401() {
        createUser("active@example.com", "S3cur3P@ss!", UserStatus.ACTIVE, Instant.now(), Role.APPLICANT);
        createUser("pending@example.com", "S3cur3P@ss!", UserStatus.PENDING_VERIFICATION, null, Role.APPLICANT);
        createUser("suspended@example.com", "S3cur3P@ss!", UserStatus.SUSPENDED, Instant.now(), Role.APPLICANT);

        ResponseEntity<String> wrongPw = restTemplate.postForEntity(
                url("/api/v1/auth/login"), new LoginRequest("active@example.com", "WrongPass1!"), String.class);
        ResponseEntity<String> unknown = restTemplate.postForEntity(
                url("/api/v1/auth/login"), new LoginRequest("unknown@example.com", "S3cur3P@ss!"), String.class);
        ResponseEntity<String> pending = restTemplate.postForEntity(
                url("/api/v1/auth/login"), new LoginRequest("pending@example.com", "S3cur3P@ss!"), String.class);
        ResponseEntity<String> suspended = restTemplate.postForEntity(
                url("/api/v1/auth/login"), new LoginRequest("suspended@example.com", "S3cur3P@ss!"), String.class);

        assertThat(wrongPw.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(pending.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(suspended.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        assertThat(wrongPw.getBody()).contains("\"message\":\"Invalid email or password\"");
        assertThat(unknown.getBody()).contains("\"message\":\"Invalid email or password\"");
        assertThat(pending.getBody()).contains("\"message\":\"Invalid email or password\"");
        assertThat(suspended.getBody()).contains("\"message\":\"Invalid email or password\"");
    }

    @Test
    void locksAccountForFifteenMinutesAfterFiveFailedAttempts() {
        createUser("lockout@example.com", "S3cur3P@ss!", UserStatus.ACTIVE, Instant.now(), Role.APPLICANT);

        Instant before = Instant.now();
        for (int i = 0; i < 5; i++) {
            ResponseEntity<String> response = restTemplate.postForEntity(
                    url("/api/v1/auth/login"),
                    new LoginRequest("lockout@example.com", "WrongPass1!"),
                    String.class);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        User lockedUser = userRepository.findByEmailIgnoreCase("lockout@example.com").orElseThrow();
        assertThat(lockedUser.getFailedLoginAttempts()).isEqualTo(5);
        assertThat(lockedUser.getLockedUntil())
                .isAfter(before.plus(Duration.ofMinutes(14)))
                .isBeforeOrEqualTo(Instant.now().plus(Duration.ofMinutes(15)));

        // Even with the correct password, locked account cannot log in
        ResponseEntity<String> duringLockout = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("lockout@example.com", "S3cur3P@ss!"),
                String.class);
        assertThat(duringLockout.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(duringLockout.getBody()).contains("\"message\":\"Invalid email or password\"");
    }

    @Test
    void successfulLoginResetsFailedLoginAttempts() {
        createUser("reset@example.com", "S3cur3P@ss!", UserStatus.ACTIVE, Instant.now(), Role.APPLICANT);

        for (int i = 0; i < 3; i++) {
            restTemplate.postForEntity(
                    url("/api/v1/auth/login"),
                    new LoginRequest("reset@example.com", "WrongPass1!"),
                    String.class);
        }
        assertThat(userRepository.findByEmailIgnoreCase("reset@example.com").orElseThrow().getFailedLoginAttempts())
                .isEqualTo(3);

        ResponseEntity<String> success = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("reset@example.com", "S3cur3P@ss!"),
                String.class);
        assertThat(success.getStatusCode()).isEqualTo(HttpStatus.OK);

        User updatedUser = userRepository.findByEmailIgnoreCase("reset@example.com").orElseThrow();
        assertThat(updatedUser.getFailedLoginAttempts()).isZero();
        assertThat(updatedUser.getFailedLoginWindowStartedAt()).isNull();
        assertThat(updatedUser.getLockedUntil()).isNull();
    }

    @Test
    void doesNotLockAccountWhenPriorFailuresAreOlderThanFifteenMinutes() {
        var user = new User("rolling@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        user.setEmailVerifiedAt(Instant.now());
        user.addRole(Role.APPLICANT);
        user.setFailedLoginAttempts(4);
        user.setFailedLoginWindowStartedAt(Instant.now().minus(Duration.ofMinutes(16)));
        userRepository.saveAndFlush(user);

        // 5th failure overall, but 1st in the new 15-minute window -> should NOT lock
        ResponseEntity<String> failed = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("rolling@example.com", "WrongPass1!"),
                String.class);
        assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        User afterFailure = userRepository.findByEmailIgnoreCase("rolling@example.com").orElseThrow();
        assertThat(afterFailure.getFailedLoginAttempts()).isEqualTo(1);
        assertThat(afterFailure.getLockedUntil()).isNull();

        ResponseEntity<String> success = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("rolling@example.com", "S3cur3P@ss!"),
                String.class);
        assertThat(success.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void expiredLockoutAllowsSubsequentSuccessfulLogin() {
        var user = new User("expiredlock@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        user.setEmailVerifiedAt(Instant.now());
        user.addRole(Role.APPLICANT);
        user.setFailedLoginAttempts(5);
        user.setFailedLoginWindowStartedAt(Instant.now().minus(Duration.ofMinutes(20)));
        user.setLockedUntil(Instant.now().minus(Duration.ofMinutes(1)));
        userRepository.saveAndFlush(user);

        ResponseEntity<String> success = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("expiredlock@example.com", "S3cur3P@ss!"),
                String.class);
        assertThat(success.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void rejectsInvalidAndExpiredJwtWithJson401() {
        var invalidHeaders = new HttpHeaders();
        invalidHeaders.setBearerAuth("not.a.valid.jwt");
        ResponseEntity<String> invalidResponse = restTemplate.exchange(
                url("/api/v1/probe/applicant"), HttpMethod.GET, new HttpEntity<>(invalidHeaders), String.class);
        assertThat(invalidResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(invalidResponse.getBody()).contains("\"success\":false", "\"message\":\"Authentication required\"");

        var key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(
                "dGVzdC1qd3Qtc2VjcmV0LWtleS1mb3ItbmFrc2hhdHJhLWludGVncmF0aW9uLXRlc3RzLTI1Ng=="));
        String expiredJwt = Jwts.builder()
                .subject("00000000-0000-0000-0000-000000000001")
                .claim("roles", List.of("APPLICANT"))
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        var expiredHeaders = new HttpHeaders();
        expiredHeaders.setBearerAuth(expiredJwt);
        ResponseEntity<String> expiredResponse = restTemplate.exchange(
                url("/api/v1/probe/applicant"), HttpMethod.GET, new HttpEntity<>(expiredHeaders), String.class);
        assertThat(expiredResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(expiredResponse.getBody()).contains("\"success\":false", "\"message\":\"Authentication required\"");
    }

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private ResponseEntity<String> signIn(String cookie) {
        var headers = new HttpHeaders();
        if (cookie != null) headers.set(HttpHeaders.COOKIE, cookie);
        return restTemplate.postForEntity(url("/api/v1/auth/login"),
                new HttpEntity<>(new LoginRequest("session@example.com", sessionPassword), headers), String.class);
    }

    private final String sessionPassword = java.util.UUID.randomUUID() + "Az1!";

    private String startSession() {
        createUser("session@example.com", sessionPassword, UserStatus.ACTIVE, Instant.now(), Role.APPLICANT);
        return com.nakshatra.auth.SessionTestClient.cookie(signIn(null));
    }

    private ResponseEntity<String> me(String cookie) {
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.COOKIE, cookie);
        return restTemplate.exchange(url("/api/v1/auth/me"), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    @Test
    void persistentSessionSurvivesParallelReadsAndChangesIdOnLogin() throws Exception {
        String original = startSession();
        var login = signIn(original);
        var header = login.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(header != null && header.contains("HttpOnly") && header.contains("Path=/")
                && header.contains("SameSite=Lax") && header.contains("Max-Age=604800")).isTrue();
        var current = com.nakshatra.auth.SessionTestClient.cookie(login);
        assertThat(original.equals(current)).isFalse();
        assertThat(me(original).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var reads = java.util.stream.IntStream.range(0, 8).mapToObj(i -> pool.submit(() -> me(current))).toList();
            for (var read : reads) {
                var result = read.get();
                assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(result.getHeaders().containsKey(HttpHeaders.SET_COOKIE)).isFalse();
            }
        }
        assertThat(refreshTokenRepository.count()).isZero();
    }

    @Test
    void logoutInvalidatesOnlyThisSessionAndRequiresCsrfHeader() {
        var first = startSession();
        var second = com.nakshatra.auth.SessionTestClient.cookie(signIn(null));
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.COOKIE, first);
        var logout = url("/api/v1/auth/logout");
        var blocked = new TestRestTemplate().postForEntity(logout, new HttpEntity<>(headers), String.class);
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(me(first).getStatusCode()).isEqualTo(HttpStatus.OK);
        var response = restTemplate.postForEntity(logout, new HttpEntity<>(headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
        assertThat(me(first).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(me(second).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.postForEntity(logout, new HttpEntity<>(headers), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void rejectsExpiredSessionFromJdbc() {
        var cookie = startSession();
        String user = userRepository.findByEmailIgnoreCase("session@example.com").orElseThrow().getId().toString();
        assertThat(jdbc.update("update app.spring_session set last_access_time=0, expiry_time=0 where principal_name=?", user))
                .isEqualTo(1);
        assertThat(me(cookie).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void suspendedAccountLosesAccessOnNextRequest() {
        var cookie = startSession();
        var user = userRepository.findByEmailIgnoreCase("session@example.com").orElseThrow();
        user.setStatus(UserStatus.SUSPENDED);
        userRepository.saveAndFlush(user);
        assertThat(me(cookie).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        user.setStatus(UserStatus.ACTIVE);
        userRepository.saveAndFlush(user);
        assertThat(me(cookie).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void recentlyAccessedSessionStillExpiresAfterSevenDays() {
        var cookie = startSession();
        String user = userRepository.findByEmailIgnoreCase("session@example.com").orElseThrow().getId().toString();
        long created = Instant.now().minus(java.time.Duration.ofDays(7)).toEpochMilli();
        assertThat(jdbc.update("update app.spring_session set creation_time=? where principal_name=?", created, user))
                .isEqualTo(1);
        assertThat(me(cookie).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private void createUser(String email, String rawPassword, UserStatus status, Instant emailVerifiedAt, Role role) {
        var user = new User(email, passwordEncoder.encode(rawPassword), status);
        user.setEmailVerifiedAt(emailVerifiedAt);
        user.addRole(role);
        userRepository.saveAndFlush(user);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    @TestConfiguration
    @RestController
    @RequestMapping("/api/v1/probe")
    static class SecuredProbeController {

        @GetMapping("/applicant")
        @PreAuthorize("hasRole('APPLICANT')")
        String applicantOnly() {
            return "ok";
        }

        @GetMapping("/recruiter")
        @PreAuthorize("hasRole('RECRUITER')")
        String recruiterOnly() {
            return "ok";
        }
    }
}
