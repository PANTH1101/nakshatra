package com.nakshatra.auth.bootstrap;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One-time startup runner that provisions the initial {@code ADMIN} account when
 * {@code app.bootstrap.admin.enabled=true} and no admin exists in the database.
 */
@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MIN_PASSWORD_BYTES = 8;
    private static final int MAX_BCRYPT_BYTES = 72;
    private static final long ADMIN_BOOTSTRAP_LOCK_KEY = 210_202_601L;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionOperations writeTransaction;
    private final TransactionOperations readTransaction;
    private final boolean enabled;
    private final String adminEmail;
    private final String adminPassword;

    @Autowired
    public AdminBootstrapRunner(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            @Value("${app.bootstrap.admin.enabled:false}") boolean enabled,
            @Value("${app.bootstrap.admin.email:}") String adminEmail,
            @Value("${app.bootstrap.admin.password:}") String adminPassword) {
        this(
                userRepository,
                passwordEncoder,
                jdbcTemplate,
                createWriteTransaction(transactionManager),
                createReadTransaction(transactionManager),
                enabled,
                adminEmail,
                adminPassword);
    }

    AdminBootstrapRunner(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JdbcTemplate jdbcTemplate,
            TransactionOperations writeTransaction,
            TransactionOperations readTransaction,
            boolean enabled,
            String adminEmail,
            String adminPassword) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.jdbcTemplate = jdbcTemplate;
        this.writeTransaction = Objects.requireNonNull(writeTransaction, "writeTransaction must not be null");
        this.readTransaction = Objects.requireNonNull(readTransaction, "readTransaction must not be null");
        this.enabled = enabled;
        this.adminEmail = adminEmail != null ? adminEmail.trim() : "";
        this.adminPassword = adminPassword != null ? adminPassword : "";
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }

        Boolean alreadyExists = readTransaction.execute(status -> userRepository.existsByRole(Role.ADMIN));
        if (Boolean.TRUE.equals(alreadyExists)) {
            log.debug("Admin bootstrap skipped because an ADMIN account already exists");
            return;
        }

        validateConfiguration();
        String normalizedEmail = adminEmail.toLowerCase(Locale.ROOT);

        try {
            writeTransaction.executeWithoutResult(status -> {
                acquireBootstrapLock();
                if (userRepository.existsByRole(Role.ADMIN)) {
                    log.debug("Admin bootstrap skipped inside lock because an ADMIN account already exists");
                    return;
                }
                if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
                    throw new IllegalStateException(
                            "Bootstrap admin email is already registered to a non-admin account");
                }

                var admin = new User(normalizedEmail, passwordEncoder.encode(adminPassword), UserStatus.ACTIVE);
                admin.setEmailVerifiedAt(Instant.now());
                admin.addRole(Role.ADMIN);
                userRepository.saveAndFlush(admin);
                log.warn("Bootstrap created initial ADMIN account for {}", normalizedEmail);
            });
        } catch (DataIntegrityViolationException exception) {
            Boolean adminExists = readTransaction.execute(status -> userRepository.existsByRole(Role.ADMIN));
            if (Boolean.TRUE.equals(adminExists)) {
                log.debug("Admin bootstrap concurrent no-op: an ADMIN account now exists");
                return;
            }
            throw new IllegalStateException("Failed to bootstrap initial ADMIN account", exception);
        }
    }

    private void acquireBootstrapLock() {
        if (jdbcTemplate != null) {
            jdbcTemplate.query(
                    "SELECT pg_advisory_xact_lock(?)",
                    ps -> ps.setLong(1, ADMIN_BOOTSTRAP_LOCK_KEY),
                    rs -> null);
        }
    }

    private static TransactionOperations createWriteTransaction(PlatformTransactionManager transactionManager) {
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        var template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private static TransactionOperations createReadTransaction(PlatformTransactionManager transactionManager) {
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        var template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(true);
        return template;
    }

    private void validateConfiguration() {
        if (adminEmail.isBlank() || !EMAIL_PATTERN.matcher(adminEmail).matches()) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_EMAIL must be a valid email when bootstrap is enabled");
        }
        if (adminPassword.isBlank()) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_PASSWORD must be provided when bootstrap is enabled");
        }
        int utf8Bytes = adminPassword.getBytes(StandardCharsets.UTF_8).length;
        if (utf8Bytes < MIN_PASSWORD_BYTES || utf8Bytes > MAX_BCRYPT_BYTES) {
            throw new IllegalStateException(
                    "BOOTSTRAP_ADMIN_PASSWORD must be between 8 and 72 UTF-8 bytes");
        }
    }
}
