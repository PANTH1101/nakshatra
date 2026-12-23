package com.nakshatra.auth.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "app.bootstrap.admin.enabled=true",
            "app.bootstrap.admin.email=SuperAdmin@Nakshatra.Local",
            "app.bootstrap.admin.password=B00tstrapAdm!n123"
        })
class AdminBootstrapIntegrationTest {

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
    private AdminBootstrapRunner adminBootstrapRunner;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestRestTemplate restTemplate;

    @org.junit.jupiter.api.BeforeEach
    void configureBrowserHeaders() {
        com.nakshatra.auth.SessionTestClient.configure(restTemplate);
    }

    @Autowired
    private PlatformTransactionManager transactionManager;

    @LocalServerPort
    private int port;

    @Test
    @Order(1)
    void bootstrapsAdminIdempotentlyAllowsAdminLoginAndBlocksPublicAdminRegistration() {
        User admin = userRepository.findByEmailIgnoreCase("superadmin@nakshatra.local").orElseThrow();
        assertThat(admin.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(admin.getEmailVerifiedAt()).isNotNull();
        assertThat(passwordEncoder.matches("B00tstrapAdm!n123", admin.getPasswordHash())).isTrue();

        List<String> roles = jdbcTemplate.queryForList(
                "select role from app.user_roles where user_id = ?", String.class, admin.getId());
        assertThat(roles).containsExactly("ADMIN");

        // Repeated run is a strict no-op
        String originalHash = admin.getPasswordHash();
        adminBootstrapRunner.run(null);
        assertThat(userRepository.findByEmailIgnoreCase("superadmin@nakshatra.local").orElseThrow().getPasswordHash())
                .isEqualTo(originalHash);

        // Bootstrapped admin can log in
        ResponseEntity<String> loginResponse = restTemplate.postForEntity(
                "http://localhost:" + port + "/api/v1/auth/login",
                new LoginRequest("superadmin@nakshatra.local", "B00tstrapAdm!n123"),
                String.class);
        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loginResponse.getBody()).contains("userId").doesNotContain("accessToken");

        // Public ADMIN registration remains prohibited
        ResponseEntity<String> publicAdminRegister = restTemplate.postForEntity(
                "http://localhost:" + port + "/api/v1/auth/register",
                new RegisterRequest("rogue-admin@example.com", "S3cur3P@ss!", Role.ADMIN),
                String.class);
        assertThat(publicAdminRegister.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @Order(2)
    void concurrentBootstrapWithDifferentEmailsCreatesAtMostOneAdminInPostgres() throws Exception {
        // Clear existing users so both runners race on an empty database
        jdbcTemplate.update("DELETE FROM app.user_roles");
        jdbcTemplate.update("DELETE FROM app.users");

        var runnerA = new AdminBootstrapRunner(
                userRepository, passwordEncoder, jdbcTemplate, transactionManager,
                true, "concurrent-a@nakshatra.local", "B00tstrapAdm!n123");
        var runnerB = new AdminBootstrapRunner(
                userRepository, passwordEncoder, jdbcTemplate, transactionManager,
                true, "concurrent-b@nakshatra.local", "B00tstrapAdm!n456");

        runConcurrently(runnerA, runnerB);

        Integer adminCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM app.user_roles WHERE role = 'ADMIN'", Integer.class);
        assertThat(adminCount).isEqualTo(1);

        // Re-running with same or different email preserves the existing admin
        String winningHash = jdbcTemplate.queryForObject(
                "SELECT u.password_hash FROM app.users u JOIN app.user_roles r ON u.id = r.user_id WHERE r.role = 'ADMIN'",
                String.class);
        runnerA.run(null);
        runnerB.run(null);
        String hashAfter = jdbcTemplate.queryForObject(
                "SELECT u.password_hash FROM app.users u JOIN app.user_roles r ON u.id = r.user_id WHERE r.role = 'ADMIN'",
                String.class);
        assertThat(hashAfter).isEqualTo(winningHash);
    }

    @Test
    @Order(3)
    void concurrentBootstrapWithSameEmailCreatesExactlyOneAdminInPostgres() throws Exception {
        jdbcTemplate.update("DELETE FROM app.user_roles");
        jdbcTemplate.update("DELETE FROM app.users");

        var runnerA = new AdminBootstrapRunner(
                userRepository, passwordEncoder, jdbcTemplate, transactionManager,
                true, "same-admin@nakshatra.local", "B00tstrapAdm!n123");
        var runnerB = new AdminBootstrapRunner(
                userRepository, passwordEncoder, jdbcTemplate, transactionManager,
                true, "same-admin@nakshatra.local", "B00tstrapAdm!n123");

        runConcurrently(runnerA, runnerB);

        Integer adminCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM app.user_roles WHERE role = 'ADMIN'", Integer.class);
        assertThat(adminCount).isEqualTo(1);
    }

    private static void runConcurrently(AdminBootstrapRunner first, AdminBootstrapRunner second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<?> f1 = executor.submit(() -> {
                ready.countDown();
                start.await();
                first.run(null);
                return null;
            });
            Future<?> f2 = executor.submit(() -> {
                ready.countDown();
                start.await();
                second.run(null);
                return null;
            });
            ready.await();
            start.countDown();
            f1.get();
            f2.get();
        } finally {
            executor.shutdownNow();
        }
    }
}
