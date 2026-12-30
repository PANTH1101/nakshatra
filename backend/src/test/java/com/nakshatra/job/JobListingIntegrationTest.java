package com.nakshatra.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.auth.SessionTestClient;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.job.dto.JobQuery;
import com.nakshatra.job.service.JobDiscoveryService;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class JobListingIntegrationTest {
    private static final String MANAGE = "/api/v1/recruiter/jobs";
    private static final String PUBLIC = "/api/v1/jobs";
    private static final String CSRF = "X-Requested-With";
    private static final Map<String, String> BROWSER_WRITE = Map.of(CSRF, "XMLHttpRequest");
    private static final String TITLE = "{\"title\":\"  Platform engineer  \"}";
    private static final String COMPLETE = """
            {"title":"Platform engineer","companyDisplayName":"Example Co","description":"Build reliable services",
             "responsibilities":"  First line\\nSecond line  ","qualifications":"Programming",
             "requiredSkills":[" Java ","SQL"],"employmentType":"FULL_TIME","workplaceType":"REMOTE",
             "location":"Zürich","minExperienceMonths":12,"maxExperienceMonths":60,"vacancies":2,
             "salary":{"min":1000.01,"max":5000.50,"currency":"CHF","period":"MONTHLY"}}
            """;
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(System.getProperty("nakshatra.jobs.postgres", "postgres:16-alpine"));

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate client;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JobDiscoveryService discovery;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    @BeforeEach
    void prepare() {
        SessionTestClient.configure(client);
        jdbc.update("DELETE FROM app.jobs");
    }

    private record Browser(UUID id, String cookie) {}

    private Browser login(Role role) {
        var email = UUID.randomUUID() + "@example.invalid";
        var password = UUID.randomUUID() + "Az1!";
        var user = new User(email, encoder.encode(password), UserStatus.ACTIVE);
        user.addRole(role);
        user.setEmailVerifiedAt(Instant.now());
        users.saveAndFlush(user);
        var response = client.postForEntity("/api/v1/auth/login", new LoginRequest(email, password), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return new Browser(user.getId(), SessionTestClient.cookie(response));
    }

    private HttpResponse<String> request(Browser browser, String method, String path, String body,
                                         Map<String, String> headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15));
        if (browser != null) request.header("Cookie", browser.cookie());
        if (body != null) request.header("Content-Type", "application/json");
        headers.forEach(request::header);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode call(Browser browser, String method, String path, String body, int expected) throws Exception {
        var response = request(browser, method, path, body, BROWSER_WRITE);
        assertThat(response.statusCode()).as("%s %s: %s", method, path, response.body()).isEqualTo(expected);
        if (expected == 204) {
            assertThat(response.body()).isEmpty();
            return mapper.nullNode();
        }
        var envelope = mapper.readTree(response.body());
        assertThat(envelope.path("success").asBoolean()).isEqualTo(expected < 400);
        return envelope.path("data");
    }

    private String draft(Browser owner, String body) throws Exception {
        var response = request(owner, "POST", MANAGE, body, BROWSER_WRITE);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        var data = mapper.readTree(response.body()).path("data");
        String id = data.path("id").asText();
        assertThat(response.headers().firstValue("Location")).hasValue(MANAGE + "/" + id);
        assertThat(data.path("status").asText()).isEqualTo("DRAFT");
        assertThat(data.path("revision").asLong()).isZero();
        return id;
    }

    private static String revision(long value) { return "{\"expectedRevision\":" + value + "}"; }
    private static String fields(String input, String rest) {
        return input.strip().substring(0, input.strip().length() - 1) + "," + rest + "}";
    }

    private String published(Browser owner, String body) throws Exception {
        String id = draft(owner, body);
        call(owner, "POST", MANAGE + "/" + id + "/publish", revision(0), 200);
        return id;
    }

    @Test
    void lifecycleUsesFullReplacementAndKeepsPublicationTime() throws Exception {
        var owner = login(Role.RECRUITER);
        var id = draft(owner, TITLE);
        var path = MANAGE + "/" + id;
        var created = call(owner, "GET", path, null, 200);
        assertThat(created.path("title").asText()).isEqualTo("Platform engineer");
        assertThat(created.path("requiredSkills").isArray()).isTrue();
        call(null, "GET", PUBLIC + "/" + id, null, 404);
        call(owner, "POST", path + "/publish", revision(0), 400);
        var updated = call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":0"), 200);
        assertThat(updated.path("revision").asLong()).isEqualTo(1);
        var live = call(owner, "POST", path + "/publish", revision(1), 200);
        var time = live.path("publishedAt").asText();
        var detail = call(null, "GET", PUBLIC + "/" + id, null, 200);
        assertThat(detail.path("publishedAt").asText()).isEqualTo(time);
        assertThat(detail.path("salary").path("min").decimalValue()).isEqualByComparingTo("1000.01");
        assertThat(detail.path("responsibilities").asText()).isEqualTo("First line\nSecond line");
        assertThat(detail.has("recruiterId") || detail.has("revision") || detail.has("status")).isFalse();
        var edit = call(owner, "PUT", path, """
                 {"title":"Updated","companyDisplayName":"Example Co","description":"New",
                  "employmentType":"FULL_TIME","workplaceType":"REMOTE","expectedRevision":2}
                 """, 200);
        assertThat(edit.path("publishedAt").asText()).isEqualTo(time);
        assertThat(edit.path("revision").asLong()).isEqualTo(3);
        assertThat(edit.has("salary")).isFalse();
        assertThat(edit.path("requiredSkills").size()).isZero();
        call(owner, "DELETE", path + "?expectedRevision=3", null, 409);
        var closed = call(owner, "POST", path + "/close", revision(3), 200);
        assertThat(closed.path("revision").asLong()).isEqualTo(4);
        call(null, "GET", PUBLIC + "/" + id, null, 404);
        call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":4"), 409);
        call(owner, "POST", path + "/publish", revision(4), 409);
        call(owner, "POST", path + "/close", revision(4), 409);
        assertThat(call(owner, "GET", MANAGE + "?status=CLOSED", null, 200).path("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    void deletesOnlyAnOwnedDraftWithTheMatchingRevision() throws Exception {
        var owner = login(Role.RECRUITER);
        var other = login(Role.RECRUITER);
        var path = MANAGE + "/" + draft(owner, TITLE);
        call(other, "DELETE", path + "?expectedRevision=0", null, 404);
        call(owner, "DELETE", path, null, 400);
        call(owner, "DELETE", path + "?expectedRevision=-1", null, 400);
        call(owner, "DELETE", path + "?expectedRevision=0&expectedRevision=1", null, 400);
        call(owner, "DELETE", path + "?expectedRevision=0&recruiterId=" + other.id(), null, 400);
        call(owner, "DELETE", path + "?expectedRevision=1", null, 409);
        call(owner, "DELETE", path + "?expectedRevision=0", null, 204);
        call(owner, "GET", path, null, 404);
    }

    @Test
    void ownershipAndExistingSessionSecurityRemainInForce() throws Exception {
        var owner = login(Role.RECRUITER);
        var other = login(Role.RECRUITER);
        var applicant = login(Role.APPLICANT);
        var admin = login(Role.ADMIN);
        var path = MANAGE + "/" + draft(owner, COMPLETE);
        call(null, "GET", MANAGE, null, 401);
        call(null, "POST", MANAGE, TITLE, 401);
        call(null, "GET", PUBLIC + "/a/b", null, 401);
        call(null, "POST", PUBLIC, TITLE, 401);
        assertThat(request(null, "HEAD", PUBLIC, null, BROWSER_WRITE).statusCode()).isEqualTo(401);
        call(applicant, "POST", MANAGE, TITLE, 403);
        call(admin, "GET", path, null, 403);
        call(other, "GET", path, null, 404);
        call(other, "PUT", path, fields(COMPLETE, "\"expectedRevision\":90"), 404);
        call(other, "POST", path + "/close", revision(90), 404);
        call(other, "POST", path + "/publish", revision(90), 404);
        assertThat(call(other, "GET", MANAGE, null, 200).path("totalElements").asInt()).isZero();
        assertThat(request(owner, "POST", MANAGE, TITLE, Map.of()).statusCode()).isEqualTo(403);
        assertThat(request(owner, "POST", MANAGE, TITLE,
                Map.of(CSRF, "XMLHttpRequest", "Origin", "https://untrusted.invalid")).statusCode()).isEqualTo(403);
        assertThat(request(owner, "POST", MANAGE, TITLE,
                Map.of(CSRF, "XMLHttpRequest", "Sec-Fetch-Site", "cross-site")).statusCode()).isEqualTo(403);
        jdbc.update("UPDATE app.spring_session SET creation_time = creation_time - 691200000");
        call(owner, "GET", path, null, 401);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"title\":\" \"}", "{\"title\":\"Test\",\"recruiterId\":\"bogus\"}",
            "{\"title\":\"Test\",\"status\":\"PUBLISHED\"}", "{\"title\":\"Test\",\"revision\":0}",
            "{\"title\":\"Test\",\"createdAt\":null}", "{\"title\":\"Test\",\"expectedRevision\":null}",
            "{\"title\":\"Test\",\"expectedRevision\":0}", "{\"title\":\"Bad\\u0007text\"}",
            "{\"title\":\"Test\",\"requiredSkills\":[\" Java \",\"java\"]}",
            "{\"title\":\"Test\",\"requiredSkills\":[\"  \"]}",
            "{\"title\":\"Test\",\"minExperienceMonths\":60,\"maxExperienceMonths\":12}",
            "{\"title\":\"Test\",\"maxExperienceMonths\":601}", "{\"title\":\"Test\",\"vacancies\":1.9}",
            "{\"title\":\"Test\",\"employmentType\":0}", "{\"title\":\"Test\",\"workplaceType\":\"DUBIOUS\"}",
            "{\"title\":\"Test\",\"applicationDeadline\":\"2035-01-01T12:00:00\"}",
            "{\"title\":\"Test\",\"applicationDeadline\":1000}",
            "{\"title\":\"Test\",\"salary\":{\"min\":1,\"max\":100,\"currency\":\"CHF\"}}",
            "{\"title\":\"Test\",\"salary\":{\"min\":1,\"max\":100,\"currency\":\"ZZZ\",\"period\":\"MONTHLY\"}}",
            "{\"title\":\"Test\",\"salary\":{\"min\":1.001,\"max\":100,\"currency\":\"CHF\",\"period\":\"MONTHLY\"}}",
            "{\"title\":\"Test\",\"salary\":{\"min\":101,\"max\":100,\"currency\":\"CHF\",\"period\":\"MONTHLY\"}}"
    })
    void rejectsInvalidOrReadOnlyWriteFields(String body) throws Exception {
        call(login(Role.RECRUITER), "POST", MANAGE, body, 400);
    }

    @Test
    void deadlinesAreExclusiveAndExpiredPublishedEditsMustPreserveThem() throws Exception {
        var owner = login(Role.RECRUITER);
        var deadline = OffsetDateTime.now().withNano(0).plusDays(1);
        var id = published(owner, fields(COMPLETE, "\"applicationDeadline\":\"" + deadline + "\""));
        var path = MANAGE + "/" + id;
        call(null, "GET", PUBLIC + "/" + id, null, 200);
        call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":1,\"applicationDeadline\":\""
                + deadline.minusHours(1) + "\""), 409);
        var exactCutoff = jdbc.queryForObject("""
                UPDATE app.jobs SET published_at = created_at - interval '2 days',
                  created_at = created_at - interval '3 days', application_deadline = clock_timestamp()
                WHERE id = ?::uuid RETURNING application_deadline
                """, OffsetDateTime.class, id);
        call(null, "GET", PUBLIC + "/" + id, null, 404);
        assertThat(call(null, "GET", PUBLIC, null, 200).path("totalElements").asInt()).isZero();
        assertThat(call(owner, "GET", path, null, 200).path("status").asText()).isEqualTo("PUBLISHED");
        call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":1"), 409);
        call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":1,\"applicationDeadline\":\""
                + deadline + "\""), 409);
        call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":1,\"applicationDeadline\":\""
                + exactCutoff + "\""), 200);
        call(owner, "POST", path + "/close", revision(2), 200);
    }

    @Test
    void publicDetailAndPageAgreeAtTheExactCutoffAndFutureDeadlinesAreEditable() throws Exception {
        var owner = login(Role.RECRUITER);
        var deadline = OffsetDateTime.now().withNano(0).plusDays(1);
        String id = published(owner, fields(COMPLETE, "\"applicationDeadline\":\"" + deadline + "\""));
        var jobId = UUID.fromString(id);
        var query = JobQuery.Discovery.from(new LinkedMultiValueMap<>());
        var transaction = new TransactionTemplate(transactions);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.executeWithoutResult(status -> {
            for (int micros : new int[]{-1, 0, 1}) {
                jdbc.update("""
                        UPDATE app.jobs SET application_deadline = transaction_timestamp() + ? * interval '1 microsecond'
                        WHERE id = ?
                        """, micros, jobId);
                var result = discovery.list(query);
                if (micros > 0) {
                    assertThat(discovery.get(jobId).id()).isEqualTo(jobId);
                    assertThat(result.items()).hasSize(1);
                    assertThat(result.totalElements()).isEqualTo(1);
                } else {
                    assertThatThrownBy(() -> discovery.get(jobId)).isInstanceOf(ResourceNotFoundException.class);
                    assertThat(result.items()).isEmpty();
                    assertThat(result.totalElements()).isZero();
                }
            }
            status.setRollbackOnly();
        });
        String path = MANAGE + "/" + id;
        call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":1,\"applicationDeadline\":\""
                + deadline.plusDays(1) + "\""), 200);
        var cleared = call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":2"), 200);
        assertThat(cleared.has("applicationDeadline")).isFalse();
        assertThat(cleared.path("revision").asLong()).isEqualTo(3);
    }

    @Test
    void rejectsServerFieldsOnTransitionsAndChecksPublicationPrerequisites() throws Exception {
        var owner = login(Role.RECRUITER);
        var id = draft(owner, COMPLETE.replace("REMOTE", "ON_SITE").replace("Zürich", "  "));
        String path = MANAGE + "/" + id;
        call(owner, "POST", path + "/publish", fields(revision(0), "\"status\":\"PUBLISHED\""), 400);
        call(owner, "POST", path + "/publish", revision(0), 400);
        call(owner, "PUT", path, COMPLETE, 400);
        call(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":0,\"applicationDeadline\":\"2000-01-01T00:00:00Z\""), 200);
        call(owner, "POST", path + "/publish", revision(1), 400);
        assertThat(call(owner, "GET", path, null, 200).path("revision").asLong()).isEqualTo(1);
    }

    @Test
    void discoveryFiltersAndPagesWithStableOrderingAndMatchingCounts() throws Exception {
        var owner = login(Role.RECRUITER);
        var id = published(owner, COMPLETE);
        var second = published(owner, COMPLETE.replace("Platform engineer", "Platform developer"));
        published(owner, COMPLETE.replace("Build reliable services", "Build unrelated services").replace("SQL", "Kotlin"));
        draft(owner, COMPLETE);
        jdbc.update("""
                UPDATE app.jobs SET created_at = '2025-01-01T00:00:00Z', published_at = '2025-01-02T00:00:00Z'
                WHERE id IN (?::uuid, ?::uuid)
                """, id, second);
        String filters = "?q=reliable&employmentType=FULL_TIME&workplaceType=REMOTE&location="
                + URLEncoder.encode("ZÜRICH", StandardCharsets.UTF_8) + "&skill=sql&size=1";
        var oldest = call(null, "GET", PUBLIC + filters + "&sort=oldest", null, 200);
        var newest = call(null, "GET", PUBLIC + filters + "&sort=newest", null, 200);
        var next = call(null, "GET", PUBLIC + filters + "&page=1&sort=newest", null, 200);
        assertThat(oldest.path("totalElements").asInt()).isEqualTo(2);
        assertThat(oldest.path("totalPages").asInt()).isEqualTo(2);
        assertThat(newest.path("items").get(0).path("id").asText()).isNotEqualTo(oldest.path("items").get(0).path("id").asText());
        assertThat(next.path("items")).isEqualTo(oldest.path("items"));
        assertThat(call(null, "GET", PUBLIC + "?q=" + URLEncoder.encode("Zürich", StandardCharsets.UTF_8),
                null, 200).path("totalElements").asInt()).isZero(); // Location is a structured filter.
        assertThat(call(null, "GET", PUBLIC + "?q=-reliable", null, 200).path("totalElements").asInt()).isEqualTo(1);
        assertThat(call(null, "GET", PUBLIC + "?q=" + URLEncoder.encode("reliable'; DROP TABLE app.jobs; --",
                StandardCharsets.UTF_8), null, 200).path("totalElements").asInt()).isZero();
        assertThat(call(null, "GET", PUBLIC + "?size=100&page=1000", null, 200).path("items").isEmpty()).isTrue();
        published(owner, COMPLETE.replace("Build reliable services", "Équipe Zürich"));
        assertThat(call(null, "GET", PUBLIC + "?q=" + URLEncoder.encode("ZÜRICH", StandardCharsets.UTF_8),
                null, 200).path("totalElements").asInt()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"?size=101", "?size=0", "?page=1001", "?page=-1", "?page=1.0", "?sort=title",
            "?size=1&size=2", "?q=%20", "?q=---", "?employmentType=BAD", "?unknown=true"})
    void rejectsInvalidSearchAndPaginationParameters(String query) throws Exception {
        call(null, "GET", PUBLIC + query, null, 400);
    }

    @Test
    void discoveryItemsAndCountsStayOnTheSameSnapshotDuringConcurrentClosure() throws Exception {
        var owner = login(Role.RECRUITER);
        var id = published(owner, COMPLETE);
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var query = JobQuery.Discovery.from(new LinkedMultiValueMap<>());
        try (var writer = Executors.newVirtualThreadPerTaskExecutor()) {
            read.executeWithoutResult(ignored -> {
                var original = discovery.list(query);
                assertThat(original.totalElements()).isEqualTo(1);
                assertThat(original.items()).hasSize(1);
                var closed = writer.submit(() -> jdbc.update("""
                        WITH closure AS MATERIALIZED (SELECT clock_timestamp() AS occurred_at)
                        UPDATE app.jobs SET status = 'CLOSED', closed_at = closure.occurred_at,
                            updated_at = closure.occurred_at FROM closure WHERE id = ?::uuid
                        """, id));
                try {
                    assertThat(closed.get(5, TimeUnit.SECONDS)).isEqualTo(1);
                } catch (Exception failure) {
                    throw new AssertionError("Concurrent closure did not complete", failure);
                }
                assertThat(discovery.list(query)).isEqualTo(original);
            });
        }
        assertThat(discovery.list(query).totalElements()).isZero();
    }

    @Test
    void schemaConstraintsAndGeneratedColumnsAreActive() throws Exception {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL", Long.class))
                .isEqualTo(15L);
        var recruiter = login(Role.RECRUITER);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO app.jobs(recruiter_id,title) VALUES (?, 'Invalid owner')",
                UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO app.jobs(recruiter_id,title,status) VALUES (?, 'Broken', 'PUBLISHED')",
                recruiter.id())).isInstanceOf(DataIntegrityViolationException.class);
        var id = draft(recruiter, COMPLETE);
        assertThat(jdbc.queryForObject("""
                SELECT 'java' = ANY(skill_keys) AND search_document @@ to_tsquery('simple','reliable')
                FROM app.jobs WHERE id=?::uuid
                """, Boolean.class, id)).isTrue();
        assertThatThrownBy(() -> jdbc.update("UPDATE app.jobs SET salary_max = NULL WHERE id=?::uuid", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void competingEditsAndTransitionsCommitAtMostOncePerRevision() throws Exception {
        var owner = login(Role.RECRUITER);
        String path = MANAGE + "/" + draft(owner, COMPLETE);
        compete(path, () -> request(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":0"), BROWSER_WRITE),
                () -> request(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":0"), BROWSER_WRITE));
        assertThat(call(owner, "GET", path, null, 200).path("revision").asLong()).isEqualTo(1);
        compete(path, () -> request(owner, "POST", path + "/publish", revision(1), BROWSER_WRITE),
                () -> request(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":1"), BROWSER_WRITE));
        var state = call(owner, "GET", path, null, 200);
        if (state.path("status").asText().equals("DRAFT")) {
            call(owner, "POST", path + "/publish", revision(2), 200);
        }
        long rev = call(owner, "GET", path, null, 200).path("revision").asLong();
        compete(path, () -> request(owner, "POST", path + "/close", revision(rev), BROWSER_WRITE),
                () -> request(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":" + rev), BROWSER_WRITE));
        assertThat(call(owner, "GET", path, null, 200).path("revision").asLong()).isEqualTo(rev + 1);
    }

    @Test
    void deadlineCanExpireWhileMutationWaitsForTheRowLock() throws Exception {
        var owner = login(Role.RECRUITER);
        var expires = OffsetDateTime.now().withNano(0).plusSeconds(5);
        String id = published(owner, fields(COMPLETE, "\"applicationDeadline\":\"" + expires + "\""));
        String path = MANAGE + "/" + id;
        try (var blocker = dataSource.getConnection(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            lock(blocker, id);
            var waiting = executor.submit(() -> request(owner, "PUT", path, fields(COMPLETE, "\"expectedRevision\":1"), BROWSER_WRITE));
            try {
                await(() -> waitingLocks() == 1);
                await(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT clock_timestamp() >= ?::timestamptz", Boolean.class, expires.toString())));
            } finally {
                blocker.commit();
            }
            assertThat(waiting.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(409);
        }
        assertThat(call(owner, "GET", path, null, 200).path("revision").asLong()).isEqualTo(1);
    }

    private void compete(String path, Callable<HttpResponse<String>> first, Callable<HttpResponse<String>> second) throws Exception {
        try (var blocker = dataSource.getConnection(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            lock(blocker, path.substring(path.lastIndexOf('/') + 1));
            var a = executor.submit(first);
            var b = executor.submit(second);
            try {
                await(() -> waitingLocks() == 2);
            } finally {
                blocker.commit();
            }
            assertThat(java.util.List.of(a.get(10, TimeUnit.SECONDS).statusCode(), b.get(10, TimeUnit.SECONDS).statusCode()))
                    .containsExactlyInAnyOrder(200, 409);
        }
    }

    private void lock(Connection connection, String id) throws Exception {
        connection.setAutoCommit(false);
        try (var statement = connection.prepareStatement("SELECT id FROM app.jobs WHERE id=?::uuid FOR UPDATE")) {
            statement.setString(1, id);
            statement.executeQuery().close();
        }
    }

    private int waitingLocks() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock' AND query LIKE '%app.jobs%'
                """, Integer.class);
    }

    private static void await(java.util.function.BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (done.getAsBoolean()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for a PostgreSQL condition");
    }
}
