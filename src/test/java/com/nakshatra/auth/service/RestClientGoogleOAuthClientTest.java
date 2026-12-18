package com.nakshatra.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.nakshatra.common.exception.UnauthorizedException;
import io.jsonwebtoken.Jwts;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class RestClientGoogleOAuthClientTest {

    private static final String CLIENT_ID = "test-google-client-id";
    private static final String CLIENT_SECRET = "test-google-client-secret";
    private static final String TOKEN_URI = "https://oauth2.googleapis.com/token";
    private static final String JWKS_URI = "https://www.googleapis.com/oauth2/v3/certs";
    private static final String KEY_ID = "test-key-1";

    private static KeyPair rsaKeyPair;
    private static KeyPair otherKeyPair;
    private static String jwksJson;

    private MockRestServiceServer mockServer;
    private RestClientGoogleOAuthClient client;

    @BeforeAll
    static void generateKeys() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        rsaKeyPair = generator.generateKeyPair();
        otherKeyPair = generator.generateKeyPair();

        RSAPublicKey pub = (RSAPublicKey) rsaKeyPair.getPublic();
        String n = Base64.getUrlEncoder().withoutPadding().encodeToString(pub.getModulus().toByteArray());
        String e = Base64.getUrlEncoder().withoutPadding().encodeToString(pub.getPublicExponent().toByteArray());
        jwksJson = """
                {"keys":[{"kty":"RSA","kid":"%s","use":"sig","alg":"RS256","n":"%s","e":"%s"}]}
                """.formatted(KEY_ID, n, e);
    }

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        client = new RestClientGoogleOAuthClient(builder, CLIENT_ID, CLIENT_SECRET, TOKEN_URI, JWKS_URI);
    }

    @Test
    void exchangesAuthorizationCodeWithPkceVerifier() {
        mockServer.expect(requestTo(TOKEN_URI))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code_verifier=pkce-verifier-123")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code=auth-code-123")))
                .andRespond(withSuccess("{\"id_token\":\"fake.id.token\"}", MediaType.APPLICATION_JSON));

        var response = client.exchangeAuthorizationCode(
                "auth-code-123", "pkce-verifier-123", "http://localhost:8080/callback");

        assertThat(response.idToken()).isEqualTo("fake.id.token");
        mockServer.verify();
    }

    @Test
    void verifiesValidGoogleIdTokenAndRejectsInvalidOnes() {
        mockServer.expect(requestTo(JWKS_URI))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(jwksJson, MediaType.APPLICATION_JSON));

        String validToken = buildIdToken(
                "https://accounts.google.com", CLIENT_ID, "google-sub-1", "user@example.com", true,
                Instant.now().plusSeconds(300), rsaKeyPair);
        var claims = client.verifyIdToken(validToken);
        assertThat(claims.subject()).isEqualTo("google-sub-1");
        assertThat(claims.email()).isEqualTo("user@example.com");
        assertThat(claims.emailVerified()).isTrue();

        // Wrong audience
        String wrongAud = buildIdToken(
                "https://accounts.google.com", "other-client-id", "google-sub-1", "user@example.com", true,
                Instant.now().plusSeconds(300), rsaKeyPair);
        assertThatThrownBy(() -> client.verifyIdToken(wrongAud)).isInstanceOf(UnauthorizedException.class);

        // Expired
        String expired = buildIdToken(
                "https://accounts.google.com", CLIENT_ID, "google-sub-1", "user@example.com", true,
                Instant.now().minusSeconds(60), rsaKeyPair);
        assertThatThrownBy(() -> client.verifyIdToken(expired)).isInstanceOf(UnauthorizedException.class);

        // Unverified email
        String unverified = buildIdToken(
                "https://accounts.google.com", CLIENT_ID, "google-sub-1", "user@example.com", false,
                Instant.now().plusSeconds(300), rsaKeyPair);
        assertThatThrownBy(() -> client.verifyIdToken(unverified)).isInstanceOf(UnauthorizedException.class);

        // Wrong issuer
        String wrongIss = buildIdToken(
                "https://evil.example.com", CLIENT_ID, "google-sub-1", "user@example.com", true,
                Instant.now().plusSeconds(300), rsaKeyPair);
        assertThatThrownBy(() -> client.verifyIdToken(wrongIss)).isInstanceOf(UnauthorizedException.class);

        // Invalid signature
        String badSig = buildIdToken(
                "https://accounts.google.com", CLIENT_ID, "google-sub-1", "user@example.com", true,
                Instant.now().plusSeconds(300), otherKeyPair);
        assertThatThrownBy(() -> client.verifyIdToken(badSig)).isInstanceOf(UnauthorizedException.class);

        mockServer.verify();
    }

    private static String buildIdToken(
            String issuer,
            String audience,
            String subject,
            String email,
            boolean emailVerified,
            Instant expiresAt,
            KeyPair keyPair) {
        return Jwts.builder()
                .header().keyId(KEY_ID).and()
                .issuer(issuer)
                .audience().add(audience).and()
                .subject(subject)
                .claim("email", email)
                .claim("email_verified", emailVerified)
                .expiration(Date.from(expiresAt))
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }
}
