package com.nakshatra.auth.service;

import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.dto.RegisterResponse;
import com.nakshatra.auth.entity.Role;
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
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for user registration workflows.
 */
@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);
    private static final Duration VERIFICATION_TOKEN_TTL = Duration.ofHours(24);
    private static final int TOKEN_BYTE_LENGTH = 32;

    private final UserRepository userRepository;
    private final UserVerificationTokenRepository verificationTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final SecureRandom secureRandom = new SecureRandom();

    public UserService(
            UserRepository userRepository,
            UserVerificationTokenRepository verificationTokenRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.verificationTokenRepository = Objects.requireNonNull(
                verificationTokenRepository, "verificationTokenRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.emailService = Objects.requireNonNull(emailService, "emailService must not be null");
    }

    /**
     * Registers a new {@code APPLICANT} or {@code RECRUITER} account in {@code PENDING_VERIFICATION}
     * status, stores a hashed 24-hour verification token, and initiates verification email delivery.
     */
    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        if (request.role() == Role.ADMIN) {
            throw new InvalidRequestException("Registration with ADMIN role is not permitted");
        }

        var normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new InvalidRequestException("An account with this email already exists");
        }

        var passwordHash = passwordEncoder.encode(request.password());
        var user = new User(normalizedEmail, passwordHash, UserStatus.PENDING_VERIFICATION);
        user.addRole(request.role());
        final User savedUser;
        try {
            savedUser = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            throw new InvalidRequestException("An account with this email already exists");
        }

        var rawToken = generateRawToken();
        var tokenHash = sha256Hex(rawToken);
        var expiresAt = Instant.now().plus(VERIFICATION_TOKEN_TTL);
        verificationTokenRepository.saveAndFlush(new UserVerificationToken(savedUser, tokenHash, expiresAt));

        emailService.sendVerificationEmail(savedUser.getEmail(), rawToken);
        log.info("Registered user {} with role {}", savedUser.getId(), request.role());

        return new RegisterResponse(savedUser.getId(), savedUser.getEmail(), request.role(), savedUser.getStatus());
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
