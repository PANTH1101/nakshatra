package com.nakshatra.auth.service;

import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.entity.UserVerificationToken;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages email verification token creation, account activation, and verification resend.
 */
@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final Duration VERIFICATION_TOKEN_TTL = Duration.ofHours(24);
    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final String INVALID_TOKEN_MESSAGE = "Invalid or expired verification token";

    private final UserRepository userRepository;
    private final UserVerificationTokenRepository verificationTokenRepository;
    private final EmailService emailService;
    private final SecureRandom secureRandom = new SecureRandom();

    public EmailVerificationService(
            UserRepository userRepository,
            UserVerificationTokenRepository verificationTokenRepository,
            EmailService emailService) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.verificationTokenRepository = Objects.requireNonNull(
                verificationTokenRepository, "verificationTokenRepository must not be null");
        this.emailService = Objects.requireNonNull(emailService, "emailService must not be null");
    }

    /**
     * Generates a 24-hour verification token, persists its SHA-256 hash, and dispatches
     * the verification email. Intended to be called within an active transaction.
     */
    @Transactional
    public void createAndSendVerificationToken(User user) {
        Objects.requireNonNull(user, "user must not be null");
        var now = Instant.now();
        var rawToken = generateRawToken();
        var tokenHash = sha256Hex(rawToken);
        var expiresAt = now.plus(VERIFICATION_TOKEN_TTL);
        verificationTokenRepository.saveAndFlush(new UserVerificationToken(user, tokenHash, expiresAt));
        emailService.sendVerificationEmail(user.getEmail(), rawToken);
    }

    /**
     * Verifies a raw verification token under a PostgreSQL {@code FOR UPDATE} lock,
     * marks it used, and activates the associated {@code PENDING_VERIFICATION} user.
     */
    @Transactional
    public void verifyEmail(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidRequestException(INVALID_TOKEN_MESSAGE);
        }

        var tokenHash = sha256Hex(rawToken.trim());
        var userId = verificationTokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(() -> new InvalidRequestException(INVALID_TOKEN_MESSAGE));

        // Lock app.users first (same lock order as resendVerification) to prevent deadlocks.
        var user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new InvalidRequestException(INVALID_TOKEN_MESSAGE));
        var token = verificationTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new InvalidRequestException(INVALID_TOKEN_MESSAGE));

        var now = Instant.now();
        if (token.getUsedAt() != null || !token.getExpiresAt().isAfter(now)) {
            throw new InvalidRequestException(INVALID_TOKEN_MESSAGE);
        }

        if (user.getStatus() != UserStatus.PENDING_VERIFICATION) {
            throw new InvalidRequestException(INVALID_TOKEN_MESSAGE);
        }

        token.setUsedAt(now);
        verificationTokenRepository.saveAndFlush(token);

        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerifiedAt(now);
        userRepository.saveAndFlush(user);
        log.info("Verified email for user {}", user.getId());
    }

    /**
     * Invalidates any active verification tokens for a {@code PENDING_VERIFICATION} user
     * and dispatches a fresh 24-hour verification token. Performs a silent no-op if the
     * email is unknown or already verified/suspended to prevent account enumeration.
     */
    @Transactional
    public void resendVerification(String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        var normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        var userOpt = userRepository.findByEmailIgnoreCaseForUpdate(normalizedEmail);
        if (userOpt.isEmpty()) {
            return;
        }

        var user = userOpt.get();
        if (user.getStatus() != UserStatus.PENDING_VERIFICATION) {
            return;
        }

        var now = Instant.now();
        List<UserVerificationToken> activeTokens =
                verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId());
        for (UserVerificationToken activeToken : activeTokens) {
            activeToken.setUsedAt(now);
        }
        if (!activeTokens.isEmpty()) {
            verificationTokenRepository.saveAllAndFlush(activeTokens);
        }

        createAndSendVerificationToken(user);
        log.info("Resent verification email for user {}", user.getId());
    }

    private String generateRawToken() {
        var bytes = new byte[TOKEN_BYTE_LENGTH];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256Hex(String rawToken) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            var hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is not available", exception);
        }
    }
}
