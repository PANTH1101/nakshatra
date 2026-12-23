package com.nakshatra.auth.service;

import com.nakshatra.auth.dto.LoginResponse;
import com.nakshatra.auth.entity.RefreshToken;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.common.exception.UnauthorizedException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages refresh-token issuance, atomic rotation with PostgreSQL row locking,
 * reuse detection with family revocation, and logout revocation.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final String INVALID_REFRESH_TOKEN_MESSAGE = "Invalid or expired refresh token";

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final Duration refreshTokenTtl;

    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            JwtService jwtService,
            @Value("${app.refresh-token.expiration-days:7}") long expirationDays) {
        this.refreshTokenRepository = Objects.requireNonNull(
                refreshTokenRepository, "refreshTokenRepository must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.jwtService = Objects.requireNonNull(jwtService, "jwtService must not be null");
        if (expirationDays <= 0) {
            throw new IllegalStateException("app.refresh-token.expiration-days must be positive");
        }
        this.refreshTokenTtl = Duration.ofDays(expirationDays);
    }

    public record RotationResult(LoginResponse loginResponse, String rawRefreshToken) {
    }

    @Transactional
    public String issueForLogin(User user) {
        Objects.requireNonNull(user, "user must not be null");
        var rawToken = generateRawToken();
        var tokenHash = sha256Hex(rawToken);
        var familyId = UUID.randomUUID();
        var expiresAt = Instant.now().plus(refreshTokenTtl);
        refreshTokenRepository.saveAndFlush(new RefreshToken(user, tokenHash, familyId, expiresAt));
        return rawToken;
    }

    /**
     * Rotates a refresh token atomically under a PostgreSQL {@code FOR UPDATE} row lock.
     * Reuse of an already-rotated or revoked token revokes the entire token family and commits
     * the revocation before throwing {@link UnauthorizedException}.
     */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public RotationResult rotate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new UnauthorizedException(INVALID_REFRESH_TOKEN_MESSAGE);
        }

        var tokenHash = sha256Hex(rawToken);
        var userId = refreshTokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(() -> new UnauthorizedException(INVALID_REFRESH_TOKEN_MESSAGE));

        // Lock app.users first (consistent with PasswordResetService) to prevent deadlocks
        // and serialize refresh rotation against password-reset session revocation.
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new UnauthorizedException(INVALID_REFRESH_TOKEN_MESSAGE));
        var existing = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new UnauthorizedException(INVALID_REFRESH_TOKEN_MESSAGE));

        var now = Instant.now();

        // Reuse detection: any already-replaced or already-revoked token revokes the entire family.
        if (existing.getReplacedBy() != null || existing.getRevokedAt() != null) {
            revokeFamily(existing.getFamilyId(), now);
            log.warn("Detected refresh token reuse for family {}", existing.getFamilyId());
            throw new UnauthorizedException(INVALID_REFRESH_TOKEN_MESSAGE);
        }

        if (!existing.getExpiresAt().isAfter(now)) {
            existing.setRevokedAt(now);
            refreshTokenRepository.saveAndFlush(existing);
            throw new UnauthorizedException(INVALID_REFRESH_TOKEN_MESSAGE);
        }

        if (user.getStatus() != UserStatus.ACTIVE || user.getEmailVerifiedAt() == null) {
            revokeFamily(existing.getFamilyId(), now);
            throw new UnauthorizedException(INVALID_REFRESH_TOKEN_MESSAGE);
        }

        var newRawToken = generateRawToken();
        var newTokenHash = sha256Hex(newRawToken);
        var replacement = new RefreshToken(user, newTokenHash, existing.getFamilyId(), now.plus(refreshTokenTtl));
        var savedReplacement = refreshTokenRepository.saveAndFlush(replacement);

        existing.setRevokedAt(now);
        existing.setReplacedBy(savedReplacement);
        refreshTokenRepository.saveAndFlush(existing);

        var accessToken = jwtService.generateAccessToken(user);
        var loginResponse = new LoginResponse(accessToken, "Bearer", jwtService.getExpirationSeconds());
        return new RotationResult(loginResponse, newRawToken);
    }

    @Transactional
    public void revokeOnLogout(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        var tokenHash = sha256Hex(rawToken);
        refreshTokenRepository.findUserIdByTokenHash(tokenHash).ifPresent(userId -> {
            userRepository.findByIdForUpdate(userId);
            refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(token -> {
                if (token.getRevokedAt() == null) {
                    token.setRevokedAt(Instant.now());
                    refreshTokenRepository.saveAndFlush(token);
                }
            });
        });
    }

    private void revokeFamily(UUID familyId, Instant now) {
        List<RefreshToken> activeTokens = refreshTokenRepository.findAllByFamilyIdAndRevokedAtIsNull(familyId);
        for (RefreshToken token : activeTokens) {
            token.setRevokedAt(now);
        }
        if (!activeTokens.isEmpty()) {
            refreshTokenRepository.saveAllAndFlush(activeTokens);
        }
    }

    private String generateRawToken() {
        return TokenCodec.generateRawToken();
    }

    static String sha256Hex(String rawToken) {
        return TokenCodec.sha256Hex(rawToken);
    }
}
