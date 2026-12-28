package com.nakshatra.auth.service;

import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.entity.UserVerificationToken;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages email verification token creation, account activation, and verification resend.
 */
@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);
    private static final int MAX_CODE_ATTEMPTS = 5;
    private static final String CODE_HASH_PREFIX = "otp:";
    // Keep the expensive comparison on every well-formed failed guess, including unknown accounts.
    private static final String DUMMY_HASH = BCrypt.hashpw("000000", BCrypt.gensalt(12));
    private static final String INVALID_CODE_MESSAGE = "Invalid or expired verification code";
    private static final String INVALID_TOKEN_MESSAGE = "Invalid or expired verification token";

    private final UserRepository userRepository;
    private final UserVerificationTokenRepository verificationTokenRepository;
    private final EmailService emailService;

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
     * Generates a short-lived verification code, persists its salted hash, and dispatches
     * the verification email. Intended to be called within an active transaction.
     */
    @Transactional
    public void createAndSendVerificationToken(User user) {
        Objects.requireNonNull(user, "user must not be null");
        sendCode(user, null);
    }

    private void sendCode(User user, UserVerificationToken previous) {
        String code;
        do {
            code = TokenCodec.generateNumericCode();
        } while (previous != null && matchesCode(code, previous));
        var hash = CODE_HASH_PREFIX + BCrypt.hashpw(code, BCrypt.gensalt(12));
        verificationTokenRepository.saveAndFlush(new UserVerificationToken(user, hash, Instant.now().plus(CODE_TTL)));
        emailService.sendVerificationEmail(user.getEmail(), code);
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

        activate(user, token, now);
    }

    // Persist failed guesses even when the controller returns a generic 400.
    @Transactional(noRollbackFor = InvalidRequestException.class)
    public void verifyCode(String email, String code) {
        if (email == null || email.isBlank() || code == null || !code.matches("[0-9]{6}")) {
            throw new InvalidRequestException(INVALID_CODE_MESSAGE);
        }
        var user = userRepository.findByEmailIgnoreCaseForUpdate(email.trim().toLowerCase(Locale.ROOT))
                .filter(candidate -> candidate.getStatus() == UserStatus.PENDING_VERIFICATION).orElse(null);
        var token = user == null ? null : verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId()).stream()
                .filter(EmailVerificationService::isCode)
                .max(Comparator.comparing(UserVerificationToken::getCreatedAt)).orElse(null);
        if (token == null || token.getFailedAttempts() >= MAX_CODE_ATTEMPTS
                || !token.getExpiresAt().isAfter(Instant.now())) {
            BCrypt.checkpw(code, DUMMY_HASH);
            throw new InvalidRequestException(INVALID_CODE_MESSAGE);
        }
        if (!matchesCode(code, token)) {
            token.recordFailedAttempt();
            throw new InvalidRequestException(INVALID_CODE_MESSAGE);
        }
        var now = Instant.now();
        if (!token.getExpiresAt().isAfter(now)) {
            throw new InvalidRequestException(INVALID_CODE_MESSAGE);
        }
        activate(user, token, now);
    }

    private static boolean isCode(UserVerificationToken token) {
        return token.getTokenHash().startsWith(CODE_HASH_PREFIX);
    }

    private static boolean matchesCode(String code, UserVerificationToken token) {
        return BCrypt.checkpw(code, token.getTokenHash().substring(CODE_HASH_PREFIX.length()));
    }

    private void activate(User user, UserVerificationToken token, Instant now) {
        token.setUsedAt(now);
        verificationTokenRepository.saveAndFlush(token);

        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerifiedAt(now);
        userRepository.saveAndFlush(user);
        log.info("Verified email for user {}", user.getId());
    }

    /**
     * Invalidates any active verification tokens for a {@code PENDING_VERIFICATION} user
     * and dispatches a fresh verification code. Performs a silent no-op if the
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
        var previous = activeTokens.stream()
                .filter(EmailVerificationService::isCode)
                .max(Comparator.comparing(UserVerificationToken::getCreatedAt)).orElse(null);
        if (previous != null && previous.getCreatedAt().plus(RESEND_COOLDOWN).isAfter(now)) {
            return;
        }
        for (UserVerificationToken activeToken : activeTokens) {
            activeToken.setUsedAt(now);
        }
        if (!activeTokens.isEmpty()) {
            verificationTokenRepository.saveAllAndFlush(activeTokens);
        }

        sendCode(user, previous);
        log.info("Resent verification email for user {}", user.getId());
    }

    static String sha256Hex(String rawToken) {
        return TokenCodec.sha256Hex(rawToken);
    }
}
