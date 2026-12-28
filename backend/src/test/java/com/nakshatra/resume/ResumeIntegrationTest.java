package com.nakshatra.resume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.http.HttpMethod.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.nakshatra.auth.SessionTestClient;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractor;
import com.nakshatra.resume.repository.ResumeRepository;
import com.nakshatra.resume.storage.ResumeStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.servlet.multipart.max-file-size=8KB", "spring.servlet.multipart.max-request-size=12KB",
        "app.resume.parsing.worker-enabled=true", "app.resume.parsing.poll-interval=250ms"})
abstract class ResumeStorageContract {
    static final String PATH = "/api/v1/applicant/resumes";

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired TestRestTemplate client;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired ResumeTextExtractor extractor;
    @MockitoSpyBean ResumeStorage storage;
    @MockitoSpyBean ResumeRepository repository;

    @BeforeEach
    void configureSessionClient() {
        SessionTestClient.configure(client);
    }

    @Test
    void managesMultipleResumesVersionsDefaultsAndDeletion() throws Exception {
        String owner = login(Role.APPLICANT);
        assertThat(json(owner, GET, "", 200).path("resumes")).isEmpty();
        byte[] pdf = ResumeDocuments.pdf();
        byte[] docx = ResumeDocuments.docx();
        var first = post(owner, "", "CV.pdf", "application/pdf", pdf, 201);
        var second = post(owner, "", "Second.docx", ResumeDocuments.DOCX, docx, 201);
        String a = first.at("/resume/id").asText();
        String b = second.at("/resume/id").asText();
        String oldVersion = first.at("/versions/0/id").asText();
        String next = post(owner, "/" + a + "/versions", "Next.docx", ResumeDocuments.DOCX, docx, 201).path("id").asText();
        assertThat(json(owner, GET, "", 200).path("resumes")).hasSize(2);
        var detail = json(owner, GET, "/" + a, 200);
        assertThat(detail.at("/versions/0/versionNumber").asInt()).isEqualTo(2);
        assertThat(detail.at("/versions/1/versionNumber").asInt()).isEqualTo(1);
        assertThat(detail.toString()).doesNotContain("objectKey");
        var previous = exchange(owner, GET, "/" + a + "/versions/" + oldVersion + "/download", null, byte[].class);
        assertThat(previous.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(previous.getHeaders().getContentDisposition().getFilename()).isEqualTo("CV.pdf");
        assertThat(previous.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(previous.getHeaders().getCacheControl()).contains("no-store");
        assertThat(previous.getBody()).isEqualTo(pdf);
        assertThat(exchange(owner, GET, "/" + a + "/versions/" + next + "/download", null, byte[].class).getBody())
                .isEqualTo(docx);
        json(owner, PUT, "/" + a + "/default", 200);
        json(owner, PUT, "/" + b + "/default", 200);
        assertThat(json(owner, GET, "/" + a, 200).at("/resume/preferred").asBoolean()).isFalse();
        assertThat(json(owner, GET, "/" + b, 200).at("/resume/preferred").asBoolean()).isTrue();

        var keys = jdbc.queryForList("SELECT object_key::text FROM app.resume_versions WHERE resume_id = ?::uuid",
                String.class, a);
        json(owner, DELETE, "/" + a, 200);
        for (String key : keys) assertThat(storage.exists(key)).isFalse();
        json(owner, GET, "/" + a, 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app.resume_versions WHERE resume_id = ?::uuid",
                Integer.class, a)).isZero();
    }

    @Test
    void isolatesOwnerAndRequiresApplicantRoleSessionAndCsrf() throws Exception {
        String owner = login(Role.APPLICANT);
        String other = login(Role.APPLICANT);
        String recruiter = login(Role.RECRUITER);
        byte[] pdf = ResumeDocuments.pdf();
        var detail = post(owner, "", "CV.pdf", "application/pdf", pdf, 201);
        String id = "/" + detail.at("/resume/id").asText();
        String version = detail.at("/versions/0/id").asText();
        json(null, GET, "", 401);
        json(recruiter, GET, "", 403);
        post(recruiter, "", "CV.pdf", "application/pdf", pdf, 403);
        json(other, GET, id, 404);
        json(other, GET, id + "/versions/" + version + "/download", 404);
        post(other, id + "/versions", "CV.pdf", "application/pdf", pdf, 404);
        json(other, PUT, id + "/default", 404);
        json(other, DELETE, id, 404);
        var headers = headers(owner);
        var unprotected = new TestRestTemplate().exchange(client.getRootUri() + PATH + id, DELETE,
                new HttpEntity<>(headers), JsonNode.class);
        assertThat(unprotected.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        json(owner, GET, id, 200);
    }

    @Test
    void assignsUniqueConsecutiveVersionsDuringConcurrentUploads() throws Exception {
        String owner = login(Role.APPLICANT);
        byte[] pdf = ResumeDocuments.pdf();
        var resume = post(owner, "", "CV.pdf", "application/pdf", pdf, 201);
        String id = "/" + resume.at("/resume/id").asText();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                start.await();
                return post(owner, id + "/versions", "A.pdf", "application/pdf", pdf, 201).path("versionNumber").asInt();
            });
            var second = pool.submit(() -> {
                start.await();
                return post(owner, id + "/versions", "B.pdf", "application/pdf", pdf, 201).path("versionNumber").asInt();
            });
            start.countDown();
            assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(2, 3);
        }
        assertThat(json(owner, GET, id, 200).path("versions")).hasSize(3);
    }

    @Test
    void compensatesForRollbackAndRecoversFromPartialDeletion() throws Exception {
        String owner = login(Role.APPLICANT);
        byte[] pdf = ResumeDocuments.pdf();
        long before = countFiles();
        doThrow(new DataIntegrityViolationException("Test metadata failure")).when(repository)
                .insertVersion(any(), any(), anyInt(), any(), any(), anyString());
        post(owner, "", "CV.pdf", "application/pdf", pdf, 500);
        assertThat(countFiles()).isEqualTo(before);
        assertThat(json(owner, GET, "", 200).path("resumes")).isEmpty();
        doCallRealMethod().when(repository).insertVersion(any(), any(), anyInt(), any(), any(), anyString());
        doThrow(new IOException("Test storage failure")).doCallRealMethod().when(storage).store(anyString(), any(), anyString());
        post(owner, "", "CV.pdf", "application/pdf", pdf, 503);
        assertThat(countFiles()).isEqualTo(before);
        assertThat(json(owner, GET, "", 200).path("resumes")).isEmpty();
        var resume = post(owner, "", "CV.pdf", "application/pdf", pdf, 201);
        String id = "/" + resume.at("/resume/id").asText();
        String version = resume.at("/versions/0/id").asText();
        post(owner, id + "/versions", "Next.pdf", "application/pdf", pdf, 201);
        doCallRealMethod().doThrow(new IOException("Test partial deletion")).doCallRealMethod()
                .when(storage).delete(anyString());
        json(owner, DELETE, id, 503);
        assertThat(countFiles()).isEqualTo(before + 1);
        assertThat(json(owner, GET, id, 200).at("/resume/deletionPending").asBoolean()).isTrue();
        json(owner, GET, id + "/versions/" + version + "/download", 404);
        json(owner, DELETE, id, 200);
        assertThat(countFiles()).isEqualTo(before);
        json(owner, GET, id, 404);
    }

    @Test
    void rejectsMissingInvalidAndOversizedFilesWithApiErrors() throws Exception {
        String owner = login(Role.APPLICANT);
        var missingFile = new LinkedMultiValueMap<String, Object>();
        missingFile.add("displayName", "No file");
        assertThat(exchange(owner, POST, "", missingFile, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        post(owner, "", "CV.pdf", "application/pdf", new byte[0], 400);
        post(owner, "", "CV.pdf", "application/pdf", new byte[8193], 413);
        post(owner, "", "CV.exe", "application/pdf", ResumeDocuments.pdf(), 400);
        post(owner, "", "CV.pdf", "application/pdf", new byte[]{1}, 400);
        assertThat(json(owner, GET, "", 200).path("resumes")).isEmpty();
    }

    @Test
    void missingObjectKeepsMetadataAndAllowsDeletion() throws Exception {
        String owner = login(Role.APPLICANT);
        var resume = post(owner, "", "CV.pdf", "application/pdf", ResumeDocuments.pdf(), 201);
        String id = "/" + resume.at("/resume/id").asText();
        UUID version = UUID.fromString(resume.at("/versions/0/id").asText());
        String key = jdbc.queryForObject("SELECT object_key::text FROM app.resume_versions WHERE id = ?",
                String.class, version);
        storage.delete(key);
        json(owner, GET, id + "/versions/" + version + "/download", 503);
        assertThat(json(owner, GET, id, 200).path("versions")).hasSize(1);
        json(owner, DELETE, id, 200);
    }

    abstract long countFiles() throws Exception;

    @Test
    void extractsOnlyTheOwnedVerifiedVersionFromTheActiveStorageAdapter() throws Exception {
        String cookie = login(Role.APPLICANT);
        var first = post(cookie, "", "resume.docx", ResumeDocuments.DOCX, ResumeDocuments.docx(), 201);
        UUID resume = UUID.fromString(first.at("/resume/id").asText());
        UUID version = UUID.fromString(first.at("/versions/0/id").asText());
        UUID owner = jdbc.queryForObject("SELECT applicant_id FROM app.resumes WHERE id = ?", UUID.class, resume);
        post(cookie, "/" + resume + "/versions", "next.pdf", "application/pdf", ResumeDocuments.pdf(), 201);

        assertThat(extractor.extract(owner, resume, version).text()).isEqualTo("Resume");
        assertThatThrownBy(() -> extractor.extract(UUID.randomUUID(), resume, version))
                .isInstanceOf(ResourceNotFoundException.class);
        json(cookie, DELETE, "/" + resume, 200);
        assertThatThrownBy(() -> extractor.extract(owner, resume, version))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void scheduledParsingUsesRealExtractionAndLeavesTheProfileUntouched() throws Exception {
        String cookie = login(Role.APPLICANT);
        var uploaded = post(cookie, "", "parse.docx", ResumeDocuments.DOCX, ResumeDocuments.docx(), 201);
        String resume = "/" + uploaded.at("/resume/id").asText();
        String parses = resume + "/versions/" + uploaded.at("/versions/0/id").asText() + "/parses";
        var started = exchange(cookie, POST, parses, null, JsonNode.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        String job = parses + "/" + started.getBody().at("/data/id").asText();
        await().atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
            var result = json(cookie, GET, job, 200);
            assertThat(result.path("status").asText()).isEqualTo("READY_FOR_REVIEW");
            assertThat(result.at("/candidateDraft/skills").isArray()).isTrue();
            assertThat(result.at("/candidateDraft/skills")).isEmpty();
        });
        UUID owner = jdbc.queryForObject("SELECT applicant_id FROM app.resumes WHERE id = ?::uuid",
                UUID.class, uploaded.at("/resume/id").asText());
        assertThat(jdbc.queryForObject("SELECT full_name FROM app.applicant_profiles WHERE user_id = ?",
                String.class, owner)).isNull();
        json(cookie, DELETE, resume, 200);
        json(cookie, GET, job, 404);
    }

    String login(Role role) {
        String email = UUID.randomUUID() + "@example.com";
        String secret = UUID.randomUUID() + "Az1!";
        var user = new User(email, encoder.encode(secret), UserStatus.ACTIVE);
        user.addRole(role);
        user.setEmailVerifiedAt(Instant.now());
        users.saveAndFlush(user);
        var login = client.postForEntity("/api/v1/auth/login", new LoginRequest(email, secret), String.class);
        String cookie = SessionTestClient.cookie(login);
        if (role == Role.APPLICANT) {
            var initialized = client.exchange("/api/v1/applicant/profile", POST,
                    new HttpEntity<>(headers(cookie)), JsonNode.class);
            assertThat(initialized.getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        return cookie;
    }

    JsonNode post(String cookie, String suffix, String name, String type, byte[] bytes, int status) {
        var body = new LinkedMultiValueMap<String, Object>();
        var fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.parseMediaType(type));
        body.add("file", new HttpEntity<>(new ByteArrayResource(bytes) {
            @Override public String getFilename() { return name; }
        }, fileHeaders));
        var response = exchange(cookie, POST, suffix, body, JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody().path("success").asBoolean()).isEqualTo(status == 201);
        return response.getBody().path("data");
    }

    JsonNode json(String cookie, HttpMethod method, String suffix, int status) {
        var response = exchange(cookie, method, suffix, null, JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody().path("success").asBoolean()).isEqualTo(status == 200);
        return response.getBody().path("data");
    }

    private HttpHeaders headers(String cookie) {
        var headers = new HttpHeaders();
        if (cookie != null) headers.set(HttpHeaders.COOKIE, cookie);
        return headers;
    }

    <T> ResponseEntity<T> exchange(String cookie, HttpMethod method, String suffix, Object body, Class<T> type) {
        var headers = headers(cookie);
        if (body != null) headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return client.exchange(PATH + suffix, method, new HttpEntity<>(body, headers), type);
    }
}

class ResumeIntegrationTest extends ResumeStorageContract {
    @TempDir
    static Path files;

    @DynamicPropertySource
    static void localDirectory(DynamicPropertyRegistry properties) {
        properties.add("app.resume.directory", files::toString);
    }

    @Override
    long countFiles() throws IOException {
        try (var objects = Files.list(files)) {
            return objects.count();
        }
    }
}
