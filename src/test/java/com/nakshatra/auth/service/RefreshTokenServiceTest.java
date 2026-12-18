package com.nakshatra.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nakshatra.auth.entity.RefreshToken;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.RefreshTokenRepository;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.common.exception.UnauthorizedException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class RefreshTokenServiceTest {

    private static final String TEST_JWT_SECRET =
            "dGVzdC1qd3Qtc2VjcmV0LWtleS1mb3ItbmFrc2hhdHJhLWludGVncmF0aW9uLXRlc3RzLTI1Ng==";

    private RefreshTokenRepository refreshTokenRepository;
    private UserRepository userRepository;
    private JwtService jwtService;
    private RefreshTokenService refreshTokenService;

    @BeforeEach
    void setUp() {
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        userRepository = mock(UserRepository.class);
        jwtService = new JwtService(TEST_JWT_SECRET, 600);
        refreshTokenService = new RefreshTokenService(refreshTokenRepository, userRepository, jwtService, 7);

        when(refreshTokenRepository.saveAndFlush(any(RefreshToken.class))).thenAnswer(invocation -> {
            RefreshToken token = invocation.getArgument(0);
            if (token.getId() == null) {
                ReflectionTestUtils.setField(token, "id", UUID.randomUUID());
            }
            return token;
        });
    }

    @Test
    void issuesHashedSevenDayRefreshTokenWithNewFamilyId() {
        User user = activeUser();

        Instant before = Instant.now();
        String rawToken = refreshTokenService.issueForLogin(user);
        Instant after = Instant.now();

        assertThat(rawToken).isNotBlank();
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).saveAndFlush(captor.capture());

        RefreshToken saved = captor.getValue();
        assertThat(saved.getTokenHash()).isEqualTo(RefreshTokenService.sha256Hex(rawToken));
        assertThat(saved.getTokenHash()).isNotEqualTo(rawToken);
        assertThat(saved.getFamilyId()).isNotNull();
        assertThat(saved.getExpiresAt())
                .isAfterOrEqualTo(before.plus(Duration.ofDays(7)))
                .isBeforeOrEqualTo(after.plus(Duration.ofDays(7)));
    }

    @Test
    void rotatesValidTokenPreservingFamilyAndLinkingReplacement() {
        User user = activeUser();
        UUID familyId = UUID.randomUUID();
        String rawToken = "raw-valid-token";
        RefreshToken existing = new RefreshToken(
                user, RefreshTokenService.sha256Hex(rawToken), familyId, Instant.now().plus(Duration.ofDays(7)));
        ReflectionTestUtils.setField(existing, "id", UUID.randomUUID());

        when(refreshTokenRepository.findUserIdByTokenHash(existing.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(userRepository.findByIdForUpdate(user.getId()))
                .thenReturn(Optional.of(user));
        when(refreshTokenRepository.findByTokenHash(existing.getTokenHash()))
                .thenReturn(Optional.of(existing));

        RefreshTokenService.RotationResult result = refreshTokenService.rotate(rawToken);

        assertThat(result.loginResponse().accessToken()).isNotBlank();
        assertThat(result.loginResponse().expiresIn()).isEqualTo(600L);
        assertThat(result.rawRefreshToken()).isNotBlank().isNotEqualTo(rawToken);
        assertThat(existing.getRevokedAt()).isNotNull();
        assertThat(existing.getReplacedBy()).isNotNull();
        assertThat(existing.getReplacedBy().getFamilyId()).isEqualTo(familyId);
    }

    @Test
    void reuseDetectionRevokesEntireTokenFamily() {
        User user = activeUser();
        UUID familyId = UUID.randomUUID();
        String rawReused = "raw-reused-token";
        RefreshToken reused = new RefreshToken(
                user, RefreshTokenService.sha256Hex(rawReused), familyId, Instant.now().plus(Duration.ofDays(7)));
        reused.setRevokedAt(Instant.now().minusSeconds(30));
        RefreshToken successor = new RefreshToken(
                user, "successor-hash", familyId, Instant.now().plus(Duration.ofDays(7)));
        reused.setReplacedBy(successor);

        when(refreshTokenRepository.findUserIdByTokenHash(reused.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(userRepository.findByIdForUpdate(user.getId()))
                .thenReturn(Optional.of(user));
        when(refreshTokenRepository.findByTokenHash(reused.getTokenHash()))
                .thenReturn(Optional.of(reused));
        when(refreshTokenRepository.findAllByFamilyIdAndRevokedAtIsNull(familyId))
                .thenReturn(List.of(successor));

        assertThatThrownBy(() -> refreshTokenService.rotate(rawReused))
                .isInstanceOf(UnauthorizedException.class);

        assertThat(successor.getRevokedAt()).isNotNull();
        verify(refreshTokenRepository).saveAllAndFlush(List.of(successor));
    }

    @Test
    void rejectsExpiredToken() {
        User user = activeUser();
        String rawExpired = "raw-expired-token";
        RefreshToken expired = new RefreshToken(
                user, RefreshTokenService.sha256Hex(rawExpired), UUID.randomUUID(), Instant.now().minusSeconds(5));

        when(refreshTokenRepository.findUserIdByTokenHash(expired.getTokenHash()))
                .thenReturn(Optional.of(user.getId()));
        when(userRepository.findByIdForUpdate(user.getId()))
                .thenReturn(Optional.of(user));
        when(refreshTokenRepository.findByTokenHash(expired.getTokenHash()))
                .thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> refreshTokenService.rotate(rawExpired))
                .isInstanceOf(UnauthorizedException.class);

        assertThat(expired.getRevokedAt()).isNotNull();
    }

    @Test
    void rejectsSuspendedUser() {
        User suspended = activeUser();
        suspended.setStatus(UserStatus.SUSPENDED);
        UUID familyId = UUID.randomUUID();
        String rawToken = "raw-suspended-token";
        RefreshToken token = new RefreshToken(
                suspended, RefreshTokenService.sha256Hex(rawToken), familyId, Instant.now().plus(Duration.ofDays(7)));

        when(refreshTokenRepository.findUserIdByTokenHash(token.getTokenHash()))
                .thenReturn(Optional.of(suspended.getId()));
        when(userRepository.findByIdForUpdate(suspended.getId()))
                .thenReturn(Optional.of(suspended));
        when(refreshTokenRepository.findByTokenHash(token.getTokenHash()))
                .thenReturn(Optional.of(token));
        when(refreshTokenRepository.findAllByFamilyIdAndRevokedAtIsNull(familyId))
                .thenReturn(List.of(token));

        assertThatThrownBy(() -> refreshTokenService.rotate(rawToken))
                .isInstanceOf(UnauthorizedException.class);

        assertThat(token.getRevokedAt()).isNotNull();
    }

    private static User activeUser() {
        User user = new User("user@example.com", "hash", UserStatus.ACTIVE);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.setEmailVerifiedAt(Instant.now());
        user.addRole(Role.APPLICANT);
        return user;
    }
}
