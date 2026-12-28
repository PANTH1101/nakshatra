package com.nakshatra.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.entity.UserVerificationToken;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.common.exception.InvalidRequestException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class EmailVerificationServiceTest {

    private UserRepository userRepository;
    private UserVerificationTokenRepository verificationTokenRepository;
    private EmailService emailService;
    private EmailVerificationService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        verificationTokenRepository = mock(UserVerificationTokenRepository.class);
        emailService = mock(EmailService.class);
        service = new EmailVerificationService(userRepository, verificationTokenRepository, emailService);
    }

    @Test
    void verifiesValidUnusedUnexpiredTokenAndActivatesUser() {
        User user = pendingUser();
        String rawToken = "valid-raw-token";
        UserVerificationToken token = new UserVerificationToken(
                user, EmailVerificationService.sha256Hex(rawToken), Instant.now().plus(Duration.ofHours(24)));

        when(verificationTokenRepository.findUserIdByTokenHash(token.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(userRepository.findByIdForUpdate(user.getId()))
                .thenReturn(Optional.of(user));
        when(verificationTokenRepository.findByTokenHash(token.getTokenHash()))
                .thenReturn(Optional.of(token));

        service.verifyEmail(rawToken);

        assertThat(token.getUsedAt()).isNotNull();
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getEmailVerifiedAt()).isNotNull();
        verify(verificationTokenRepository).saveAndFlush(token);
        verify(userRepository).saveAndFlush(user);
    }

    @Test
    void rejectsUnknownExpiredAndUsedTokens() {
        when(verificationTokenRepository.findUserIdByTokenHash(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.verifyEmail("unknown-token"))
                .isInstanceOf(InvalidRequestException.class);

        User user = pendingUser();
        String rawExpired = "expired-token";
        UserVerificationToken expired = new UserVerificationToken(
                user, EmailVerificationService.sha256Hex(rawExpired), Instant.now().minusSeconds(60));
        when(verificationTokenRepository.findUserIdByTokenHash(expired.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(userRepository.findByIdForUpdate(user.getId()))
                .thenReturn(Optional.of(user));
        when(verificationTokenRepository.findByTokenHash(expired.getTokenHash()))
                .thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.verifyEmail(rawExpired))
                .isInstanceOf(InvalidRequestException.class);

        String rawUsed = "used-token";
        UserVerificationToken used = new UserVerificationToken(
                user, EmailVerificationService.sha256Hex(rawUsed), Instant.now().plus(Duration.ofHours(10)));
        used.setUsedAt(Instant.now().minusSeconds(30));
        when(verificationTokenRepository.findUserIdByTokenHash(used.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(verificationTokenRepository.findByTokenHash(used.getTokenHash()))
                .thenReturn(Optional.of(used));
        assertThatThrownBy(() -> service.verifyEmail(rawUsed))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void resendInvalidatesPreviousTokensAndCreatesNewHashed24HourToken() {
        User user = pendingUser();
        UserVerificationToken oldToken = new UserVerificationToken(
                user, "old-hash", Instant.now().plus(Duration.ofHours(12)));

        when(userRepository.findByEmailIgnoreCaseForUpdate("pending@example.com"))
                .thenReturn(Optional.of(user));
        when(verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId()))
                .thenReturn(List.of(oldToken));

        service.resendVerification("  PENDING@Example.COM ");

        assertThat(oldToken.getUsedAt()).isNotNull();
        verify(verificationTokenRepository).saveAllAndFlush(List.of(oldToken));

        ArgumentCaptor<String> rawTokenCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendVerificationEmail(eq("pending@example.com"), rawTokenCaptor.capture());
        String newRawToken = rawTokenCaptor.getValue();

        ArgumentCaptor<UserVerificationToken> newTokenCaptor = ArgumentCaptor.forClass(UserVerificationToken.class);
        verify(verificationTokenRepository).saveAndFlush(newTokenCaptor.capture());
        assertThat(newTokenCaptor.getValue().getTokenHash()).startsWith("otp:");
        assertThat(org.springframework.security.crypto.bcrypt.BCrypt.checkpw(newRawToken,
                newTokenCaptor.getValue().getTokenHash().substring(4))).isTrue();
    }

    @Test
    void resendIsSilentNoOpForUnknownOrAlreadyActiveUsers() {
        when(userRepository.findByEmailIgnoreCaseForUpdate("missing@example.com"))
                .thenReturn(Optional.empty());
        service.resendVerification("missing@example.com");

        User active = pendingUser();
        active.setStatus(UserStatus.ACTIVE);
        when(userRepository.findByEmailIgnoreCaseForUpdate("active@example.com"))
                .thenReturn(Optional.of(active));
        service.resendVerification("active@example.com");

        verify(emailService, never()).sendVerificationEmail(any(), any());
        verify(verificationTokenRepository, never()).saveAndFlush(any());
    }

    private static User pendingUser() {
        User user = new User("pending@example.com", "hash", UserStatus.PENDING_VERIFICATION);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.addRole(Role.APPLICANT);
        return user;
    }
}
