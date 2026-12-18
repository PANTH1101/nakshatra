package com.nakshatra.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.RefreshToken;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.auth.service.RefreshTokenService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthRefreshIntegrationTest {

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
    void loginIssuesHttpOnlyRefreshCookieAndStoresSha256HashWithSevenDayExpiry() throws Exception {
        User user = createActiveUser("login-cookie@example.com");

        Instant before = Instant.now();
        ResponseEntity<String> response = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("login-cookie@example.com", "S3cur3P@ss!"),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String setCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .isNotNull()
                .contains("refresh_token=")
                .contains("HttpOnly")
                .contains("SameSite=Lax")
                .contains("Path=/api/v1/auth")
                .contains("Max-Age=604800");

        String rawToken = extractCookieValue(setCookie);
        assertThat(response.getBody()).doesNotContain(rawToken);

        List<RefreshToken> stored = refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(user.getId());
        assertThat(stored).hasSize(1);
        RefreshToken token = stored.getFirst();
        assertThat(token.getTokenHash()).isEqualTo(sha256Hex(rawToken));
        assertThat(token.getTokenHash()).isNotEqualTo(rawToken);
        assertThat(token.getExpiresAt())
                .isAfter(before.plus(Duration.ofDays(6)).plus(Duration.ofHours(23)))
                .isBeforeOrEqualTo(Instant.now().plus(Duration.ofDays(7)).plusSeconds(10));
    }

    @Test
    void refreshRotatesTokenPreservingFamilyAndReuseDetectionRevokesEntireFamily() throws Exception {
        User user = createActiveUser("rotate@example.com");
        ResponseEntity<String> loginResponse = login("rotate@example.com");
        String token1 = extractCookieValue(loginResponse.getHeaders().getFirst(HttpHeaders.SET_COOKIE));

        // 1. Valid refresh rotates token1 -> token2 in the same family
        ResponseEntity<String> refresh1 = callRefresh(token1, null);
        assertThat(refresh1.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode refreshJson = objectMapper.readTree(refresh1.getBody());
        assertThat(refreshJson.path("data").path("accessToken").asText()).isNotBlank();
        assertThat(refreshJson.path("data").path("expiresIn").asLong()).isEqualTo(600L);

        String token2 = extractCookieValue(refresh1.getHeaders().getFirst(HttpHeaders.SET_COOKIE));
        assertThat(token2).isNotEqualTo(token1);

        RefreshToken entity1 = refreshTokenRepository.findByTokenHash(sha256Hex(token1)).orElseThrow();
        RefreshToken entity2 = refreshTokenRepository.findByTokenHash(sha256Hex(token2)).orElseThrow();
        assertThat(entity1.getRevokedAt()).isNotNull();
        assertThat(entity1.getReplacedBy()).isNotNull();
        assertThat(entity1.getReplacedBy().getId()).isEqualTo(entity2.getId());
        assertThat(entity2.getFamilyId()).isEqualTo(entity1.getFamilyId());
        assertThat(entity2.getRevokedAt()).isNull();

        // 2. Reuse of token1 -> 401 AND revokes entire family (including token2!) persisting past exception
        ResponseEntity<String> reuseResponse = callRefresh(token1, null);
        assertThat(reuseResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        assertThat(refreshTokenRepository.findAllByFamilyIdAndRevokedAtIsNull(entity1.getFamilyId())).isEmpty();
        assertThat(refreshTokenRepository.findByTokenHash(sha256Hex(token2)).orElseThrow().getRevokedAt()).isNotNull();

        // 3. token2 is now unusable
        ResponseEntity<String> afterRevocation = callRefresh(token2, null);
        assertThat(afterRevocation.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void rejectsExpiredRevokedAndSuspendedUserTokens() {
        User user = createActiveUser("invalid-tokens@example.com");
        UUID familyId = UUID.randomUUID();

        String rawExpired = "raw-expired-integration";
        refreshTokenRepository.saveAndFlush(new RefreshToken(
                user, sha256Hex(rawExpired), familyId, Instant.now().minusSeconds(60)));
        assertThat(callRefresh(rawExpired, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String rawRevoked = "raw-revoked-integration";
        RefreshToken revoked = new RefreshToken(
                user, sha256Hex(rawRevoked), familyId, Instant.now().plus(Duration.ofDays(7)));
        revoked.setRevokedAt(Instant.now().minusSeconds(10));
        refreshTokenRepository.saveAndFlush(revoked);
        assertThat(callRefresh(rawRevoked, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String rawSuspended = "raw-suspended-integration";
        refreshTokenRepository.saveAndFlush(new RefreshToken(
                user, sha256Hex(rawSuspended), UUID.randomUUID(), Instant.now().plus(Duration.ofDays(7))));
        user.setStatus(UserStatus.SUSPENDED);
        userRepository.saveAndFlush(user);
        assertThat(callRefresh(rawSuspended, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void concurrentRefreshAllowsOnlyOneRotationAndRevokesFamily() throws Exception {
        createActiveUser("concurrent-refresh@example.com");
        ResponseEntity<String> loginResponse = login("concurrent-refresh@example.com");
        String rawToken = extractCookieValue(loginResponse.getHeaders().getFirst(HttpHeaders.SET_COOKIE));
        UUID familyId = refreshTokenRepository.findByTokenHash(sha256Hex(rawToken)).orElseThrow().getFamilyId();

        var latch = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> f1 = executor.submit(() -> {
                latch.await();
                return callRefresh(rawToken, null);
            });
            Future<ResponseEntity<String>> f2 = executor.submit(() -> {
                latch.await();
                return callRefresh(rawToken, null);
            });
            latch.countDown();

            List<HttpStatus> statuses = List.of(
                    HttpStatus.valueOf(f1.get().getStatusCode().value()),
                    HttpStatus.valueOf(f2.get().getStatusCode().value()));
            assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.UNAUTHORIZED);
        }

        // The losing concurrent thread saw replaced_by_id != null and revoked the family
        assertThat(refreshTokenRepository.findAllByFamilyIdAndRevokedAtIsNull(familyId)).isEmpty();
    }

    @Test
    void logoutRevokesOnlyPresentedTokenClearsCookieAndIsIdempotent() throws Exception {
        createActiveUser("logout@example.com");
        ResponseEntity<String> login1 = login("logout@example.com");
        String accessToken = objectMapper.readTree(login1.getBody()).path("data").path("accessToken").asText();
        String refresh1 = extractCookieValue(login1.getHeaders().getFirst(HttpHeaders.SET_COOKIE));

        ResponseEntity<String> login2 = login("logout@example.com");
        String refresh2 = extractCookieValue(login2.getHeaders().getFirst(HttpHeaders.SET_COOKIE));

        ResponseEntity<String> logout1 = callLogout(accessToken, refresh1, null);
        assertThat(logout1.getStatusCode()).isEqualTo(HttpStatus.OK);
        String clearedCookie = logout1.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(clearedCookie)
                .isNotNull()
                .contains("refresh_token=")
                .contains("Max-Age=0")
                .contains("Path=/api/v1/auth")
                .contains("SameSite=Lax")
                .contains("HttpOnly");

        assertThat(refreshTokenRepository.findByTokenHash(sha256Hex(refresh1)).orElseThrow().getRevokedAt())
                .isNotNull();
        // Unrelated family remains active
        assertThat(refreshTokenRepository.findByTokenHash(sha256Hex(refresh2)).orElseThrow().getRevokedAt())
                .isNull();

        // Repeated logout is idempotent
        ResponseEntity<String> logout2 = callLogout(accessToken, refresh1, null);
        assertThat(logout2.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void rejectsCrossSiteAndUntrustedSameSiteRequestsAndAllowsSameOrigin() throws Exception {
        createActiveUser("csrf@example.com");
        ResponseEntity<String> loginResponse = login("csrf@example.com");
        String accessToken = objectMapper.readTree(loginResponse.getBody()).path("data").path("accessToken").asText();
        String refreshToken = extractCookieValue(loginResponse.getHeaders().getFirst(HttpHeaders.SET_COOKIE));

        ResponseEntity<String> crossSiteRefresh = callRefresh(refreshToken, "cross-site", null);
        assertThat(crossSiteRefresh.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(crossSiteRefresh.getBody()).contains("\"success\":false", "Cross-site request blocked");

        ResponseEntity<String> crossSiteLogout = callLogout(accessToken, refreshToken, "cross-site");
        assertThat(crossSiteLogout.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // same-site from untrusted sibling subdomain -> 403
        ResponseEntity<String> sameSiteUntrusted = callRefresh(refreshToken, "same-site", "https://evil.example.com");
        assertThat(sameSiteUntrusted.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Missing Sec-Fetch-Site with mismatched Origin -> 403
        ResponseEntity<String> mismatchedOrigin = callRefresh(refreshToken, null, "https://attacker.example.com");
        assertThat(mismatchedOrigin.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // same-origin (matching scheme/host/port) -> 200 OK
        ResponseEntity<String> sameOrigin = callRefresh(refreshToken, "same-origin", "http://localhost:" + port);
        assertThat(sameOrigin.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void logoutWithExpiredAccessTokenReturns401AndLeavesRefreshTokenIntact() {
        User user = createActiveUser("expired-logout@example.com");
        ResponseEntity<String> loginResponse = login("expired-logout@example.com");
        String refreshToken = extractCookieValue(loginResponse.getHeaders().getFirst(HttpHeaders.SET_COOKIE));

        var key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(
                "dGVzdC1qd3Qtc2VjcmV0LWtleS1mb3ItbmFrc2hhdHJhLWludGVncmF0aW9uLXRlc3RzLTI1Ng=="));
        String expiredAccess = Jwts.builder()
                .subject(user.getId().toString())
                .claim("roles", List.of("APPLICANT"))
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        ResponseEntity<String> logoutResponse = callLogout(expiredAccess, refreshToken, null);
        assertThat(logoutResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refreshTokenRepository.findByTokenHash(sha256Hex(refreshToken)).orElseThrow().getRevokedAt())
                .isNull();
    }

    private ResponseEntity<String> login(String email) {
        return restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest(email, "S3cur3P@ss!"),
                String.class);
    }

    private ResponseEntity<String> callRefresh(String rawRefreshToken, String secFetchSite) {
        return callRefresh(rawRefreshToken, secFetchSite, null);
    }

    private ResponseEntity<String> callRefresh(String rawRefreshToken, String secFetchSite, String origin) {
        var headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "refresh_token=" + rawRefreshToken);
        if (secFetchSite != null) {
            headers.add("Sec-Fetch-Site", secFetchSite);
        }
        if (origin != null) {
            headers.add(HttpHeaders.ORIGIN, origin);
        }
        return restTemplate.postForEntity(url("/api/v1/auth/refresh"), new HttpEntity<>(headers), String.class);
    }

    private ResponseEntity<String> callLogout(String accessToken, String rawRefreshToken, String secFetchSite) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.add(HttpHeaders.COOKIE, "refresh_token=" + rawRefreshToken);
        if (secFetchSite != null) {
            headers.add("Sec-Fetch-Site", secFetchSite);
        }
        return restTemplate.postForEntity(url("/api/v1/auth/logout"), new HttpEntity<>(headers), String.class);
    }

    private User createActiveUser(String email) {
        var user = new User(email, passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        user.setEmailVerifiedAt(Instant.now());
        user.addRole(Role.APPLICANT);
        return userRepository.saveAndFlush(user);
    }

    private static String extractCookieValue(String setCookieHeader) {
        String pair = setCookieHeader.split(";", 2)[0];
        return pair.substring("refresh_token=".length());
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
