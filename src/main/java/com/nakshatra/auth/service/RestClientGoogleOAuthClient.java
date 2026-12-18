package com.nakshatra.auth.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nakshatra.common.exception.UnauthorizedException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Header;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import java.math.BigInteger;
import java.security.Key;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * {@link RestClient}-backed {@link GoogleOAuthClient} validating Google authorization codes
 * and RSA-signed OIDC ID tokens against Google's JWKS endpoint.
 */
@Service
public class RestClientGoogleOAuthClient implements GoogleOAuthClient {

    private static final Set<String> VALID_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    private final RestClient restClient;
    private final String clientId;
    private final String clientSecret;
    private final String tokenUri;
    private final String jwkSetUri;
    private volatile Map<String, Key> cachedKeys = Map.of();

    @Autowired
    public RestClientGoogleOAuthClient(
            RestClient.Builder restClientBuilder,
            @Value("${app.oauth2.google.client-id:}") String clientId,
            @Value("${app.oauth2.google.client-secret:}") String clientSecret,
            @Value("${app.oauth2.google.token-uri:https://oauth2.googleapis.com/token}") String tokenUri,
            @Value("${app.oauth2.google.jwk-set-uri:https://www.googleapis.com/oauth2/v3/certs}") String jwkSetUri) {
        this(restClientBuilder.build(), clientId, clientSecret, tokenUri, jwkSetUri);
    }

    RestClientGoogleOAuthClient(
            RestClient restClient,
            String clientId,
            String clientSecret,
            String tokenUri,
            String jwkSetUri) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.clientId = clientId != null ? clientId.trim() : "";
        this.clientSecret = clientSecret != null ? clientSecret.trim() : "";
        this.tokenUri = Objects.requireNonNull(tokenUri, "tokenUri must not be null");
        this.jwkSetUri = Objects.requireNonNull(jwkSetUri, "jwkSetUri must not be null");
    }

    @Override
    public GoogleTokenResponse exchangeAuthorizationCode(String code, String codeVerifier, String redirectUri) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw new IllegalStateException("Google OAuth2 client credentials are not configured");
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("code_verifier", codeVerifier);
        form.add("redirect_uri", redirectUri);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);

        try {
            TokenEndpointPayload response = restClient.post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenEndpointPayload.class);
            if (response == null || response.idToken() == null || response.idToken().isBlank()) {
                throw new UnauthorizedException("Google authentication failed");
            }
            return new GoogleTokenResponse(response.idToken());
        } catch (RestClientException exception) {
            throw new UnauthorizedException("Google authentication failed");
        }
    }

    @Override
    public GoogleIdTokenClaims verifyIdToken(String idToken) {
        if (idToken == null || idToken.isBlank() || clientId.isBlank()) {
            throw new UnauthorizedException("Google authentication failed");
        }
        try {
            Claims claims = Jwts.parser()
                    .keyLocator(new LocatorAdapter<>() {
                        @Override
                        protected Key locate(JwsHeader header) {
                            if (!"RS256".equals(header.getAlgorithm())) {
                                throw new JwtException("Unsupported ID token algorithm");
                            }
                            return resolvePublicKey(header.getKeyId());
                        }
                    })
                    .build()
                    .parseSignedClaims(idToken)
                    .getPayload();

            String issuer = claims.getIssuer();
            if (issuer == null || !VALID_ISSUERS.contains(issuer)) {
                throw new UnauthorizedException("Google authentication failed");
            }

            Set<String> audience = claims.getAudience();
            if (audience == null || !audience.contains(clientId)) {
                throw new UnauthorizedException("Google authentication failed");
            }

            String subject = claims.getSubject();
            String email = claims.get("email", String.class);
            Boolean emailVerified = claims.get("email_verified", Boolean.class);
            if (subject == null || subject.isBlank()
                    || email == null || email.isBlank()
                    || !Boolean.TRUE.equals(emailVerified)) {
                throw new UnauthorizedException("Google authentication failed");
            }

            return new GoogleIdTokenClaims(subject, email, true);
        } catch (JwtException | IllegalArgumentException exception) {
            throw new UnauthorizedException("Google authentication failed");
        }
    }

    private Key resolvePublicKey(String keyId) {
        if (keyId == null || keyId.isBlank()) {
            throw new JwtException("Missing kid in Google ID token");
        }
        Key key = cachedKeys.get(keyId);
        if (key != null) {
            return key;
        }
        refreshJwks();
        key = cachedKeys.get(keyId);
        if (key == null) {
            throw new JwtException("Unknown Google signing key");
        }
        return key;
    }

    private synchronized void refreshJwks() {
        try {
            JwkSetPayload jwkSet = restClient.get()
                    .uri(jwkSetUri)
                    .retrieve()
                    .body(JwkSetPayload.class);
            if (jwkSet == null || jwkSet.keys() == null) {
                throw new JwtException("Empty Google JWKS response");
            }
            Map<String, Key> refreshed = new HashMap<>();
            for (JwkKey jwk : jwkSet.keys()) {
                if ("RSA".equals(jwk.kty()) && jwk.kid() != null && jwk.n() != null && jwk.e() != null) {
                    refreshed.put(jwk.kid(), toRsaPublicKey(jwk.n(), jwk.e()));
                }
            }
            this.cachedKeys = Map.copyOf(refreshed);
        } catch (RestClientException exception) {
            throw new JwtException("Failed to fetch Google JWKS", exception);
        }
    }

    private static Key toRsaPublicKey(String modulusBase64Url, String exponentBase64Url) {
        try {
            byte[] modulusBytes = Base64.getUrlDecoder().decode(modulusBase64Url);
            byte[] exponentBytes = Base64.getUrlDecoder().decode(exponentBase64Url);
            var spec = new RSAPublicKeySpec(new BigInteger(1, modulusBytes), new BigInteger(1, exponentBytes));
            return KeyFactory.getInstance("RSA").generatePublic(spec);
        } catch (NoSuchAlgorithmException | InvalidKeySpecException exception) {
            throw new JwtException("Invalid RSA key in Google JWKS", exception);
        }
    }

    record TokenEndpointPayload(@JsonProperty("id_token") String idToken) {
    }

    record JwkSetPayload(List<JwkKey> keys) {
    }

    record JwkKey(String kty, String kid, String n, String e) {
    }
}
