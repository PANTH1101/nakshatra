package com.nakshatra.applicant.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import com.fasterxml.jackson.databind.JsonNode;
import com.nakshatra.auth.SessionTestClient;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApplicantProfileIntegrationTest {
    private static final String PATH = "/api/v1/applicant/profile";
    private static final String COMPLETE = """
            {
              "fullName": "Asha Rao", "phoneNumber": "+919876543210", "headline": "Engineer",
              "summary": "Building tools", "location": "Remote", "city": "Pune",
              "state": "Maharashtra", "country": "India",
              "linkedinUrl": "https://linkedin.com/in/asha", "githubUrl": "https://github.com/asha",
              "portfolioUrl": "https://example.org", "skills": ["SQL", "Java"],
              "education": [{"institution":"University","degree":"BE","fieldOfStudy":"Computing",
                             "startDate":"2022-06-01","endDate":"2026-05-31"}],
              "workExperience": [{"employer":"Company","title":"Intern","startDate":"2025-01-01",
                                 "description":"Testing"}],
              "projects": [{"name":"Tools","description":"CLI","url":"https://example.org/tools"}]
            }
            """;

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired TestRestTemplate client;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void configureClient() {
        SessionTestClient.configure(client);
    }

    private record Browser(UUID id, String cookie) {}

    private Browser login(Role role) {
        var email = UUID.randomUUID() + "@example.com";
        var secret = UUID.randomUUID() + "Az1!";
        var user = new User(email, encoder.encode(secret), UserStatus.ACTIVE);
        user.addRole(role);
        user.setEmailVerifiedAt(Instant.now());
        users.saveAndFlush(user);
        var login = client.postForEntity("/api/v1/auth/login", new LoginRequest(email, secret), String.class);
        return new Browser(user.getId(), SessionTestClient.cookie(login));
    }

    private JsonNode request(Browser browser, HttpMethod method, String suffix, String body, int status) {
        var headers = new HttpHeaders();
        if (browser != null) headers.set(HttpHeaders.COOKIE, browser.cookie());
        headers.setContentType(MediaType.APPLICATION_JSON);
        var response = client.exchange(PATH + suffix, method, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody().path("success").asBoolean()).isEqualTo(status == 200);
        return response.getBody();
    }

    @Test
    void initializationIsConcurrentSafeAndNeverErasesExistingData() throws Exception {
        var owner = login(Role.APPLICANT);
        request(owner, GET, "", null, 404);
        request(owner, PUT, "", COMPLETE, 404);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return request(owner, POST, "", null, 200);
            });
            start.countDown();
            request(owner, POST, "", null, 200);
            first.get();
        }
        assertThat(jdbc.queryForObject("select count(*) from app.applicant_profiles where user_id=?",
                Integer.class, owner.id())).isOne();
        var saved = request(owner, PUT, "", COMPLETE, 200).get("data");
        request(owner, POST, "", null, 200);
        var loaded = request(owner, GET, "", null, 200).get("data");
        assertThat(loaded).isEqualTo(saved);
        assertThat(loaded.at("/skills/0").asText()).isEqualTo("SQL");
        assertThat(loaded.at("/education/0/degree").asText()).isEqualTo("BE");
        assertThat(loaded.at("/workExperience/0/title").asText()).isEqualTo("Intern");
        assertThat(loaded.at("/projects/0/name").asText()).isEqualTo("Tools");
        assertThat(loaded.has("userId")).isFalse();
        request(owner, PUT, "", """
                {"projects":[{"name":"New"}],"skills":["Java"]}
                """, 200);
        var updated = request(owner, GET, "", null, 200).get("data");
        assertThat(updated.path("education")).isEmpty();
        assertThat(updated.path("workExperience")).isEmpty();
        assertThat(updated.at("/projects/0/name").asText()).isEqualTo("New");
        assertThat(updated.path("skills").size()).isOne();
    }

    @Test
    void completionUsesOnlyAdvisoryFieldsAndFollowsReplacement() {
        var owner = login(Role.APPLICANT);
        request(owner, GET, "/completion", null, 404);
        request(owner, POST, "", null, 200);
        assertCompletion(owner, 0, 3);
        request(owner, PUT, "", """
                {"fullName":"  ", "city":"Pune"}
                """, 200);
        assertCompletion(owner, 33, 2);
        request(owner, PUT, "", """
                {"fullName":"Asha", "country":"India"}
                """, 200);
        assertCompletion(owner, 67, 1);
        request(owner, PUT, "", """
                {"fullName":"Asha", "location":"Pune", "skills":["Java"]}
                """, 200);
        assertCompletion(owner, 100, 0);
        request(owner, PUT, "", "{}", 200);
        assertCompletion(owner, 0, 3);
    }

    private void assertCompletion(Browser owner, int percentage, int missing) {
        var result = request(owner, GET, "/completion", null, 200).get("data");
        assertThat(result.get("percentage").asInt()).isEqualTo(percentage);
        assertThat(result.get("missing").size()).isEqualTo(missing);
    }

    @Test
    void invalidFieldsAndNestedEntriesDoNotChangeTheProfile() {
        var owner = login(Role.APPLICANT);
        request(owner, POST, "", null, 200);
        request(owner, PUT, "", COMPLETE, 200);
        var errors = request(owner, PUT, "", """
                {"phoneNumber":"invalid","portfolioUrl":"javascript:alert(1)","githubUrl":"https://",
                 "skills":[" "],"education":[{"institution":"ABC","startDate":"2025-01-01","endDate":"2024-01-01"}],
                 "workExperience":[{"employer":" "}],"projects":[null,{"name":"X","url":"ftp://example.org"}]}
                """, 400).get("errors");
        assertThat(errors.findValuesAsText("field")).contains("phoneNumber", "portfolioUrl", "githubUrl",
                "skills[0]", "education[0].dateRangeValid", "workExperience[0].employer", "projects[0]", "projects[1].url");
        assertCompletion(owner, 100, 0);
    }

    @Test
    void cannotSelectAnotherOwnerByBodyQueryOrPath() {
        var owner = login(Role.APPLICANT);
        var other = login(Role.APPLICANT);
        request(owner, POST, "", null, 200);
        request(owner, PUT, "", COMPLETE, 200);
        request(other, POST, "", null, 200);
        String query = "?userId=" + owner.id();
        assertThat(request(other, GET, query, null, 200).at("/data/skills").size()).isZero();
        request(other, PUT, "", """
                {"userId":"%s","fullName":"Changed"}
                """.formatted(owner.id()), 400);
        request(other, PUT, query, "{}", 200);
        request(other, GET, "/" + owner.id(), null, 404);
        assertThat(request(owner, GET, "", null, 200).at("/data/fullName").asText()).isEqualTo("Asha Rao");
    }

    @Test
    void anonymousRequestsRequireAuthentication() {
        assertDenied(null, 401);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"RECRUITER", "ADMIN"})
    void nonApplicantsAreForbidden(Role role) {
        assertDenied(login(role), 403);
    }

    private void assertDenied(Browser browser, int status) {
        request(browser, POST, "", null, status);
        request(browser, GET, "", null, status);
        request(browser, PUT, "", COMPLETE, status);
        request(browser, GET, "/completion", null, status);
    }
}
