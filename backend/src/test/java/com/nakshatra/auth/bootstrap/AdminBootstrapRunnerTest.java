package com.nakshatra.auth.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(OutputCaptureExtension.class)
class AdminBootstrapRunnerTest {

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordEncoder = new BCryptPasswordEncoder(12);
    }

    @Test
    void createsActiveVerifiedAdminWhenNoneExistsAndNeverLogsPassword(CapturedOutput output) {
        when(userRepository.existsByRole(Role.ADMIN)).thenReturn(false);
        when(userRepository.existsByEmailIgnoreCase("admin@nakshatra.local")).thenReturn(false);

        var runner = new AdminBootstrapRunner(
                userRepository,
                passwordEncoder,
                null,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                true,
                "  Admin@Nakshatra.LOCAL ",
                "S3cur3AdminP@ss!");
        runner.run(null);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getEmail()).isEqualTo("admin@nakshatra.local");
        assertThat(saved.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(saved.getEmailVerifiedAt()).isNotNull();
        assertThat(saved.getRoles()).containsExactly(Role.ADMIN);
        assertThat(passwordEncoder.matches("S3cur3AdminP@ss!", saved.getPasswordHash())).isTrue();

        assertThat(output.getAll()).contains("WARN", "admin@nakshatra.local");
        assertThat(output.getAll()).doesNotContain("S3cur3AdminP@ss!");
        assertThat(output.getAll()).doesNotContain(saved.getPasswordHash());
    }

    @Test
    void skipsWhenAdminAlreadyExistsOrDisabled() {
        when(userRepository.existsByRole(Role.ADMIN)).thenReturn(true);

        var enabledRunner = new AdminBootstrapRunner(
                userRepository,
                passwordEncoder,
                null,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                true,
                "admin@nakshatra.local",
                "S3cur3AdminP@ss!");
        enabledRunner.run(null);

        var disabledRunner = new AdminBootstrapRunner(
                userRepository,
                passwordEncoder,
                null,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                false,
                "",
                "");
        disabledRunner.run(null);

        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void failsSafelyWhenEnabledWithMissingCredentials() {
        when(userRepository.existsByRole(Role.ADMIN)).thenReturn(false);

        var missingPassword = new AdminBootstrapRunner(
                userRepository,
                passwordEncoder,
                null,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                true,
                "admin@nakshatra.local",
                "");
        assertThatThrownBy(() -> missingPassword.run(null))
                .isInstanceOf(IllegalStateException.class);

        var missingEmail = new AdminBootstrapRunner(
                userRepository,
                passwordEncoder,
                null,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                true,
                "",
                "S3cur3AdminP@ss!");
        assertThatThrownBy(() -> missingEmail.run(null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void handlesConcurrentBootstrapGracefullyWhenAdminNowExists() {
        when(userRepository.existsByRole(Role.ADMIN)).thenReturn(false, true);
        when(userRepository.existsByEmailIgnoreCase("admin@nakshatra.local")).thenReturn(false);
        when(userRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        var runner = new AdminBootstrapRunner(
                userRepository,
                passwordEncoder,
                null,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                true,
                "admin@nakshatra.local",
                "S3cur3AdminP@ss!");
        runner.run(null);
    }
}
