package com.nakshatra.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nakshatra.auth.entity.PasswordResetToken;
import com.nakshatra.auth.entity.RefreshToken;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.PasswordResetTokenRepository;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

class PasswordResetServiceTest {

    private UserRepository userRepository;
    private PasswordResetTokenRepository passwordResetTokenRepository;
    private RefreshTokenRepository refreshTokenRepository;
    private PasswordEncoder passwordEncoder;
    private EmailService emailService;
    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordResetTokenRepository = mock(PasswordResetTokenRepository.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        passwordEncoder = new BCryptPasswordEncoder(12);
        emailService = mock(EmailService.class);
        service = new PasswordResetService(
                userRepository,
                passwordResetTokenRepository,
                refreshTokenRepository,
                passwordEncoder,
                emailService);
    }

    @Test
    void requestPasswordResetCreatesThirtyMinuteHashedTokenAndSupersedesPriorTokens() {
        User user = activeUser();
        PasswordResetToken oldToken = new PasswordResetToken(
                user, "old-reset-hash", Instant.now().plus(Duration.ofMinutes(15)));

        when(userRepository.findByEmailIgnoreCaseForUpdate("active@example.com"))
                .thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId()))
                .thenReturn(List.of(oldToken));

        Instant before = Instant.now();
        service.requestPasswordReset("  ACTIVE@Example.COM ");
        Instant after = Instant.now();

        assertThat(oldToken.getUsedAt()).isNotNull();
        verify(passwordResetTokenRepository).saveAllAndFlush(List.of(oldToken));

        ArgumentCaptor<String> rawCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendPasswordResetEmail(eq("active@example.com"), rawCaptor.capture());
        String rawToken = rawCaptor.getValue();

        ArgumentCaptor<PasswordResetToken> tokenCaptor = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(passwordResetTokenRepository).saveAndFlush(tokenCaptor.capture());
        PasswordResetToken saved = tokenCaptor.getValue();
        assertThat(saved.getTokenHash()).isEqualTo(TokenCodec.sha256Hex(rawToken));
        assertThat(saved.getExpiresAt())
                .isAfterOrEqualTo(before.plus(Duration.ofMinutes(30)))
                .isBeforeOrEqualTo(after.plus(Duration.ofMinutes(30)));
    }

    @Test
    void requestPasswordResetIsSilentNoOpForUnknownUnverifiedAndSuspendedUsers() {
        when(userRepository.findByEmailIgnoreCaseForUpdate("missing@example.com"))
                .thenReturn(Optional.empty());
        service.requestPasswordReset("missing@example.com");

        User unverified = activeUser();
        unverified.setStatus(UserStatus.PENDING_VERIFICATION);
        unverified.setEmailVerifiedAt(null);
        when(userRepository.findByEmailIgnoreCaseForUpdate("pending@example.com"))
                .thenReturn(Optional.of(unverified));
        service.requestPasswordReset("pending@example.com");

        User suspended = activeUser();
        suspended.setStatus(UserStatus.SUSPENDED);
        when(userRepository.findByEmailIgnoreCaseForUpdate("suspended@example.com"))
                .thenReturn(Optional.of(suspended));
        service.requestPasswordReset("suspended@example.com");

        verify(emailService, never()).sendPasswordResetEmail(any(), any());
        verify(passwordResetTokenRepository, never()).saveAndFlush(any());
    }

    @Test
    void resetPasswordUpdatesBcryptHashMarksTokensUsedAndRevokesRefreshTokens() {
        User user = activeUser();
        String rawToken = "valid-reset-token";
        String tokenHash = TokenCodec.sha256Hex(rawToken);
        PasswordResetToken token = new PasswordResetToken(
                user, tokenHash, Instant.now().plus(Duration.ofMinutes(30)));
        RefreshToken activeRefresh = new RefreshToken(
                user, "refresh-hash", UUID.randomUUID(), Instant.now().plus(Duration.ofDays(7)));

        when(passwordResetTokenRepository.findUserIdByTokenHash(tokenHash))
                .thenReturn(Optional.of(user.getId()));
        when(userRepository.findByIdForUpdate(user.getId()))
                .thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByTokenHash(tokenHash))
                .thenReturn(Optional.of(token));
        when(passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId()))
                .thenReturn(List.of());
        when(refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(user.getId()))
                .thenReturn(List.of(activeRefresh));

        service.resetPassword(rawToken, "N3wS3cur3P@ss!");

        assertThat(passwordEncoder.matches("N3wS3cur3P@ss!", user.getPasswordHash())).isTrue();
        assertThat(token.getUsedAt()).isNotNull();
        assertThat(user.getSessionVersion()).isEqualTo(1L);
        assertThat(activeRefresh.getRevokedAt()).isNotNull();
        verify(userRepository).saveAndFlush(user);
        verify(refreshTokenRepository).saveAllAndFlush(List.of(activeRefresh));
    }

    @Test
    void resetPasswordRejectsUnknownExpiredAndUsedTokens() {
        when(passwordResetTokenRepository.findUserIdByTokenHash(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resetPassword("missing", "N3wS3cur3P@ss!"))
                .isInstanceOf(InvalidRequestException.class);

        User user = activeUser();
        String rawExpired = "expired-reset";
        PasswordResetToken expired = new PasswordResetToken(
                user, TokenCodec.sha256Hex(rawExpired), Instant.now().minusSeconds(60));
        when(passwordResetTokenRepository.findUserIdByTokenHash(expired.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(userRepository.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findByTokenHash(expired.getTokenHash()))
                .thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.resetPassword(rawExpired, "N3wS3cur3P@ss!"))
                .isInstanceOf(InvalidRequestException.class);

        String rawUsed = "used-reset";
        PasswordResetToken used = new PasswordResetToken(
                user, TokenCodec.sha256Hex(rawUsed), Instant.now().plus(Duration.ofMinutes(20)));
        used.setUsedAt(Instant.now().minusSeconds(10));
        when(passwordResetTokenRepository.findUserIdByTokenHash(used.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(passwordResetTokenRepository.findByTokenHash(used.getTokenHash()))
                .thenReturn(Optional.of(used));
        assertThatThrownBy(() -> service.resetPassword(rawUsed, "N3wS3cur3P@ss!"))
                .isInstanceOf(InvalidRequestException.class);
    }

    private static User activeUser() {
        User user = new User("active@example.com", "old-hash", UserStatus.ACTIVE);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.setEmailVerifiedAt(Instant.now());
        user.addRole(Role.APPLICANT);
        return user;
    }
}
