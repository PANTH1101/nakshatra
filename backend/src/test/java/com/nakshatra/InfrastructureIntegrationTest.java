package com.nakshatra;

import static org.assertj.core.api.Assertions.assertThat;

import com.nakshatra.common.exception.InvalidRequestException;
import io.swagger.v3.oas.models.OpenAPI;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(InfrastructureIntegrationTest.TestApiController.class)
class InfrastructureIntegrationTest {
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

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TestRestTemplate restTemplate;

    @org.junit.jupiter.api.BeforeEach
    void configureBrowserHeaders() {
        com.nakshatra.auth.SessionTestClient.configure(restTemplate);
    }
    @Autowired private OpenAPI openAPI;
    @LocalServerPort private int port;

    @Test
    void contextLoadsAndFlywayMigratesDatabase() {
        Integer migrations = jdbcTemplate.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success", Integer.class);
        assertThat(migrations).isEqualTo(1);
    }

    @Test
    void healthEndpointReportsUp() {
        ResponseEntity<String> response = restTemplate.getForEntity(url("/actuator/health"), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("UP");
    }

    @Test
    void validationFailuresUseStandardApiResponse() {
        ResponseEntity<String> response = restTemplate.postForEntity(url("/test/validate"), new ProbeRequest(""), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("\"success\":false", "Validation failed", "value must not be blank");
    }

    @Test
    void globalExceptionHandlerHidesInternalDetails() {
        ResponseEntity<String> response = restTemplate.postForEntity(url("/test/invalid"), null, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("\"success\":false", "Example invalid request");
    }

    @Test
    void openApiConfigurationLoads() {
        assertThat(openAPI.getInfo().getTitle()).isEqualTo("Nakshatra API");
        assertThat(openAPI.getInfo().getVersion()).isEqualTo("1.0.0");
    }

    private String url(String path) { return "http://localhost:" + port + path; }

    record ProbeRequest(@NotBlank(message = "value must not be blank") String value) { }

    @TestConfiguration
    @RestController
    @RequestMapping("/test")
    static class TestApiController {
        @Bean
        @Order(1)
        SecurityFilterChain testProbeSecurityFilterChain(HttpSecurity http) throws Exception {
            return http
                    .securityMatcher("/test/**")
                    .csrf(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                    .build();
        }
        @PostMapping("/validate")
        void validate(@Valid @RequestBody ProbeRequest request) { }
        @PostMapping("/invalid")
        void invalid() { throw new InvalidRequestException("Example invalid request"); }
    }
}
