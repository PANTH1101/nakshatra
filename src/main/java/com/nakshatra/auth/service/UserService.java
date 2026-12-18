package com.nakshatra.auth.service;

import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.dto.LoginResponse;
import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.dto.RegisterResponse;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.entity.UserVerificationToken;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.UnauthorizedException;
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
import java.util.UUID;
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
    private static final Duration LOCKOUT_WINDOW = Duration.ofMinutes(15);
    private static final Duration LOCKOUT_DURATION = Duration.ofMinutes(15);
    private static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;
    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final String INVALID_CREDENTIALS_MESSAGE = "Invalid email or password";

    private final UserRepository userRepository;
    private final UserVerificationTokenRepository verificationTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final String dummyPasswordHash;
    private final SecureRandom secureRandom = new SecureRandom();

    public UserService(
            UserRepository userRepository,
            UserVerificationTokenRepository verificationTokenRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService,
            JwtService jwtService,
            RefreshTokenService refreshTokenService) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.verificationTokenRepository = Objects.requireNonNull(
                verificationTokenRepository, "verificationTokenRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.emailService = Objects.requireNonNull(emailService, "emailService must not be null");
        this.jwtService = Objects.requireNonNull(jwtService, "jwtService must not be null");
        this.refreshTokenService = Objects.requireNonNull(
                refreshTokenService, "refreshTokenService must not be null");
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public record LoginResult(LoginResponse loginResponse, String rawRefreshToken) {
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

    /**
     * Authenticates an {@code ACTIVE}, email-verified user and issues a short-lived JWT access token.
     * Tracks failed password attempts and enforces a 15-minute lockout after 5 failures.
     */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public LoginResult login(LoginRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        var normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        var user = userRepository.findByEmailIgnoreCase(normalizedEmail).orElse(null);
        if (user == null) {
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            throw new UnauthorizedException(INVALID_CREDENTIALS_MESSAGE);
        }

        var now = Instant.now();
        if (user.getLockedUntil() != null) {
            if (user.getLockedUntil().isAfter(now)) {
                passwordEncoder.matches(request.password(), dummyPasswordHash);
                throw new UnauthorizedException(INVALID_CREDENTIALS_MESSAGE);
            }
            user.setLockedUntil(null);
            user.setFailedLoginAttempts(0);
            user.setFailedLoginWindowStartedAt(null);
        }

        if (user.getStatus() != UserStatus.ACTIVE
                || user.getEmailVerifiedAt() == null
                || user.getPasswordHash() == null) {
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            throw new UnauthorizedException(INVALID_CREDENTIALS_MESSAGE);
        }

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            recordFailedLoginAttempt(user, now);
            throw new UnauthorizedException(INVALID_CREDENTIALS_MESSAGE);
        }

        if (user.getFailedLoginAttempts() > 0
                || user.getFailedLoginWindowStartedAt() != null
                || user.getLockedUntil() != null) {
            user.setFailedLoginAttempts(0);
            user.setFailedLoginWindowStartedAt(null);
            user.setLockedUntil(null);
            userRepository.saveAndFlush(user);
        }

        var accessToken = jwtService.generateAccessToken(user);
        var rawRefreshToken = refreshTokenService.issueForLogin(user);
        log.info("Authenticated user {}", user.getId());
        var loginResponse = new LoginResponse(accessToken, "Bearer", jwtService.getExpirationSeconds());
        return new LoginResult(loginResponse, rawRefreshToken);
    }

    private void recordFailedLoginAttempt(User user, Instant now) {
        Instant windowStart = user.getFailedLoginWindowStartedAt();
        if (windowStart == null || windowStart.plus(LOCKOUT_WINDOW).isBefore(now)) {
            user.setFailedLoginWindowStartedAt(now);
            user.setFailedLoginAttempts(1);
        } else {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);
            if (attempts >= MAX_FAILED_LOGIN_ATTEMPTS) {
                user.setLockedUntil(now.plus(LOCKOUT_DURATION));
            }
        }
        userRepository.saveAndFlush(user);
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
