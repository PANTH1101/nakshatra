package com.nakshatra.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;

import com.nakshatra.auth.dto.RegisterRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.auth.repository.UserVerificationTokenRepository;
import com.nakshatra.auth.service.EmailService;
import com.nakshatra.auth.service.UserService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthRegistrationIntegrationTest {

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
    private TestRestTemplate restTemplate;

    @org.junit.jupiter.api.BeforeEach
    void configureBrowserHeaders() {
        com.nakshatra.auth.SessionTestClient.configure(restTemplate);
    }

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserVerificationTokenRepository verificationTokenRepository;

    @Autowired
    private UserService userService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private EmailService emailService;

    @LocalServerPort
    private int port;

    @BeforeEach
    void cleanDatabase() {
        doNothing().when(emailService).sendVerificationEmail(anyString(), anyString());
        verificationTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void registersApplicantEndToEnd() {
        var request = new RegisterRequest("Applicant.One@Example.COM", "S3cur3P@ss!", Role.APPLICANT);

        ResponseEntity<String> response = restTemplate.postForEntity(url("/api/v1/auth/register"), request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).contains(
                "\"success\":true",
                "\"email\":\"applicant.one@example.com\"",
                "\"role\":\"APPLICANT\"",
                "\"status\":\"PENDING_VERIFICATION\"");

        User savedUser = userRepository.findByEmailIgnoreCase("applicant.one@example.com").orElseThrow();
        assertThat(savedUser.getStatus()).isEqualTo(UserStatus.PENDING_VERIFICATION);
        assertThat(savedUser.getPasswordHash()).startsWith("$2a$12$");
        assertThat(passwordEncoder.matches("S3cur3P@ss!", savedUser.getPasswordHash())).isTrue();

        List<String> roles = jdbcTemplate.queryForList(
                "select role from app.user_roles where user_id = ?",
                String.class,
                savedUser.getId());
        assertThat(roles).containsExactly("APPLICANT");

        var tokens = verificationTokenRepository.findAllByUserIdAndUsedAtIsNull(savedUser.getId());
        assertThat(tokens).hasSize(1);
        assertThat(tokens.getFirst().getExpiresAt())
                .isAfter(Instant.now().plus(Duration.ofMinutes(9)))
                .isBeforeOrEqualTo(Instant.now().plus(Duration.ofMinutes(10)).plusSeconds(10));
    }

    @Test
    void registersRecruiterEndToEnd() {
        var request = new RegisterRequest("recruiter@example.com", "S3cur3P@ss!", Role.RECRUITER);

        ResponseEntity<String> response = restTemplate.postForEntity(url("/api/v1/auth/register"), request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).contains("\"role\":\"RECRUITER\"", "\"status\":\"PENDING_VERIFICATION\"");
    }

    @Test
    void rejectsDuplicateAndCaseInsensitiveDuplicateEmails() {
        var first = new RegisterRequest("dup@example.com", "S3cur3P@ss!", Role.APPLICANT);
        assertThat(restTemplate.postForEntity(url("/api/v1/auth/register"), first, String.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        var exactDup = new RegisterRequest("dup@example.com", "S3cur3P@ss!", Role.APPLICANT);
        ResponseEntity<String> exactResponse = restTemplate.postForEntity(
                url("/api/v1/auth/register"), exactDup, String.class);
        assertThat(exactResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(exactResponse.getBody()).contains("\"success\":false");

        var caseDup = new RegisterRequest("DUP@EXAMPLE.COM", "S3cur3P@ss!", Role.RECRUITER);
        ResponseEntity<String> caseResponse = restTemplate.postForEntity(
                url("/api/v1/auth/register"), caseDup, String.class);
        assertThat(caseResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(caseResponse.getBody()).contains("\"success\":false");
    }

    @Test
    void rejectsAdminRegistration() {
        var request = new RegisterRequest("admin@example.com", "S3cur3P@ss!", Role.ADMIN);

        ResponseEntity<String> response = restTemplate.postForEntity(url("/api/v1/auth/register"), request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("\"success\":false");
        assertThat(userRepository.existsByEmailIgnoreCase("admin@example.com")).isFalse();
    }

    @Test
    void rejectsInvalidEmailAndWeakPasswordWithValidationErrors() {
        var request = new RegisterRequest("not-an-email", "weak", Role.APPLICANT);

        ResponseEntity<String> response = restTemplate.postForEntity(url("/api/v1/auth/register"), request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("\"success\":false", "Validation failed", "email", "password");
    }

    @Test
    void rollsBackUserAndTokenWhenEmailDispatchFails() {
        doThrow(new IllegalStateException("SMTP unavailable"))
                .when(emailService).sendVerificationEmail(anyString(), anyString());
        var request = new RegisterRequest("rollback@example.com", "S3cur3P@ss!", Role.APPLICANT);

        assertThatThrownBy(() -> userService.register(request))
                .isInstanceOf(IllegalStateException.class);

        assertThat(userRepository.existsByEmailIgnoreCase("rollback@example.com")).isFalse();
        assertThat(verificationTokenRepository.count()).isZero();
    }

    @Test
    void rejectsConcurrentDuplicateRegistrationWithBadRequest() throws Exception {
        var request1 = new RegisterRequest("concurrent@example.com", "S3cur3P@ss!", Role.APPLICANT);
        var request2 = new RegisterRequest("CONCURRENT@EXAMPLE.COM", "S3cur3P@ss!", Role.RECRUITER);
        var startLatch = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<ResponseEntity<String>> future1 = executor.submit(() -> {
                startLatch.await();
                return restTemplate.postForEntity(url("/api/v1/auth/register"), request1, String.class);
            });
            Future<ResponseEntity<String>> future2 = executor.submit(() -> {
                startLatch.await();
                return restTemplate.postForEntity(url("/api/v1/auth/register"), request2, String.class);
            });

            startLatch.countDown();
            List<HttpStatus> statuses = List.of(
                    HttpStatus.valueOf(future1.get().getStatusCode().value()),
                    HttpStatus.valueOf(future2.get().getStatusCode().value()));

            assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.BAD_REQUEST);
        }
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
