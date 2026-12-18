package com.nakshatra.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.nakshatra.auth.entity.PasswordResetToken;
import com.nakshatra.auth.entity.RefreshToken;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.entity.UserVerificationToken;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest
@Transactional
class AuthPersistenceIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("nakshatra_test")
            .withUsername("nakshatra")
            .withPassword("test-password");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserVerificationTokenRepository userVerificationTokenRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void flywayAppliesV2SchemaAndHibernateValidates() {
        Integer v2Count = jdbcTemplate.queryForObject(
                "select count(*) from flyway_schema_history where version = '2' and success",
                Integer.class);
        assertThat(v2Count).isEqualTo(1);
    }

    @Test
    void userPersistsWithUuidStringEnumsAndUniqueRoles() {
        User user = new User("candidate@example.com", "hashed-pw", UserStatus.ACTIVE);
        user.addRole(Role.APPLICANT);
        user.addRole(Role.RECRUITER);

        User saved = userRepository.saveAndFlush(user);

        assertThat(saved.getId()).isNotNull();
        assertThat(userRepository.findById(saved.getId())).contains(saved);
        assertThat(userRepository.findByEmailIgnoreCase("CANDIDATE@EXAMPLE.COM")).contains(saved);
        assertThat(userRepository.existsByEmailIgnoreCase("candidate@example.com")).isTrue();
        assertThat(userRepository.existsByEmailIgnoreCase("missing@example.com")).isFalse();

        String storedStatus = jdbcTemplate.queryForObject(
                "select status from app.users where id = ?",
                String.class,
                saved.getId());
        assertThat(storedStatus).isEqualTo("ACTIVE");

        List<String> storedRoles = jdbcTemplate.queryForList(
                "select role from app.user_roles where user_id = ? order by role",
                String.class,
                saved.getId());
        assertThat(storedRoles).containsExactly("APPLICANT", "RECRUITER");
    }

    @Test
    void refreshTokenQueriesByHashFamilyAndUser() {
        User user = userRepository.saveAndFlush(new User("refresh@example.com", "hash", UserStatus.ACTIVE));
        UUID familyId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(3600);

        RefreshToken activeToken = new RefreshToken(user, "refresh-hash-active", familyId, expiresAt);
        RefreshToken revokedToken = new RefreshToken(user, "refresh-hash-revoked", familyId, expiresAt);
        revokedToken.setRevokedAt(Instant.now());

        refreshTokenRepository.saveAndFlush(activeToken);
        refreshTokenRepository.saveAndFlush(revokedToken);

        assertThat(refreshTokenRepository.findByTokenHash("refresh-hash-active")).contains(activeToken);
        assertThat(refreshTokenRepository.findAllByFamilyIdAndRevokedAtIsNull(familyId))
                .containsExactly(activeToken);
        assertThat(refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(user.getId()))
                .containsExactly(activeToken);
    }

    @Test
    void verificationAndResetTokenQueriesFindByHashAndUnusedByUser() {
        User user = userRepository.saveAndFlush(new User("tokens@example.com", "hash", UserStatus.PENDING_VERIFICATION));
        Instant expiresAt = Instant.now().plusSeconds(3600);

        UserVerificationToken unusedVerification = new UserVerificationToken(user, "verify-hash-1", expiresAt);
        UserVerificationToken usedVerification = new UserVerificationToken(user, "verify-hash-2", expiresAt);
        usedVerification.setUsedAt(Instant.now());
        userVerificationTokenRepository.saveAndFlush(unusedVerification);
        userVerificationTokenRepository.saveAndFlush(usedVerification);

        PasswordResetToken unusedReset = new PasswordResetToken(user, "reset-hash-1", expiresAt);
        PasswordResetToken usedReset = new PasswordResetToken(user, "reset-hash-2", expiresAt);
        usedReset.setUsedAt(Instant.now());
        passwordResetTokenRepository.saveAndFlush(unusedReset);
        passwordResetTokenRepository.saveAndFlush(usedReset);

        assertThat(userVerificationTokenRepository.findByTokenHash("verify-hash-1")).contains(unusedVerification);
        assertThat(userVerificationTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId()))
                .containsExactly(unusedVerification);

        assertThat(passwordResetTokenRepository.findByTokenHash("reset-hash-1")).contains(unusedReset);
        assertThat(passwordResetTokenRepository.findAllByUserIdAndUsedAtIsNull(user.getId()))
                .containsExactly(unusedReset);
    }
}
