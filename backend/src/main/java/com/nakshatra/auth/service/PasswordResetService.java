package com.nakshatra.auth.service;

import com.nakshatra.auth.entity.PasswordResetToken;
import com.nakshatra.auth.entity.RefreshToken;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.PasswordResetTokenRepository;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages password-reset token issuance, validation, password updates,
 * and revocation of active refresh-token families.
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final Duration RESET_TOKEN_TTL = Duration.ofMinutes(30);
    private static final String INVALID_TOKEN_MESSAGE = "Invalid or expired password reset token";

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.passwordResetTokenRepository = Objects.requireNonNull(
                passwordResetTokenRepository, "passwordResetTokenRepository must not be null");
        this.refreshTokenRepository = Objects.requireNonNull(
                refreshTokenRepository, "refreshTokenRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.emailService = Objects.requireNonNull(emailService, "emailService must not be null");
    }

    /**
     * Initiates a password reset for an eligible ({@code ACTIVE} and email-verified) account.
     * Performs a silent no-op for unknown, unverified, or suspended accounts to prevent enumeration.
     */
    @Transactional
    public void requestPasswordReset(String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        var normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        var userOpt = userRepository.findByEmailIgnoreCaseForUpdate(normalizedEmail);
        if (userOpt.isEmpty()) {
            return;
        }

        var user = userOpt.get();
        if (user.getStatus() != UserStatus.ACTIVE || user.getEmailVerifiedAt() == null) {
            return;
        }

        var now = Instant.now();
        invalidateActiveResetTokens(user.getId(), now);

        var rawToken = TokenCodec.generateRawToken();
        var tokenHash = TokenCodec.sha256Hex(rawToken);
        var expiresAt = now.plus(RESET_TOKEN_TTL);
        passwordResetTokenRepository.saveAndFlush(new PasswordResetToken(user, tokenHash, expiresAt));

        emailService.sendPasswordResetEmail(user.getEmail(), rawToken);
        log.info("Dispatched password reset for user {}", user.getId());
    }

    /**
     * Completes a password reset under a PostgreSQL {@code FOR UPDATE} lock on {@code app.users},
     * updating the BCrypt password hash, invalidating all active reset tokens, and revoking
     * all JDBC and legacy refresh-token sessions for the user.
     */
    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidRequestException(INVALID_TOKEN_MESSAGE);
        }

        var tokenHash = TokenCodec.sha256Hex(rawToken.trim());
        var userId = passwordResetTokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(() -> new InvalidRequestException(INVALID_TOKEN_MESSAGE));

        // Lock app.users first (same lock order as requestPasswordReset) to prevent deadlocks.
        var user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new InvalidRequestException(INVALID_TOKEN_MESSAGE));
        var token = passwordResetTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new InvalidRequestException(INVALID_TOKEN_MESSAGE));

        var now = Instant.now();
        if (token.getUsedAt() != null || !token.getExpiresAt().isAfter(now)) {
            throw new InvalidRequestException(INVALID_TOKEN_MESSAGE);
        }

        if (user.getStatus() != UserStatus.ACTIVE || user.getEmailVerifiedAt() == null) {
            throw new InvalidRequestException(INVALID_TOKEN_MESSAGE);
        }

        user.invalidateSessions();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setFailedLoginAttempts(0);
        user.setFailedLoginWindowStartedAt(null);
        user.setLockedUntil(null);
        userRepository.saveAndFlush(user);

        token.setUsedAt(now);
        passwordResetTokenRepository.saveAndFlush(token);
        invalidateActiveResetTokens(user.getId(), now);

        List<RefreshToken> activeRefreshTokens = refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(user.getId());
        for (RefreshToken refreshToken : activeRefreshTokens) {
            refreshToken.setRevokedAt(now);
        }
        if (!activeRefreshTokens.isEmpty()) {
            refreshTokenRepository.saveAllAndFlush(activeRefreshTokens);
        }

        log.info("Completed password reset for user {}", user.getId());
    }

    private void invalidateActiveResetTokens(java.util.UUID userId, Instant now) {
        List<PasswordResetToken> activeTokens = passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(userId);
        for (PasswordResetToken activeToken : activeTokens) {
            activeToken.setUsedAt(now);
        }
        if (!activeTokens.isEmpty()) {
            passwordResetTokenRepository.saveAllAndFlush(activeTokens);
        }
    }
}
