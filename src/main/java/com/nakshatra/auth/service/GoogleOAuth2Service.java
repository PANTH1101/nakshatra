package com.nakshatra.auth.service;

import com.nakshatra.auth.dto.OAuth2LoginResponse;
import com.nakshatra.auth.entity.AuthProvider;
import com.nakshatra.auth.entity.OAuthFlowType;
import com.nakshatra.auth.entity.OAuthTransaction;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserExternalIdentity;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserExternalIdentityRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.UnauthorizedException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Orchestrates Google OAuth2 Authorization Code + PKCE authentication and explicit account linking.
 */
@Service
public class GoogleOAuth2Service {

    private static final Logger log = LoggerFactory.getLogger(GoogleOAuth2Service.class);
    private static final String OAUTH_FAILED_MESSAGE = "Google authentication failed";
    private static final String EMAIL_EXISTS_MESSAGE =
            "An account with this email already exists. Please sign in and link Google explicitly.";

    private final UserRepository userRepository;
    private final UserExternalIdentityRepository externalIdentityRepository;
    private final OAuthTransactionService oauthTransactionService;
    private final GoogleOAuthClient googleOAuthClient;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;
    private final String clientId;
    private final String redirectUri;
    private final String authorizationUri;
    private final Duration transactionTtl;

    public GoogleOAuth2Service(
            UserRepository userRepository,
            UserExternalIdentityRepository externalIdentityRepository,
            OAuthTransactionService oauthTransactionService,
            GoogleOAuthClient googleOAuthClient,
            JwtService jwtService,
            RefreshTokenService refreshTokenService,
            PasswordEncoder passwordEncoder,
            TransactionTemplate transactionTemplate,
            @Value("${app.oauth2.google.client-id:}") String clientId,
            @Value("${app.oauth2.google.redirect-uri:http://localhost:8080/api/v1/auth/oauth2/google/callback}") String redirectUri,
            @Value("${app.oauth2.google.authorization-uri:https://accounts.google.com/o/oauth2/v2/auth}") String authorizationUri,
            @Value("${app.oauth2.google.transaction-ttl-seconds:300}") long transactionTtlSeconds) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.externalIdentityRepository = Objects.requireNonNull(
                externalIdentityRepository, "externalIdentityRepository must not be null");
        this.oauthTransactionService = Objects.requireNonNull(
                oauthTransactionService, "oauthTransactionService must not be null");
        this.googleOAuthClient = Objects.requireNonNull(googleOAuthClient, "googleOAuthClient must not be null");
        this.jwtService = Objects.requireNonNull(jwtService, "jwtService must not be null");
        this.refreshTokenService = Objects.requireNonNull(
                refreshTokenService, "refreshTokenService must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.transactionTemplate = Objects.requireNonNull(
                transactionTemplate, "transactionTemplate must not be null");
        this.clientId = clientId != null ? clientId.trim() : "";
        this.redirectUri = Objects.requireNonNull(redirectUri, "redirectUri must not be null");
        this.authorizationUri = Objects.requireNonNull(authorizationUri, "authorizationUri must not be null");
        this.transactionTtl = Duration.ofSeconds(transactionTtlSeconds);
    }

    public record StartResult(String authorizationUrl, String browserBindingToken) {
    }

    public record CallbackResult(OAuth2LoginResponse loginResponse, String rawRefreshToken) {
    }

    public StartResult startLogin(Role role) {
        if (role != Role.APPLICANT && role != Role.RECRUITER) {
            throw new InvalidRequestException("Google registration is only permitted for APPLICANT or RECRUITER");
        }
        return createTransaction(OAuthFlowType.LOGIN, role, null);
    }

    public CallbackResult handleCallback(String code, String state, String error, String browserBindingToken) {
        if (error != null && !error.isBlank()) {
            throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
        }
        if (code == null || code.isBlank() || state == null || state.isBlank()
                || browserBindingToken == null || browserBindingToken.isBlank()) {
            throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
        }

        // Tx 1: Consume OAuth state atomically so it cannot be replayed even if Google exchange or user creation fails.
        OAuthTransaction tx = oauthTransactionService.consumeTransaction(
                state, browserBindingToken, OAuthFlowType.LOGIN, null);

        // External HTTP calls run outside any database transaction.
        var tokenResponse = googleOAuthClient.exchangeAuthorizationCode(code, tx.getCodeVerifier(), redirectUri);
        var claims = googleOAuthClient.verifyIdToken(tokenResponse.idToken());
        if (!claims.emailVerified()) {
            throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
        }

        var normalizedEmail = claims.email().trim().toLowerCase(Locale.ROOT);

        // Tx 2: Authenticate existing Google user or register new user; unique constraint violations
        // cleanly roll back Tx 2 and are translated outside Tx 2 without UnexpectedRollbackException.
        try {
            return transactionTemplate.execute(status -> completeGoogleLogin(tx.getRole(), claims.subject(), normalizedEmail));
        } catch (DataIntegrityViolationException exception) {
            throw new InvalidRequestException(EMAIL_EXISTS_MESSAGE);
        }
    }

    private CallbackResult completeGoogleLogin(Role selectedRole, String googleSubject, String normalizedEmail) {
        var existingIdentity = externalIdentityRepository.findByProviderAndProviderSubject(
                AuthProvider.GOOGLE, googleSubject);

        final User user;
        final boolean isNewUser;
        if (existingIdentity.isPresent()) {
            user = userRepository.findByIdForUpdate(existingIdentity.get().getUser().getId())
                    .orElseThrow(() -> new UnauthorizedException(OAUTH_FAILED_MESSAGE));
            if (user.getStatus() != UserStatus.ACTIVE) {
                throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
            }
            isNewUser = false;
        } else {
            var existingByEmail = userRepository.findByEmailIgnoreCaseForUpdate(normalizedEmail);
            if (existingByEmail.isPresent()) {
                throw new InvalidRequestException(EMAIL_EXISTS_MESSAGE);
            }
            var newUser = new User(normalizedEmail, null, UserStatus.ACTIVE);
            newUser.setEmailVerifiedAt(Instant.now());
            newUser.addRole(selectedRole);
            user = userRepository.saveAndFlush(newUser);
            externalIdentityRepository.saveAndFlush(
                    new UserExternalIdentity(user, AuthProvider.GOOGLE, googleSubject));
            isNewUser = true;
            log.info("Registered Google user {} with role {}", user.getId(), selectedRole);
        }

        String accessToken = jwtService.generateAccessToken(user);
        String rawRefreshToken = refreshTokenService.issueForLogin(user);
        var loginResponse = new OAuth2LoginResponse(
                accessToken, "Bearer", jwtService.getExpirationSeconds(), isNewUser);
        return new CallbackResult(loginResponse, rawRefreshToken);
    }

    public StartResult startLinking(UUID authenticatedUserId, String currentPassword) {
        transactionTemplate.executeWithoutResult(status -> {
            User user = userRepository.findByIdForUpdate(authenticatedUserId)
                    .orElseThrow(() -> new UnauthorizedException("Authentication required"));
            if (user.getStatus() != UserStatus.ACTIVE || user.getEmailVerifiedAt() == null) {
                throw new UnauthorizedException("Authentication required");
            }
            if (user.getPasswordHash() != null) {
                if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
                    throw new UnauthorizedException("Invalid credentials");
                }
            }
            if (externalIdentityRepository.existsByUserIdAndProvider(authenticatedUserId, AuthProvider.GOOGLE)) {
                throw new InvalidRequestException("Google account is already linked");
            }
        });
        return createTransaction(OAuthFlowType.LINK, null, authenticatedUserId);
    }

    public void completeLinking(UUID authenticatedUserId, String code, String state, String browserBindingToken) {
        if (code == null || code.isBlank() || state == null || state.isBlank()
                || browserBindingToken == null || browserBindingToken.isBlank()) {
            throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
        }

        // Tx 1: Consume OAuth state atomically.
        OAuthTransaction tx = oauthTransactionService.consumeTransaction(
                state, browserBindingToken, OAuthFlowType.LINK, authenticatedUserId);

        // External HTTP calls run outside any database transaction.
        var tokenResponse = googleOAuthClient.exchangeAuthorizationCode(code, tx.getCodeVerifier(), redirectUri);
        var claims = googleOAuthClient.verifyIdToken(tokenResponse.idToken());
        if (!claims.emailVerified()) {
            throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
        }

        // Tx 2: Link identity atomically.
        try {
            transactionTemplate.executeWithoutResult(status -> {
                User user = userRepository.findByIdForUpdate(authenticatedUserId)
                        .orElseThrow(() -> new UnauthorizedException("Authentication required"));
                if (user.getStatus() != UserStatus.ACTIVE || user.getEmailVerifiedAt() == null) {
                    throw new UnauthorizedException("Authentication required");
                }
                if (externalIdentityRepository.existsByUserIdAndProvider(authenticatedUserId, AuthProvider.GOOGLE)) {
                    throw new InvalidRequestException("Google account is already linked");
                }
                var existingSubject = externalIdentityRepository.findByProviderAndProviderSubject(
                        AuthProvider.GOOGLE, claims.subject());
                if (existingSubject.isPresent()) {
                    throw new InvalidRequestException("Google account is already linked to another user");
                }
                externalIdentityRepository.saveAndFlush(
                        new UserExternalIdentity(user, AuthProvider.GOOGLE, claims.subject()));
                log.info("Linked Google identity to user {}", user.getId());
            });
        } catch (DataIntegrityViolationException exception) {
            throw new InvalidRequestException("Google account is already linked to another user");
        }
    }

    private StartResult createTransaction(OAuthFlowType flowType, Role role, UUID linkUserId) {
        if (clientId.isBlank()) {
            throw new IllegalStateException("Google OAuth2 client ID is not configured");
        }
        String rawState = TokenCodec.generateRawToken();
        String browserBindingToken = TokenCodec.generateRawToken();
        String codeVerifier = TokenCodec.generateRawToken() + TokenCodec.generateRawToken();
        String codeChallenge = pkceS256(codeVerifier);

        oauthTransactionService.createTransaction(
                rawState, browserBindingToken, codeVerifier, flowType, role, linkUserId, transactionTtl);

        String url = UriComponentsBuilder.fromUriString(authorizationUri)
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code")
                .queryParam("scope", "openid email profile")
                .queryParam("state", rawState)
                .queryParam("code_challenge", codeChallenge)
                .queryParam("code_challenge_method", "S256")
                .build()
                .encode()
                .toUriString();

        return new StartResult(url, browserBindingToken);
    }

    private static String pkceS256(String codeVerifier) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is not available", exception);
        }
    }
}
