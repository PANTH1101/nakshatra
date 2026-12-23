package com.nakshatra.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.dto.RegisterResponse;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.entity.UserVerificationToken;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

class UserServiceTest {

    private static final String TEST_JWT_SECRET =
            "dGVzdC1qd3Qtc2VjcmV0LWtleS1mb3ItbmFrc2hhdHJhLWludGVncmF0aW9uLXRlc3RzLTI1Ng==";

    private UserRepository userRepository;
    private UserVerificationTokenRepository verificationTokenRepository;
    private PasswordEncoder passwordEncoder;
    private EmailService emailService;
    private EmailVerificationService emailVerificationService;
    private JwtService jwtService;
    private RefreshTokenService refreshTokenService;
    private UserService userService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        verificationTokenRepository = mock(UserVerificationTokenRepository.class);
        passwordEncoder = new BCryptPasswordEncoder(12);
        emailService = mock(EmailService.class);
        emailVerificationService = new EmailVerificationService(
                userRepository, verificationTokenRepository, emailService);
        jwtService = new JwtService(TEST_JWT_SECRET, 600);
        refreshTokenService = mock(RefreshTokenService.class);
        userService = new UserService(
                userRepository,
                passwordEncoder,
                emailVerificationService,
                jwtService,
                refreshTokenService);

        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
            return user;
        });
    }

    @Test
    void registersApplicantWithNormalizedEmailBcryptHashAnd24HourVerificationToken() {
        var request = new RegisterRequest("  Applicant@Example.COM ", "S3cur3P@ss!", Role.APPLICANT);
        when(userRepository.existsByEmailIgnoreCase("applicant@example.com")).thenReturn(false);

        Instant before = Instant.now();
        RegisterResponse response = userService.register(request);
        Instant after = Instant.now();

        assertThat(response.userId()).isNotNull();
        assertThat(response.email()).isEqualTo("applicant@example.com");
        assertThat(response.role()).isEqualTo(Role.APPLICANT);
        assertThat(response.status()).isEqualTo(UserStatus.PENDING_VERIFICATION);

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(userCaptor.capture());
        User savedUser = userCaptor.getValue();
        assertThat(savedUser.getPasswordHash()).startsWith("$2a$12$");
        assertThat(passwordEncoder.matches("S3cur3P@ss!", savedUser.getPasswordHash())).isTrue();
        assertThat(savedUser.getRoles()).containsExactly(Role.APPLICANT);
        assertThat(savedUser.getStatus()).isEqualTo(UserStatus.PENDING_VERIFICATION);

        ArgumentCaptor<String> rawTokenCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendVerificationEmail(eq("applicant@example.com"), rawTokenCaptor.capture());
        String rawToken = rawTokenCaptor.getValue();
        assertThat(rawToken).isNotBlank();

        ArgumentCaptor<UserVerificationToken> tokenCaptor = ArgumentCaptor.forClass(UserVerificationToken.class);
        verify(verificationTokenRepository).saveAndFlush(tokenCaptor.capture());
        UserVerificationToken savedToken = tokenCaptor.getValue();
        assertThat(savedToken.getTokenHash()).isEqualTo(EmailVerificationService.sha256Hex(rawToken));
        assertThat(savedToken.getTokenHash()).isNotEqualTo(rawToken);
        assertThat(savedToken.getExpiresAt())
                .isAfterOrEqualTo(before.plus(Duration.ofHours(24)))
                .isBeforeOrEqualTo(after.plus(Duration.ofHours(24)));
    }

    @Test
    void registersRecruiterSuccessfully() {
        var request = new RegisterRequest("recruiter@example.com", "S3cur3P@ss!", Role.RECRUITER);
        when(userRepository.existsByEmailIgnoreCase("recruiter@example.com")).thenReturn(false);

        RegisterResponse response = userService.register(request);

        assertThat(response.role()).isEqualTo(Role.RECRUITER);
        assertThat(response.status()).isEqualTo(UserStatus.PENDING_VERIFICATION);
    }

    @Test
    void rejectsAdminRegistration() {
        var request = new RegisterRequest("admin@example.com", "S3cur3P@ss!", Role.ADMIN);

        assertThatThrownBy(() -> userService.register(request))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("ADMIN");

        verify(userRepository, never()).saveAndFlush(any());
        verify(verificationTokenRepository, never()).saveAndFlush(any());
        verify(emailService, never()).sendVerificationEmail(any(), any());
    }

    @Test
    void rejectsDuplicateEmailCaseInsensitively() {
        var request = new RegisterRequest("Existing@Example.COM", "S3cur3P@ss!", Role.APPLICANT);
        when(userRepository.existsByEmailIgnoreCase("existing@example.com")).thenReturn(true);

        assertThatThrownBy(() -> userService.register(request))
                .isInstanceOf(InvalidRequestException.class);

        verify(userRepository, never()).saveAndFlush(any());
        verify(verificationTokenRepository, never()).saveAndFlush(any());
        verify(emailService, never()).sendVerificationEmail(any(), any());
    }

    @Test
    void translatesConcurrentUniqueConstraintViolationToInvalidRequestException() {
        var request = new RegisterRequest("race@example.com", "S3cur3P@ss!", Role.APPLICANT);
        when(userRepository.existsByEmailIgnoreCase("race@example.com")).thenReturn(false);
        when(userRepository.saveAndFlush(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("idx_users_email_lower"));

        assertThatThrownBy(() -> userService.register(request))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessage("An account with this email already exists");

        verify(verificationTokenRepository, never()).saveAndFlush(any());
        verify(emailService, never()).sendVerificationEmail(any(), any());
    }
}
