package com.nakshatra.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.auth.dto.GoogleLinkCompleteRequest;
import com.nakshatra.auth.dto.GoogleLinkStartRequest;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.AuthProvider;
import com.nakshatra.auth.entity.OAuthFlowType;
import com.nakshatra.auth.entity.OAuthTransaction;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserExternalIdentity;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.OAuthTransactionRepository;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserExternalIdentityRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.auth.service.GoogleOAuthClient;
import com.nakshatra.common.exception.UnauthorizedException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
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
class AuthGoogleOAuth2IntegrationTest {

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
    private UserExternalIdentityRepository externalIdentityRepository;

    @Autowired
    private OAuthTransactionRepository oauthTransactionRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserVerificationTokenRepository verificationTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private GoogleOAuthClient googleOAuthClient;

    @LocalServerPort
    private int port;

    private TestRestTemplate noRedirectRestTemplate;

    @BeforeEach
    void setUp() {
        var factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(java.net.HttpURLConnection connection, String httpMethod)
                    throws java.io.IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        noRedirectRestTemplate = new TestRestTemplate(new RestTemplateBuilder().requestFactory(() -> factory));

        oauthTransactionRepository.deleteAll();
        externalIdentityRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        verificationTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void registersNewApplicantAndRecruiterViaGoogleWithPkceJwtAndRefreshCookie() throws Exception {
        // 1. Start APPLICANT Google OAuth2
        ResponseEntity<String> startApplicant = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        assertThat(startApplicant.getStatusCode()).isEqualTo(HttpStatus.FOUND);

        String location = startApplicant.getHeaders().getLocation().toString();
        String state = extractQueryParam(location, "state");
        String codeChallenge = extractQueryParam(location, "code_challenge");
        assertThat(extractQueryParam(location, "code_challenge_method")).isEqualTo("S256");
        String bindingCookie = extractCookieValue(
                startApplicant.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");

        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-app"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-token-app"));
        when(googleOAuthClient.verifyIdToken("id-token-app"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims("sub-app-1", "Google.Applicant@Example.COM", true));

        var headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "oauth_binding=" + bindingCookie);
        ResponseEntity<String> callback = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=code-app&state=" + state),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);

        assertThat(callback.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode json = objectMapper.readTree(callback.getBody());
        assertThat(json.path("data").path("accessToken").asText()).isNotBlank();
        assertThat(json.path("data").path("isNewUser").asBoolean()).isTrue();

        String refreshSetCookie = callback.getHeaders().get(HttpHeaders.SET_COOKIE).stream()
                .filter(c -> c.startsWith("refresh_token="))
                .findFirst()
                .orElseThrow();
        String rawRefresh = extractCookieValue(refreshSetCookie, "refresh_token");
        assertThat(callback.getBody()).doesNotContain(rawRefresh);

        // Verify PKCE verifier matched S256 challenge and exact redirectUri was passed
        ArgumentCaptor<String> verifierCaptor = ArgumentCaptor.forClass(String.class);
        verify(googleOAuthClient).exchangeAuthorizationCode(
                eq("code-app"),
                verifierCaptor.capture(),
                eq("http://localhost:8080/api/v1/auth/oauth2/google/callback"));
        assertThat(pkceS256(verifierCaptor.getValue())).isEqualTo(codeChallenge);

        User saved = userRepository.findByEmailIgnoreCase("google.applicant@example.com").orElseThrow();
        assertThat(saved.getPasswordHash()).isNull();
        assertThat(saved.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(saved.getEmailVerifiedAt()).isNotNull();
        assertThat(refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(saved.getId())).hasSize(1);
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "sub-app-1"))
                .isPresent();

        // 2. Replay of same state fails (401)
        ResponseEntity<String> replay = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=code-app&state=" + state),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 3. RECRUITER Google registration
        ResponseEntity<String> startRecruiter = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=RECRUITER"), String.class);
        String recruiterState = extractQueryParam(startRecruiter.getHeaders().getLocation().toString(), "state");
        String recruiterBinding = extractCookieValue(
                startRecruiter.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");
        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-rec"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-token-rec"));
        when(googleOAuthClient.verifyIdToken("id-token-rec"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims("sub-rec-1", "rec@example.com", true));
        var recHeaders = new HttpHeaders();
        recHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + recruiterBinding);
        ResponseEntity<String> recCallback = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=code-rec&state=" + recruiterState),
                HttpMethod.GET,
                new HttpEntity<>(recHeaders),
                String.class);
        assertThat(recCallback.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 4. Existing Google user logs in again -> isNewUser=false and existing role preserved
        ResponseEntity<String> startExisting = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        String existingState = extractQueryParam(startExisting.getHeaders().getLocation().toString(), "state");
        String existingBinding = extractCookieValue(
                startExisting.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");
        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-rec-2"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-token-rec-2"));
        when(googleOAuthClient.verifyIdToken("id-token-rec-2"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims("sub-rec-1", "rec@example.com", true));
        var existingHeaders = new HttpHeaders();
        existingHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + existingBinding);
        ResponseEntity<String> existingCallback = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=code-rec-2&state=" + existingState),
                HttpMethod.GET,
                new HttpEntity<>(existingHeaders),
                String.class);
        assertThat(existingCallback.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(existingCallback.getBody()).path("data").path("isNewUser").asBoolean())
                .isFalse();
        User recUser = userRepository.findByEmailIgnoreCase("rec@example.com").orElseThrow();
        assertThat(jdbcTemplate.queryForList(
                        "select role from app.user_roles where user_id = ?", String.class, recUser.getId()))
                .containsExactly("RECRUITER");
    }

    @Test
    void rejectsAdminStartInvalidStateExpiredTransactionUnverifiedEmailAndSuspendedUser() {
        // ADMIN role rejected
        ResponseEntity<String> adminStart = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=ADMIN"), String.class);
        assertThat(adminStart.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Invalid state
        var headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "oauth_binding=fake-binding");
        ResponseEntity<String> badState = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=c&state=unknown-state"),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
        assertThat(badState.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Expired transaction
        oauthTransactionRepository.saveAndFlush(new OAuthTransaction(
                sha256Hex("expired-state"),
                sha256Hex("expired-binding"),
                "verifier",
                OAuthFlowType.LOGIN,
                Role.APPLICANT,
                null,
                Instant.now().minusSeconds(10)));
        var expiredHeaders = new HttpHeaders();
        expiredHeaders.add(HttpHeaders.COOKIE, "oauth_binding=expired-binding");
        ResponseEntity<String> expiredRes = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=c&state=expired-state"),
                HttpMethod.GET,
                new HttpEntity<>(expiredHeaders),
                String.class);
        assertThat(expiredRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Unverified Google email rejected
        ResponseEntity<String> start = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        String state = extractQueryParam(start.getHeaders().getLocation().toString(), "state");
        String binding = extractCookieValue(start.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");
        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-unverified"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-unverified"));
        when(googleOAuthClient.verifyIdToken("id-unverified"))
                .thenThrow(new UnauthorizedException("Google authentication failed"));
        var unvHeaders = new HttpHeaders();
        unvHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + binding);
        ResponseEntity<String> unvRes = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=code-unverified&state=" + state),
                HttpMethod.GET,
                new HttpEntity<>(unvHeaders),
                String.class);
        assertThat(unvRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Suspended Google-linked user rejected
        User suspended = new User("suspended-google@example.com", null, UserStatus.SUSPENDED);
        suspended.setEmailVerifiedAt(Instant.now());
        suspended.addRole(Role.APPLICANT);
        userRepository.saveAndFlush(suspended);
        externalIdentityRepository.saveAndFlush(new UserExternalIdentity(suspended, AuthProvider.GOOGLE, "sub-susp"));

        ResponseEntity<String> startSusp = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        String suspState = extractQueryParam(startSusp.getHeaders().getLocation().toString(), "state");
        String suspBinding = extractCookieValue(startSusp.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");
        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-susp"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-susp"));
        when(googleOAuthClient.verifyIdToken("id-susp"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims("sub-susp", "suspended-google@example.com", true));
        var suspHeaders = new HttpHeaders();
        suspHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + suspBinding);
        ResponseEntity<String> suspRes = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=code-susp&state=" + suspState),
                HttpMethod.GET,
                new HttpEntity<>(suspHeaders),
                String.class);
        assertThat(suspRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void doesNotAutoLinkPasswordAccountAndSupportsExplicitAuthenticatedLinkingAndRejectsDuplicateGoogleId()
            throws Exception {
        User pwUser = new User("pw-user@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        pwUser.setEmailVerifiedAt(Instant.now());
        pwUser.addRole(Role.RECRUITER);
        userRepository.saveAndFlush(pwUser);

        // 1. Public Google login with matching email must NOT auto-link
        ResponseEntity<String> start = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        String state = extractQueryParam(start.getHeaders().getLocation().toString(), "state");
        String binding = extractCookieValue(start.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");
        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-collision"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-collision"));
        when(googleOAuthClient.verifyIdToken("id-collision"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims("sub-pw-1", "pw-user@example.com", true));

        var headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "oauth_binding=" + binding);
        ResponseEntity<String> collisionRes = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=code-collision&state=" + state),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
        assertThat(collisionRes.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(externalIdentityRepository.existsByUserIdAndProvider(pwUser.getId(), AuthProvider.GOOGLE)).isFalse();

        // 2. Explicit authenticated linking requires valid password confirmation
        ResponseEntity<String> loginRes = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("pw-user@example.com", "S3cur3P@ss!"),
                String.class);
        String accessToken = objectMapper.readTree(loginRes.getBody()).path("data").path("accessToken").asText();

        var authHeaders = new HttpHeaders();
        authHeaders.setBearerAuth(accessToken);
        ResponseEntity<String> wrongPwLink = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/start"),
                new HttpEntity<>(new GoogleLinkStartRequest("WrongPass1!"), authHeaders),
                String.class);
        assertThat(wrongPwLink.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<String> linkStart = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/start"),
                new HttpEntity<>(new GoogleLinkStartRequest("S3cur3P@ss!"), authHeaders),
                String.class);
        assertThat(linkStart.getStatusCode()).isEqualTo(HttpStatus.OK);
        String linkAuthUrl = objectMapper.readTree(linkStart.getBody()).path("data").path("authorizationUrl").asText();
        String linkState = extractQueryParam(linkAuthUrl, "state");
        String linkBinding = extractCookieValue(linkStart.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");

        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-link"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-link"));
        when(googleOAuthClient.verifyIdToken("id-link"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims("sub-pw-1", "pw-user@example.com", true));

        var completeHeaders = new HttpHeaders();
        completeHeaders.setBearerAuth(accessToken);
        completeHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + linkBinding);
        ResponseEntity<String> linkComplete = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/complete"),
                new HttpEntity<>(new GoogleLinkCompleteRequest("code-link", linkState), completeHeaders),
                String.class);
        assertThat(linkComplete.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "sub-pw-1"))
                .isPresent();

        // 3. Duplicate Google identity cannot be linked to a second user
        User otherUser = new User("other@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        otherUser.setEmailVerifiedAt(Instant.now());
        otherUser.addRole(Role.APPLICANT);
        userRepository.saveAndFlush(otherUser);

        ResponseEntity<String> otherLogin = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("other@example.com", "S3cur3P@ss!"),
                String.class);
        String otherToken = objectMapper.readTree(otherLogin.getBody()).path("data").path("accessToken").asText();
        var otherAuthHeaders = new HttpHeaders();
        otherAuthHeaders.setBearerAuth(otherToken);
        ResponseEntity<String> otherLinkStart = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/start"),
                new HttpEntity<>(new GoogleLinkStartRequest("S3cur3P@ss!"), otherAuthHeaders),
                String.class);
        String otherState = extractQueryParam(
                objectMapper.readTree(otherLinkStart.getBody()).path("data").path("authorizationUrl").asText(), "state");
        String otherBinding = extractCookieValue(
                otherLinkStart.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");

        var otherCompleteHeaders = new HttpHeaders();
        otherCompleteHeaders.setBearerAuth(otherToken);
        otherCompleteHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + otherBinding);
        ResponseEntity<String> duplicateLink = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/complete"),
                new HttpEntity<>(new GoogleLinkCompleteRequest("code-link", otherState), otherCompleteHeaders),
                String.class);
        assertThat(duplicateLink.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 4. Different authenticated user cannot complete someone else's link transaction
        ResponseEntity<String> pwUserLinkStart = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/start"),
                new HttpEntity<>(new GoogleLinkStartRequest("S3cur3P@ss!"), authHeaders),
                String.class);
        // pwUser already linked, so test with a fresh third user vs otherUser
        User thirdUser = new User("third@example.com", passwordEncoder.encode("S3cur3P@ss!"), UserStatus.ACTIVE);
        thirdUser.setEmailVerifiedAt(Instant.now());
        thirdUser.addRole(Role.APPLICANT);
        userRepository.saveAndFlush(thirdUser);
        ResponseEntity<String> thirdLogin = restTemplate.postForEntity(
                url("/api/v1/auth/login"),
                new LoginRequest("third@example.com", "S3cur3P@ss!"),
                String.class);
        String thirdToken = objectMapper.readTree(thirdLogin.getBody()).path("data").path("accessToken").asText();
        var thirdAuthHeaders = new HttpHeaders();
        thirdAuthHeaders.setBearerAuth(thirdToken);
        ResponseEntity<String> thirdLinkStart = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/start"),
                new HttpEntity<>(new GoogleLinkStartRequest("S3cur3P@ss!"), thirdAuthHeaders),
                String.class);
        String thirdState = extractQueryParam(
                objectMapper.readTree(thirdLinkStart.getBody()).path("data").path("authorizationUrl").asText(), "state");
        String thirdBinding = extractCookieValue(
                thirdLinkStart.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");

        var crossUserHeaders = new HttpHeaders();
        crossUserHeaders.setBearerAuth(otherToken);
        crossUserHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + thirdBinding);
        ResponseEntity<String> crossUserComplete = restTemplate.postForEntity(
                url("/api/v1/auth/oauth2/google/link/complete"),
                new HttpEntity<>(new GoogleLinkCompleteRequest("code-link", thirdState), crossUserHeaders),
                String.class);
        assertThat(crossUserComplete.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void rejectsMissingOrWrongBindingCookieAndAuthorizationDenial() {
        ResponseEntity<String> start = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        String state = extractQueryParam(start.getHeaders().getLocation().toString(), "state");
        String binding = extractCookieValue(start.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");

        // Missing binding cookie -> 401
        ResponseEntity<String> missingCookie = restTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google/callback?code=c&state=" + state), String.class);
        assertThat(missingCookie.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Wrong binding cookie -> 401
        var wrongHeaders = new HttpHeaders();
        wrongHeaders.add(HttpHeaders.COOKIE, "oauth_binding=wrong-binding");
        ResponseEntity<String> wrongCookie = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?code=c&state=" + state),
                HttpMethod.GET,
                new HttpEntity<>(wrongHeaders),
                String.class);
        assertThat(wrongCookie.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Authorization denial -> 401
        var validHeaders = new HttpHeaders();
        validHeaders.add(HttpHeaders.COOKIE, "oauth_binding=" + binding);
        ResponseEntity<String> denied = restTemplate.exchange(
                url("/api/v1/auth/oauth2/google/callback?error=access_denied&state=" + state),
                HttpMethod.GET,
                new HttpEntity<>(validHeaders),
                String.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void concurrentCallbacksAllowOnlyOneSuccessAndConcurrentFirstTimeLoginsPreventDuplicates() throws Exception {
        // 1. Concurrent callbacks with same state
        ResponseEntity<String> start = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        String state = extractQueryParam(start.getHeaders().getLocation().toString(), "state");
        String binding = extractCookieValue(start.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");

        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-race"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-race"));
        when(googleOAuthClient.verifyIdToken("id-race"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims("sub-race-1", "race-google@example.com", true));

        var headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "oauth_binding=" + binding);

        var latch1 = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> f1 = executor.submit(() -> {
                latch1.await();
                return restTemplate.exchange(
                        url("/api/v1/auth/oauth2/google/callback?code=code-race&state=" + state),
                        HttpMethod.GET, new HttpEntity<>(headers), String.class);
            });
            Future<ResponseEntity<String>> f2 = executor.submit(() -> {
                latch1.await();
                return restTemplate.exchange(
                        url("/api/v1/auth/oauth2/google/callback?code=code-race&state=" + state),
                        HttpMethod.GET, new HttpEntity<>(headers), String.class);
            });
            latch1.countDown();

            List<HttpStatus> statuses = List.of(
                    HttpStatus.valueOf(f1.get().getStatusCode().value()),
                    HttpStatus.valueOf(f2.get().getStatusCode().value()));
            assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.UNAUTHORIZED);
        }

        // 2. Concurrent first-time logins with two distinct transactions for the same new Google user
        ResponseEntity<String> startA = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        ResponseEntity<String> startB = noRedirectRestTemplate.getForEntity(
                url("/api/v1/auth/oauth2/google?role=APPLICANT"), String.class);
        String stateA = extractQueryParam(startA.getHeaders().getLocation().toString(), "state");
        String bindingA = extractCookieValue(startA.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");
        String stateB = extractQueryParam(startB.getHeaders().getLocation().toString(), "state");
        String bindingB = extractCookieValue(startB.getHeaders().getFirst(HttpHeaders.SET_COOKIE), "oauth_binding");

        when(googleOAuthClient.exchangeAuthorizationCode(eq("code-first-race"), anyString(), anyString()))
                .thenReturn(new GoogleOAuthClient.GoogleTokenResponse("id-first-race"));
        when(googleOAuthClient.verifyIdToken("id-first-race"))
                .thenReturn(new GoogleOAuthClient.GoogleIdTokenClaims(
                        "sub-first-race", "first-race@example.com", true));

        var headersA = new HttpHeaders();
        headersA.add(HttpHeaders.COOKIE, "oauth_binding=" + bindingA);
        var headersB = new HttpHeaders();
        headersB.add(HttpHeaders.COOKIE, "oauth_binding=" + bindingB);

        var latch2 = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> fA = executor.submit(() -> {
                latch2.await();
                return restTemplate.exchange(
                        url("/api/v1/auth/oauth2/google/callback?code=code-first-race&state=" + stateA),
                        HttpMethod.GET, new HttpEntity<>(headersA), String.class);
            });
            Future<ResponseEntity<String>> fB = executor.submit(() -> {
                latch2.await();
                return restTemplate.exchange(
                        url("/api/v1/auth/oauth2/google/callback?code=code-first-race&state=" + stateB),
                        HttpMethod.GET, new HttpEntity<>(headersB), String.class);
            });
            latch2.countDown();

            List<HttpStatus> statuses = List.of(
                    HttpStatus.valueOf(fA.get().getStatusCode().value()),
                    HttpStatus.valueOf(fB.get().getStatusCode().value()));
            assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.BAD_REQUEST);
        }

        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "sub-first-race"))
                .isPresent();
        assertThat(userRepository.findByEmailIgnoreCase("first-race@example.com")).isPresent();
        // Both OAuth transactions (winner and loser) must remain consumed in PostgreSQL.
        assertThat(oauthTransactionRepository.findByStateHash(sha256Hex(stateA)).orElseThrow().getUsedAt())
                .isNotNull();
        assertThat(oauthTransactionRepository.findByStateHash(sha256Hex(stateB)).orElseThrow().getUsedAt())
                .isNotNull();
    }

    private static String extractQueryParam(String url, String name) {
        String query = URI.create(url).getRawQuery();
        for (String param : query.split("&")) {
            String[] kv = param.split("=", 2);
            if (name.equals(kv[0])) {
                return kv[1];
            }
        }
        throw new IllegalArgumentException("Missing query param: " + name);
    }

    private static String extractCookieValue(String setCookieHeader, String cookieName) {
        String pair = setCookieHeader.split(";", 2)[0];
        return pair.substring((cookieName + "=").length());
    }

    private static String pkceS256(String codeVerifier) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    }

    private static String sha256Hex(String value) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
