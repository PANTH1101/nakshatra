package com.nakshatra.resume.parsing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.http.HttpMethod.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.nakshatra.auth.SessionTestClient;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.resume.parsing.config.ResumeParsingSettings;
import com.nakshatra.resume.parsing.config.GeminiResumeSettings;
import com.nakshatra.resume.parsing.config.GeminiLoopback;
import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractionException;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractionResult;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractor;
import com.nakshatra.resume.parsing.repository.ResumeParseJobRepository;
import com.nakshatra.resume.parsing.service.ResumeCandidateGenerator;
import com.nakshatra.resume.parsing.service.GeminiResumeDraftGenerator;
import com.nakshatra.resume.parsing.service.GeminiResumeDraftGeneratorTest;
import com.nakshatra.resume.parsing.service.ResumeGenerationException;
import com.nakshatra.resume.parsing.service.ResumeParsingService;
import com.nakshatra.resume.parsing.service.ResumeParsingWorker;
import com.nakshatra.resume.service.ResumeStorageException;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validator;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.resume.parsing.worker-enabled=false", "app.resume.parsing.max-attempts=3",
        "app.resume.parsing.provider=gemini",
        "logging.level.com.nakshatra.resume.parsing.service.ResumeParsingWorker=INFO",
        "logging.level.com.nakshatra.resume.parsing.ResumeParsingTiming=INFO"})
class ResumeParsingIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @TempDir
    static Path storage;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
        properties.add("app.resume.directory", storage::toString);
    }

    @Autowired TestRestTemplate client;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean ResumeParseJobRepository jobs;
    @Autowired EntityManager entityManager;
    @Autowired ResumeParsingService parsing;
    @Autowired ResumeParsingWorker worker;
    @Autowired ResumeParsingSettings settings;
    @MockitoBean ResumeTextExtractor extractor;
    @MockitoBean ResumeCandidateGenerator generator;
    @MockitoBean(name = "resumeGeminiClient") Client unusedProviderClient;
    @Autowired ObjectMapper mapper;
    @Autowired Validator validator;

    private static final String RAW_TEXT = "SYNTHETIC_PRIVATE_TEXT_EXCLUDED";
    private static final ResumeCandidateDraft DRAFT = new ResumeCandidateDraft(
            null, null, null, null, null, List.of("Java"), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    private static final String PROFILE = "/api/v1/applicant/profile";
    private static final String REVIEW_NAME = """
            {"selectedFields":["FULL_NAME"],"values":{"fullName":"Applicant edited"}}
            """;

    @BeforeEach
    void prepare() {
        jdbc.update("DELETE FROM app.resume_parse_jobs");
        SessionTestClient.configure(client);
        when(extractor.extract(any(), any(), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new ResumeTextExtractionResult(RAW_TEXT, 1, RAW_TEXT.length());
        });
        when(generator.generate(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return DRAFT;
        });
    }

    @Test
    void acceptsReusesAndPublishesAPrivateStructuredDraft() {
        var owner = login(Role.APPLICANT);
        var source = source(owner);
        var first = request(owner, POST, source.parses(), 202);
        UUID id = id(first);
        assertThat(first.getHeaders().getLocation().toString()).isEqualTo(source.job(id));
        assertThat(request(owner, GET, source.job(id), 200).getHeaders().getCacheControl()).contains("no-store");
        assertThat(status(source, id)).isEqualTo("QUEUED");
        assertThat(id(request(owner, POST, source.parses(), 202))).isEqualTo(id);
        worker.runOnce();
        var ready = request(owner, GET, source.job(id), 200).getBody().path("data");
        assertThat(ready.path("status").asText()).isEqualTo("READY_FOR_REVIEW");
        assertThat(ready.at("/candidateDraft/skills/0").asText()).isEqualTo("Java");
        assertThat(ready.toString()).doesNotContain(RAW_TEXT, "leaseToken", "objectKey");
        assertThat(jdbc.queryForObject("SELECT candidate_draft::text FROM app.resume_parse_jobs WHERE id = ?",
                String.class, id)).doesNotContain(RAW_TEXT);
        assertThat(id(request(owner, POST, source.parses(), 202))).isEqualTo(id);
        verify(extractor).extract(owner.id(), source.resume(), source.version());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app.applicant_skills WHERE user_id = ?",
                Integer.class, owner.id())).isZero();
    }

    @Test
    void scopesEveryOperationToTheOwnerAndExactVersion() {
        var owner = login(Role.APPLICANT);
        var other = login(Role.APPLICANT);
        var recruiter = login(Role.RECRUITER);
        var source = source(owner);
        var otherSource = source(other);
        var sameResumeOtherVersion = new Source(owner, source.resume(), insertVersion(source.resume(), 2));
        UUID id = id(request(owner, POST, source.parses(), 202));

        request(null, POST, source.parses(), 401);
        request(recruiter, POST, source.parses(), 403);
        request(other, POST, source.parses(), 404);
        request(other, GET, source.job(id), 404);
        request(other, DELETE, source.job(id), 404);
        request(owner, GET, sameResumeOtherVersion.job(id), 404);
        request(owner, DELETE, sameResumeOtherVersion.job(id), 404);
        request(owner, POST, new Source(owner, source.resume(), UUID.randomUUID()).parses(), 404);
        request(owner, POST, new Source(owner, source.resume(), otherSource.version()).parses(), 404);
        var untrusted = new TestRestTemplate().exchange(client.getRootUri() + source.job(id), DELETE,
                new HttpEntity<>(headers(owner)), JsonNode.class);
        assertThat(untrusted.getStatusCode().value()).isEqualTo(403);
        assertThat(status(source, id)).isEqualTo("QUEUED");
    }

    @Test
    void concurrentStartsReturnOneJobAndOnlyOneWorkerCanClaimIt() throws Exception {
        var source = source(login(Role.APPLICANT));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(1);
            var one = pool.submit(() -> { ready.await(); return id(request(source.owner(), POST, source.parses(), 202)); });
            var two = pool.submit(() -> { ready.await(); return id(request(source.owner(), POST, source.parses(), 202)); });
            ready.countDown();
            UUID id = one.get(10, TimeUnit.SECONDS);
            assertThat(two.get(10, TimeUnit.SECONDS)).isEqualTo(id);
            var claimStart = new CountDownLatch(1);
            var first = pool.submit(() -> { claimStart.await(); return claim(); });
            var second = pool.submit(() -> { claimStart.await(); return claim(); });
            claimStart.countDown();
            var claims = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(claims.stream().flatMap(java.util.Optional::stream).map(ResumeParseJobRepository.Claim::jobId))
                    .containsExactly(id);
        }
    }

    @Test
    void discardingProcessingOrReadyJobsClearsDraftsAndFencesResults() {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        var claim = claim().orElseThrow();
        request(source.owner(), DELETE, source.job(id), 200);
        request(source.owner(), DELETE, source.job(id), 200);
        assertThat(parsing.publish(claim, DRAFT)).isFalse();
        assertThat(status(source, id)).isEqualTo("DISCARDED");
        UUID replacement = id(request(source.owner(), POST, source.parses(), 202));
        assertThat(replacement).isNotEqualTo(id);
        worker.runOnce();
        request(source.owner(), DELETE, source.job(replacement), 200);
        assertThat(candidate(replacement)).isNull();
    }

    @Test
    void reclaimsExpiredLeasesAndRejectsStaleCompletion() {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        var old = claim().orElseThrow();
        assertThat(claim()).isEmpty();
        expireLease(id);
        assertThat(parsing.publish(old, DRAFT)).isFalse();
        var fresh = claim().orElseThrow();
        assertThat(fresh.leaseToken()).isNotEqualTo(old.leaseToken());
        assertThat(fresh.attemptCount()).isEqualTo(2);
        assertThat(parsing.publish(old, DRAFT)).isFalse();
        assertThat(parsing.publish(fresh, DRAFT)).isTrue();
        assertThat(status(source, id)).isEqualTo("READY_FOR_REVIEW");
    }

    @Test
    void exhaustedLeasesBecomeFailedWithoutAFourthClaim() {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        claim().orElseThrow();
        expireLease(id);
        claim().orElseThrow();
        expireLease(id);
        var last = claim().orElseThrow();
        expireLease(id);
        worker.runOnce();
        assertThat(status(source, id)).isEqualTo("FAILED");
        assertThat(failure(source, id)).isEqualTo("LEASE_EXHAUSTED");
        assertThat(parsing.publish(last, DRAFT)).isFalse();
    }

    @Test
    void retriesStorageFailuresWithBackoffThenStopsAtTheAttemptLimit() {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        when(extractor.extract(any(), any(), any()))
                .thenThrow(new ResumeStorageException(new IOException(RAW_TEXT)));
        worker.runOnce();
        assertThat(status(source, id)).isEqualTo("QUEUED");
        assertThat(claim()).isEmpty();
        jdbc.update("UPDATE app.resume_parse_jobs SET next_attempt_at = now() WHERE id = ?", id);
        worker.runOnce();
        assertThat(status(source, id)).isEqualTo("QUEUED");
        jdbc.update("UPDATE app.resume_parse_jobs SET next_attempt_at = now() WHERE id = ?", id);
        worker.runOnce();
        assertThat(status(source, id)).isEqualTo("FAILED");
        assertThat(failure(source, id)).isEqualTo("STORAGE_UNAVAILABLE");
        assertThat(claim()).isEmpty();
        verify(extractor, times(3)).extract(any(), any(), any());
    }

    @Test
    void recordsPermanentExtractionErrorsWithoutRetry() {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        when(extractor.extract(any(), any(), any()))
                .thenThrow(new ResumeTextExtractionException(ResumeTextExtractionException.Reason.NO_TEXT));
        worker.runOnce();
        assertThat(status(source, id)).isEqualTo("FAILED");
        assertThat(failure(source, id)).isEqualTo("NO_TEXT");
        assertThat(claim()).isEmpty();
        verifyNoInteractions(generator);
    }

    @Test
    void expiryPurgesReadyDataAndPreventsLatePublication() {
        var source = source(login(Role.APPLICANT));
        UUID first = id(request(source.owner(), POST, source.parses(), 202));
        worker.runOnce();
        assertThat(candidate(first)).isNotNull();
        expireDraft(first);
        worker.runOnce();
        assertThat(status(source, first)).isEqualTo("EXPIRED");
        assertThat(candidate(first)).isNull();
        request(source.owner(), DELETE, source.job(first), 409);
        UUID second = id(request(source.owner(), POST, source.parses(), 202));
        var claim = claim().orElseThrow();
        expireDraft(second);
        assertThat(parsing.publish(claim, DRAFT)).isFalse();
        assertThat(status(source, second)).isEqualTo("EXPIRED");
    }

    @Test
    void deletionDuringExtractionCascadesJobAndNeverPublishesDraft() throws Exception {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        var entered = new CountDownLatch(1);
        var complete = new CountDownLatch(1);
        when(extractor.extract(any(), any(), any())).thenAnswer(invocation -> {
            entered.countDown();
            if (!complete.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test wakeup timed out");
            return new ResumeTextExtractionResult(RAW_TEXT, 1, RAW_TEXT.length());
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var running = pool.submit(worker::runOnce);
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(status(source, id)).isEqualTo("PROCESSING");
                request(source.owner(), DELETE, source.resumePath(), 200);
            } finally {
                complete.countDown();
            }
            running.get(10, TimeUnit.SECONDS);
        }
        assertThat(jobs.find(source.version(), id)).isEmpty();
        request(source.owner(), GET, source.job(id), 404);
    }

    @Test
    void confirmsEditedSelectionsAndPreservesEveryOtherProfileValue() {
        var owner = login(Role.APPLICANT);
        var source = source(owner);
        var original = updateProfile(owner, """
                {"fullName":"Original","phoneNumber":"+15551234567","headline":"Headline","summary":"Summary",
                 "location":"Original location","city":"Pune","state":"MH","country":"India",
                 "linkedinUrl":"https://linkedin.com/in/example","githubUrl":"https://github.com/example",
                 "portfolioUrl":"https://example.com/portfolio","skills":["Old"],
                 "education":[{"institution":"School","degree":"Degree","startDate":"2019-01-01"}],
                 "workExperience":[{"employer":"Company","title":"Engineer"}],
                 "projects":[{"name":"Project","url":"https://example.com/project"}]}
                """);
        var ready = ready(source);
        assertThat(ready.revision()).isEqualTo(1L);
        var response = confirm(owner, source, ready, """
                {"selectedFields":["FULL_NAME","SKILLS","LINKEDIN_URL"],
                 "values":{"fullName":"Edited by applicant","skills":["Kotlin","PostgreSQL"],
                           "linkedinUrl":"https://linkedin.com/in/updated"}}
                """, 200);
        var expected = (com.fasterxml.jackson.databind.node.ObjectNode) original.deepCopy();
        expected.put("fullName", "Edited by applicant");
        expected.putArray("skills").add("Kotlin").add("PostgreSQL");
        expected.put("linkedinUrl", "https://linkedin.com/in/updated");
        assertThat(response.getBody().path("data")).isEqualTo(expected);
        assertThat(profile(owner)).isEqualTo(expected);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(status(source, ready.id())).isEqualTo("CONFIRMED");
        assertThat(candidate(ready.id())).isNull();
        assertThat(jobs.find(source.version(), ready.id()).orElseThrow().profileRevision()).isNull();
        confirm(owner, source, ready, REVIEW_NAME, 409);
        assertThat(profile(owner)).isEqualTo(expected);
    }

    @Test
    void appliesAllSupportedSectionsWithExistingProfileValidation() {
        var source = source(login(Role.APPLICANT));
        updateProfile(source.owner(), "{\"skills\":[\"Previously saved\"]}");
        var ready = ready(source);
        var updated = confirm(source.owner(), source, ready, """
                {"selectedFields":["PHONE_NUMBER","LOCATION","SUMMARY","EDUCATION","WORK_EXPERIENCE",
                  "PROJECTS","GITHUB_URL","PORTFOLIO_URL","SKILLS"],
                 "values":{"phoneNumber":"+919876543210","location":"Pune","summary":"Edited summary",
                           "education":[{"institution":"Institute","startDate":"2020-06-01","endDate":"2024-06-01"}],
                           "workExperience":[{"employer":"Studio","title":"Developer"}],
                           "projects":[{"name":"Project","url":"https://example.com"}],
                           "githubUrl":"https://github.com/sample","portfolioUrl":"https://example.com",
                           "skills":[]}}
                """, 200).getBody().path("data");
        assertThat(updated.path("phoneNumber").asText()).isEqualTo("+919876543210");
        assertThat(updated.path("location").asText()).isEqualTo("Pune");
        assertThat(updated.path("summary").asText()).isEqualTo("Edited summary");
        assertThat(updated.at("/education/0/institution").asText()).isEqualTo("Institute");
        assertThat(updated.at("/workExperience/0/employer").asText()).isEqualTo("Studio");
        assertThat(updated.at("/projects/0/name").asText()).isEqualTo("Project");
        assertThat(updated.path("skills").isEmpty()).isTrue();
        assertThat(updated.path("githubUrl").asText()).isEqualTo("https://github.com/sample");
        assertThat(updated.path("portfolioUrl").asText()).isEqualTo("https://example.com");
    }

    @Test
    void rejectsMissingInvalidAndUnsupportedReviewValuesWithoutChangingState() {
        var source = source(login(Role.APPLICANT));
        var ready = ready(source);
        var before = profile(source.owner());
        for (String invalid : List.of(
                "{\"selectedFields\":[],\"values\":{}}",
                "{\"selectedFields\":[\"FULL_NAME\"],\"values\":{}}",
                "{\"selectedFields\":[\"FULL_NAME\"],\"values\":{\"fullName\":\"  \"}}",
                "{\"selectedFields\":[\"FULL_NAME\"],\"values\":{\"fullName\":\"Name\",\"phoneNumber\":\"123\"}}",
                "{\"selectedFields\":[\"PHONE_NUMBER\"],\"values\":{\"phoneNumber\":\"abc\"}}",
                "{\"selectedFields\":[\"EDUCATION\"],\"values\":{\"education\":[{\"institution\":\"School\",\"startDate\":\"2022-01-01\",\"endDate\":\"2020-01-01\"}]}}",
                "{\"selectedFields\":[\"PROJECTS\"],\"values\":{\"projects\":[{\"name\":\"Project\",\"url\":\"javascript:invalid\"}]}}",
                "{\"selectedFields\":[\"SKILLS\"],\"values\":{\"skills\":[null]}}",
                "{\"selectedFields\":[\"FULL_NAME\"],\"values\":{\"fullName\":\"Name\",\"email\":\"other@example.com\"}}",
                "{\"selectedFields\":[\"CERTIFICATIONS\"],\"values\":{}}")) {
            confirm(source.owner(), source, ready, invalid, 400);
        }
        request(source.owner(), POST, source.job(ready.id()) + "/confirm", "{\"changes\":" + REVIEW_NAME + "}", 400);
        assertThat(profile(source.owner())).isEqualTo(before);
        assertThat(status(source, ready.id())).isEqualTo("READY_FOR_REVIEW");
    }

    @Test
    void confirmationUsesApplicantRoleCsrfOwnershipAndExactPath() {
        var source = source(login(Role.APPLICANT));
        var other = login(Role.APPLICANT);
        var recruiter = login(Role.RECRUITER);
        var wrongResume = source(source.owner());
        var wrongVersion = new Source(source.owner(), source.resume(), insertVersion(source.resume(), 2));
        var ready = ready(source);
        confirm(null, source, ready, REVIEW_NAME, 401);
        confirm(recruiter, source, ready, REVIEW_NAME, 403);
        confirm(other, source, ready, REVIEW_NAME, 404);
        confirm(source.owner(), wrongResume, ready, REVIEW_NAME, 404);
        confirm(source.owner(), wrongVersion, ready, REVIEW_NAME, 404);
        var mixedPath = new Source(source.owner(), wrongResume.resume(), source.version());
        confirm(source.owner(), mixedPath, ready, REVIEW_NAME, 404);
        var headers = headers(source.owner());
        headers.setContentType(MediaType.APPLICATION_JSON);
        var blocked = new TestRestTemplate().exchange(client.getRootUri() + source.job(ready.id()) + "/confirm",
                POST, new HttpEntity<>(reviewBody(ready, REVIEW_NAME), headers), JsonNode.class);
        assertThat(blocked.getStatusCode().value()).isEqualTo(403);
        assertThat(status(source, ready.id())).isEqualTo("READY_FOR_REVIEW");
    }

    @Test
    void rejectsExpiredDiscardedFailedAndQueuedJobs() {
        var source = source(login(Role.APPLICANT));
        var expired = ready(source);
        expireDraft(expired.id());
        confirm(source.owner(), source, expired, REVIEW_NAME, 409);
        var discarded = ready(source);
        request(source.owner(), DELETE, source.job(discarded.id()), 200);
        confirm(source.owner(), source, discarded, REVIEW_NAME, 409);

        UUID queued = id(request(source.owner(), POST, source.parses(), 202));
        var unavailable = new Review(queued, 0);
        confirm(source.owner(), source, unavailable, REVIEW_NAME, 409);
        when(extractor.extract(any(), any(), any()))
                .thenThrow(new ResumeTextExtractionException(ResumeTextExtractionException.Reason.NO_TEXT));
        worker.runOnce();
        assertThat(status(source, queued)).isEqualTo("FAILED");
        confirm(source.owner(), source, unavailable, REVIEW_NAME, 409);
        assertThat(profile(source.owner()).path("fullName").isNull()).isTrue();
    }

    @Test
    void rejectsRevisionSubstitutionAndAConcurrentCollectionEditEvenIfRestored() {
        var source = source(login(Role.APPLICANT));
        updateProfile(source.owner(), "{\"skills\":[\"Original\"]}");
        var ready = ready(source);
        updateProfile(source.owner(), "{\"skills\":[\"New skill\"]}");
        var afterEdit = updateProfile(source.owner(), "{\"skills\":[\"Original\"]}");
        confirm(source.owner(), source, ready, REVIEW_NAME, 409);
        confirm(source.owner(), source, new Review(ready.id(), ready.revision() + 2), REVIEW_NAME, 409);
        assertThat(profile(source.owner())).isEqualTo(afterEdit);
        assertThat(status(source, ready.id())).isEqualTo("READY_FOR_REVIEW");
        assertThat(candidate(ready.id())).isNotNull();
    }

    @Test
    void twoConcurrentConfirmationsAllowExactlyOneCommit() throws Exception {
        var source = source(login(Role.APPLICANT));
        var ready = ready(source);
        var go = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> { go.await(); return sendConfirmation(source.owner(), source, ready, REVIEW_NAME); });
            var second = pool.submit(() -> { go.await(); return sendConfirmation(source.owner(), source, ready, REVIEW_NAME); });
            go.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS).getStatusCode().value(),
                    second.get(10, TimeUnit.SECONDS).getStatusCode().value())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(profile(source.owner()).path("fullName").asText()).isEqualTo("Applicant edited");
        assertThat(revision(source.owner())).isEqualTo(ready.revision() + 1);
    }

    @Test
    void confirmationAndDeletionSerializeThroughTheApplicantLock() throws Exception {
        var source = source(login(Role.APPLICANT));
        var ready = ready(source);
        var transitioning = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        doAnswer(invocation -> {
            transitioning.countDown();
            if (!proceed.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test transition timed out");
            return invocation.callRealMethod();
        }).when(jobs).confirm(source.version(), ready.id(), ready.revision());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var confirmation = pool.submit(() -> confirm(source.owner(), source, ready, REVIEW_NAME, 200));
            try {
                assertThat(transitioning.await(10, TimeUnit.SECONDS)).isTrue();
                var deletion = pool.submit(() -> request(source.owner(), DELETE, source.resumePath(), 200));
                proceed.countDown();
                confirmation.get(10, TimeUnit.SECONDS);
                deletion.get(10, TimeUnit.SECONDS);
            } finally {
                proceed.countDown();
            }
        }
        assertThat(jobs.find(source.version(), ready.id())).isEmpty();
        assertThat(profile(source.owner()).path("fullName").asText()).isEqualTo("Applicant edited");
        confirm(source.owner(), source, ready, REVIEW_NAME, 404);
    }

    @Test
    void aCommittedDeletionMarkerBlocksConfirmationBeforeStorageCleanup() {
        var source = source(login(Role.APPLICANT));
        var ready = ready(source);
        jdbc.update("UPDATE app.resumes SET deletion_pending = true WHERE id = ?", source.resume());
        confirm(source.owner(), source, ready, REVIEW_NAME, 404);
        assertThat(revision(source.owner())).isEqualTo(ready.revision());
        assertThat(candidate(ready.id())).isNotNull();
    }

    @Test
    void rollsBackFlushedProfileChangesWhenJobTransitionFails() {
        var source = source(login(Role.APPLICANT));
        var ready = ready(source);
        doAnswer(invocation -> {
            entityManager.flush();
            assertThat(revision(source.owner())).isEqualTo(ready.revision() + 1);
            return false;
        }).when(jobs).confirm(source.version(), ready.id(), ready.revision());
        confirm(source.owner(), source, ready, REVIEW_NAME, 409);
        assertThat(revision(source.owner())).isEqualTo(ready.revision());
        assertThat(profile(source.owner()).path("fullName").isNull()).isTrue();
        assertThat(status(source, ready.id())).isEqualTo("READY_FOR_REVIEW");
    }

    @Test
    void rollsBackJobConfirmationWhenProfileDatabaseWriteFails() {
        var source = source(login(Role.APPLICANT));
        var ready = ready(source);
        jdbc.execute("""
                ALTER TABLE app.applicant_profiles ADD CONSTRAINT test_confirmation_flush_failure
                CHECK (full_name IS DISTINCT FROM 'Reject test profile')
                """);
        try {
            confirm(source.owner(), source, ready, REVIEW_NAME.replace("Applicant edited", "Reject test profile"), 500);
            assertThat(status(source, ready.id())).isEqualTo("READY_FOR_REVIEW");
            assertThat(candidate(ready.id())).isNotNull();
            assertThat(revision(source.owner())).isEqualTo(ready.revision());
        } finally {
            jdbc.execute("ALTER TABLE app.applicant_profiles DROP CONSTRAINT test_confirmation_flush_failure");
        }
    }

    private record Review(UUID id, long revision) {}

    private Review ready(Source source) {
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        worker.runOnce();
        var result = request(source.owner(), GET, source.job(id), 200).getBody().path("data");
        assertThat(result.path("status").asText()).isEqualTo("READY_FOR_REVIEW");
        assertThat(result.path("profileRevision").isIntegralNumber()).isTrue();
        return new Review(id, result.path("profileRevision").asLong());
    }

    private ResponseEntity<JsonNode> confirm(Browser browser, Source source, Review review, String changes, int status) {
        var response = sendConfirmation(browser, source, review, changes);
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        return response;
    }

    private ResponseEntity<JsonNode> sendConfirmation(Browser browser, Source source, Review review, String changes) {
        return send(browser, POST, source.job(review.id()) + "/confirm", reviewBody(review, changes));
    }

    private String reviewBody(Review review, String changes) {
        return "{\"expectedProfileRevision\":" + review.revision() + ",\"changes\":" + changes + "}";
    }

    private JsonNode profile(Browser owner) {
        return request(owner, GET, PROFILE, 200).getBody().path("data");
    }

    private long revision(Browser owner) {
        return jdbc.queryForObject("SELECT revision FROM app.applicant_profiles WHERE user_id = ?", Long.class, owner.id());
    }

    private JsonNode updateProfile(Browser owner, String body) {
        return request(owner, PUT, PROFILE, body, 200).getBody().path("data");
    }

    @Test
    void requiresPerJobConsentAndDiscardsAnOldUnconsentedJob() {
        var source = source(login(Role.APPLICANT));
        assertThat(send(source.owner(), POST, source.parses(), null).getStatusCode().value()).isEqualTo(400);
        var old = jobs.start(source.version(), Duration.ofHours(1), false);
        worker.runOnce();
        assertThat(failure(source, old.id())).isEqualTo("CONSENT_REQUIRED");
        verifyNoInteractions(extractor, generator);
        var parked = jobs.start(source.version(), Duration.ofHours(1), false);
        assertThat(ready(source).id()).isNotEqualTo(parked.id());
        assertThat(status(source, parked.id())).isEqualTo("DISCARDED");
    }

    @Test
    void retriesProviderFailureAndConfirmsDecodedCandidateWithExplicitSelections() {
        var source = source(login(Role.APPLICANT));
        updateProfile(source.owner(), "{\"headline\":\"Preserve headline\",\"skills\":[\"Previous\"]}");
        var model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException(
                new com.google.genai.errors.ApiException(429, "quota", "private")))
                .thenReturn(GeminiResumeDraftGeneratorTest.response(
                        "{\"fullName\":\"Sample Applicant\",\"skills\":[\"Java\"]}", "STOP"));
        var realGenerator = new GeminiResumeDraftGenerator(model,
                new GeminiResumeSettings("gemini-3.1-flash-lite", Duration.ofSeconds(2), 1000, 4096, 512, 1, 0.1),
                mapper, validator, new SimpleMeterRegistry());
        when(generator.generate(any())).thenAnswer(call -> realGenerator.generate(call.getArgument(0)));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        worker.runOnce();
        assertThat(status(source, id)).isEqualTo("QUEUED");
        assertThat(profile(source.owner()).path("fullName").isNull()).isTrue();
        jdbc.update("UPDATE app.resume_parse_jobs SET next_attempt_at = clock_timestamp() WHERE id = ?", id);
        worker.runOnce();
        var data = request(source.owner(), GET, source.job(id), 200).getBody().path("data");
        assertThat(data.path("status").asText()).isEqualTo("READY_FOR_REVIEW");
        assertThat(data.at("/candidateDraft/fullName").asText()).isEqualTo("Sample Applicant");
        var confirmed = confirm(source.owner(), source, new Review(id, data.path("profileRevision").asLong()), """
                {"selectedFields":["FULL_NAME"],"values":{"fullName":"Sample Applicant"}}
                """, 200).getBody().path("data");
        assertThat(confirmed.path("headline").asText()).isEqualTo("Preserve headline");
        assertThat(confirmed.at("/skills/0").asText()).isEqualTo("Previous");
        verify(model, times(2)).call(any(Prompt.class));
    }

    @Test
    void terminalGenerationFailureLeavesProfileAndDraftUntouched() {
        var source = source(login(Role.APPLICANT));
        var original = profile(source.owner());
        when(generator.generate(any())).thenThrow(new ResumeGenerationException(ResumeParseFailure.INVALID_PROVIDER_OUTPUT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        worker.runOnce();
        assertThat(failure(source, id)).isEqualTo("INVALID_PROVIDER_OUTPUT");
        assertThat(candidate(id)).isNull();
        assertThat(profile(source.owner())).isEqualTo(original);
    }

    @Test
    void preservesValidatedProjectsAndPublishesOnlySafeWarnings(CapturedOutput output) {
        var source = source(login(Role.APPLICANT));
        updateProfile(source.owner(), """
                {"headline":"Preserve headline","phoneNumber":"+12025550199",
                 "projects":[{"name":"Preserve project","url":"https://example.org/original"}]}
                """);
        var model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenReturn(GeminiResumeDraftGeneratorTest.response("""
                {"fullName":"Synthetic candidate","phoneNumber":"invalid-personal-contact",
                 "projects":[{"name":"First","url":"github.com/fixture/one"},
                             {"name":"Second","url":"github.com/fixture/two"},
                             {"name":"Third","url":"javascript:private-provider-value"}]}
                """, "STOP"));
        var real = new GeminiResumeDraftGenerator(model,
                new GeminiResumeSettings("gemini-3.1-flash-lite", Duration.ofSeconds(2), 1000, 4096, 512, 1, 0.1),
                mapper, validator, new SimpleMeterRegistry());
        when(generator.generate(any())).thenAnswer(call -> real.generate(call.getArgument(0)));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        worker.runOnce();

        var job = request(source.owner(), GET, source.job(id), 200).getBody().path("data");
        assertThat(job.path("status").asText()).isEqualTo("READY_FOR_REVIEW");
        var draft = job.path("candidateDraft");
        assertThat(draft.at("/projects/0/url").asText()).isEqualTo("https://github.com/fixture/one");
        assertThat(draft.at("/projects/1/url").asText()).isEqualTo("https://github.com/fixture/two");
        assertThat(draft.at("/projects/2/url").isNull()).isTrue();
        assertThat(draft.path("warnings").size()).isEqualTo(3);
        assertThat(draft.path("warnings").toString()).contains("HTTPS_ADDED", "FIELD_OMITTED", "PROJECT_URL", "PHONE_NUMBER")
                .doesNotContain("github.com", "invalid-personal-contact", "private-provider-value");
        assertThat(output.getAll()).contains("jobId=" + id + " attempt=1 stage=NORMALIZATION field=projects[].url",
                "constraint=WEB_URL action=FIELD_OMITTED finishReason=STOP retryable=false")
                .doesNotContain("github.com/fixture", "invalid-personal-contact", "private-provider-value", "Synthetic candidate");

        var review = new Review(id, job.path("profileRevision").asLong());
        var invalid = """
                {"selectedFields":["PROJECTS"],"values":{"projects":[{"name":"Keep strict validation","url":"github.com/fixture/one"}]}}
                """;
        confirm(source.owner(), source, review, invalid, 400);
        assertThat(status(source, id)).isEqualTo("READY_FOR_REVIEW");
        var updated = confirm(source.owner(), source, review, REVIEW_NAME, 200).getBody().path("data");
        assertThat(updated.path("phoneNumber").asText()).isEqualTo("+12025550199");
        assertThat(updated.at("/projects/0/url").asText()).isEqualTo("https://example.org/original");
        assertThat(updated.path("headline").asText()).isEqualTo("Preserve headline");
        assertThat(candidate(id)).isNull();
    }

    @Test
    void logsSafeStageAndFinishReasonForRejectedOutput(CapturedOutput output) {
        var source = source(login(Role.APPLICANT));
        var model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenReturn(GeminiResumeDraftGeneratorTest.response("""
                {"fullName":"private-response-content"}
                """, "MAX_TOKENS"));
        var real = new GeminiResumeDraftGenerator(model,
                new GeminiResumeSettings("gemini-3.1-flash-lite", Duration.ofSeconds(2), 1000, 4096, 512, 1, 0.1),
                mapper, validator, new SimpleMeterRegistry());
        when(generator.generate(any())).thenAnswer(call -> real.generate(call.getArgument(0)));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        worker.runOnce();
        assertThat(failure(source, id)).isEqualTo("INVALID_PROVIDER_OUTPUT");
        assertThat(output.getAll()).contains("jobId=" + id + " attempt=1 stage=ENVELOPE field=draft",
                "constraint=FINISH_REASON finishReason=MAX_TOKENS retryable=false code=INVALID_PROVIDER_OUTPUT")
                .doesNotContain("private-response-content");
    }

    @Test
    void generationCannotPublishAfterItsLeaseExpiresOrAfterResumeDeletion() {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        when(generator.generate(any())).thenAnswer(call -> {
            expireLease(id);
            return DRAFT;
        }).thenAnswer(call -> {
            request(source.owner(), DELETE, source.resumePath(), 200);
            return DRAFT;
        });
        worker.runOnce();
        assertThat(candidate(id)).isNull();
        worker.runOnce();
        request(source.owner(), GET, source.job(id), 404);
        assertThat(profile(source.owner()).path("fullName").isNull()).isTrue();
    }


    @ParameterizedTest
    @ValueSource(ints = {429, 503, 500, 0, -1})
    void retriesEachTransientProviderFailureWithOneWireRequestPerClaim(int firstStatus, CapturedOutput output) throws Exception {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        String hint = firstStatus == 429 ? "9" : firstStatus == 503 ? "0" : null;
        try (var loopback = new GeminiLoopback(mapper, validator, List.of(firstStatus, 200), hint)) {
            when(generator.generate(any())).thenAnswer(call -> loopback.generator().generate(call.getArgument(0)));
            worker.runOnce();
            assertThat(status(source, id)).isEqualTo("QUEUED");
            assertThat(jdbc.queryForObject("""
                    SELECT lease_token IS NULL AND lease_expires_at IS NULL
                        AND next_attempt_at > updated_at
                        AND next_attempt_at < updated_at + interval '2 minutes'
                    FROM app.resume_parse_jobs WHERE id = ?
                    """, Boolean.class, id)).isTrue();
            assertThat(loopback.requests()).isEqualTo(1);
            assertThat(loopback.dispatched()).isEqualTo(1);
            worker.runOnce();
            assertThat(loopback.requests()).isEqualTo(1);
            dueForRetry(id);
            worker.runOnce();
            assertThat(status(source, id)).isEqualTo("READY_FOR_REVIEW");
            assertThat(loopback.requests()).isEqualTo(2);
            assertThat(loopback.dispatched()).isEqualTo(2);
        }
        String category = switch (firstStatus) {
            case 429 -> "RATE_LIMITED status=429";
            case 503 -> "UPSTREAM_SERVICE_UNAVAILABLE status=503";
            case 500 -> "UPSTREAM_SERVER_ERROR status=500";
            case 0 -> "GENERATION_DEADLINE_EXCEEDED status=null";
            default -> "NETWORK_CONNECTION_FAILURE status=null";
        };
        assertThat(output.getAll()).contains("providerCategory=" + category,
                "timeoutMs=1000", "retryDelayMs=" + (firstStatus == 429 ? "9000" : "5000"),
                "providerRequestId=12345678-1234-1234-1234-123456789123",
                "inputTokens=15 outputTokens=6", "source=INITIAL_QUEUE", "source=SCHEDULED_RETRY",
                "outcome=RETRY_SCHEDULED", "stage=CLAIM_DB", "stage=LOCAL_CAPACITY_ACQUISITION",
                "stage=PROVIDER_CALL", "stage=FAILURE_TRANSACTION", "stage=CANDIDATE_PROCESSING",
                "stage=PUBLISH_TRANSACTION", "published=true")
                .doesNotContain("source=LEASE_RECOVERY", "private-provider-response-secret", "fake-loopback-key", RAW_TEXT);
    }

    @Test
    void distinguishesAnExpiredFailureWriteFromAScheduledRetry(CapturedOutput output) throws Exception {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        try (var loopback = new GeminiLoopback(mapper, validator, List.of(-1, 200), null)) {
            when(generator.generate(any())).thenAnswer(call -> {
                try {
                    return loopback.generator().generate(call.getArgument(0));
                } catch (ResumeGenerationException failure) {
                    expireLease(id);
                    throw failure;
                }
            });
            worker.runOnce();
            assertThat(status(source, id)).isEqualTo("PROCESSING");
            assertThat(loopback.dispatched()).isEqualTo(1);
            worker.runOnce();
            assertThat(status(source, id)).isEqualTo("READY_FOR_REVIEW");
            assertThat(loopback.dispatched()).isEqualTo(2);
        }
        assertThat(output.getAll()).contains("source=LEASE_RECOVERY", "outcome=FENCE_REJECTED",
                "providerCategory=NETWORK_CONNECTION_FAILURE status=null", "retryDelayMs=null")
                .doesNotContain("outcome=RETRY_SCHEDULED", RAW_TEXT, "fake-loopback-key");
    }

    @Test
    void exhaustsExactlyThreeOutboundRequests() throws Exception {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        try (var loopback = new GeminiLoopback(mapper, validator, List.of(503), "0")) {
            when(generator.generate(any())).thenAnswer(call -> loopback.generator().generate(call.getArgument(0)));
            for (int count = 1; count <= 3; count++) {
                worker.runOnce();
                assertThat(loopback.requests()).isEqualTo(count);
                dueForRetry(id);
            }
            worker.runOnce();
            assertThat(failure(source, id)).isEqualTo("PROVIDER_UNAVAILABLE");
            assertThat(loopback.requests()).isEqualTo(3);
            assertThat(loopback.dispatched()).isEqualTo(3);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 400, 201, 429})
    void terminatesPermanentOrOutOfWindowProviderFailures(int status, CapturedOutput output) throws Exception {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        try (var loopback = new GeminiLoopback(mapper, validator, List.of(status), status == 429 ? "3600" : null)) {
            when(generator.generate(any())).thenAnswer(call -> loopback.generator().generate(call.getArgument(0)));
            worker.runOnce();
            dueForRetry(id);
            worker.runOnce();
            assertThat(failure(source, id)).isEqualTo(status == 429 ? "PROVIDER_UNAVAILABLE"
                    : status == 201 ? "INVALID_PROVIDER_OUTPUT" : "PROVIDER_CONFIGURATION");
            assertThat(loopback.requests()).isEqualTo(1);
            assertThat(candidate(id)).isNull();
        }
        var category = switch (status) {
            case 401 -> "AUTHENTICATION_FAILURE";
            case 403 -> "ACCESS_DENIED";
            case 400 -> "PROVIDER_CONFIGURATION_FAILURE";
            case 429 -> "RATE_LIMITED";
            default -> "INVALID_RESPONSE";
        };
        assertThat(output.getAll()).contains("providerCategory=" + category, "retryDelayMs=null");
        if (status == 429) assertThat(output.getAll()).contains("retryAfterExceedsWindow=true");
    }

    @ParameterizedTest
    @ValueSource(strings = {"discard", "expire", "delete"})
    void doesNotDispatchAgainWhenWaitingJobBecomesIneligible(String action) throws Exception {
        var source = source(login(Role.APPLICANT));
        UUID id = id(request(source.owner(), POST, source.parses(), 202));
        try (var loopback = new GeminiLoopback(mapper, validator, List.of(503, 200), "0")) {
            when(generator.generate(any())).thenAnswer(call -> loopback.generator().generate(call.getArgument(0)));
            worker.runOnce();
            assertThat(status(source, id)).isEqualTo("QUEUED");
            switch (action) {
                case "discard" -> request(source.owner(), DELETE, source.job(id), 200);
                case "expire" -> expireDraft(id);
                case "delete" -> request(source.owner(), DELETE, source.resumePath(), 200);
                default -> throw new IllegalArgumentException("Unknown test action");
            }
            dueForRetry(id);
            worker.runOnce();
            assertThat(loopback.requests()).isEqualTo(1);
            if (action.equals("delete")) request(source.owner(), GET, source.job(id), 404);
            else assertThat(status(source, id)).isEqualTo(action.equals("discard") ? "DISCARDED" : "EXPIRED");
        }
    }

    private void dueForRetry(UUID id) {
        jdbc.update("UPDATE app.resume_parse_jobs SET next_attempt_at = now() WHERE id = ? AND status = 'QUEUED'", id);
    }

    private void expireLease(UUID id) {
        jdbc.update("UPDATE app.resume_parse_jobs SET lease_expires_at = now() - interval '1 second' WHERE id = ?", id);
    }

    private void expireDraft(UUID id) {
        jdbc.update("""
                UPDATE app.resume_parse_jobs SET created_at = now() - interval '2 hours',
                    expires_at = now() - interval '1 hour' WHERE id = ?
                """, id);
    }

    private java.util.Optional<ResumeParseJobRepository.Claim> claim() {
        return jobs.claim(settings.leaseDuration(), settings.maxAttempts());
    }

    private record Browser(UUID id, String cookie) {}

    private record Source(Browser owner, UUID resume, UUID version) {
        String resumePath() { return "/api/v1/applicant/resumes/" + resume; }
        String parses() { return resumePath() + "/versions/" + version + "/parses"; }
        String job(UUID id) { return parses() + "/" + id; }
    }

    private Browser login(Role role) {
        String email = UUID.randomUUID() + "@example.com";
        String password = UUID.randomUUID() + "Az1!";
        var user = new User(email, encoder.encode(password), UserStatus.ACTIVE);
        user.addRole(role);
        user.setEmailVerifiedAt(Instant.now());
        users.saveAndFlush(user);
        var login = client.postForEntity("/api/v1/auth/login", new LoginRequest(email, password), String.class);
        if (role == Role.APPLICANT) jdbc.update("INSERT INTO app.applicant_profiles (user_id) VALUES (?)", user.getId());
        return new Browser(user.getId(), SessionTestClient.cookie(login));
    }

    private Source source(Browser owner) {
        UUID resume = UUID.randomUUID();
        jdbc.update("INSERT INTO app.resumes (id, applicant_id, display_name) VALUES (?, ?, 'Fixture')", resume, owner.id());
        return new Source(owner, resume, insertVersion(resume, 1));
    }

    private UUID insertVersion(UUID resume, int number) {
        UUID version = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO app.resume_versions (id, resume_id, version_number, original_filename,
                    object_key, content_type, size_bytes, sha256)
                VALUES (?, ?, ?, 'fixture.pdf', ?, 'application/pdf', 1, repeat('0', 64))
                """, version, resume, number, UUID.randomUUID());
        return version;
    }

    private ResponseEntity<JsonNode> request(Browser browser, HttpMethod method, String path, int expected) {
        String body = method == POST && path.endsWith("/parses") ? "{\"consentVersion\":\"gemini-resume-v1\"}" : null;
        return request(browser, method, path, body, expected);
    }

    private ResponseEntity<JsonNode> request(Browser browser, HttpMethod method, String path, String body, int expected) {
        var response = send(browser, method, path, body);
        assertThat(response.getStatusCode().value()).isEqualTo(expected);
        return response;
    }

    private ResponseEntity<JsonNode> send(Browser browser, HttpMethod method, String path, String body) {
        var headers = headers(browser);
        if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
        return client.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private HttpHeaders headers(Browser browser) {
        var headers = new HttpHeaders();
        if (browser != null) headers.set(HttpHeaders.COOKIE, browser.cookie());
        return headers;
    }

    private UUID id(ResponseEntity<JsonNode> response) {
        return UUID.fromString(response.getBody().at("/data/id").asText());
    }

    private String status(Source source, UUID id) {
        return request(source.owner(), GET, source.job(id), 200).getBody().at("/data/status").asText();
    }

    private String failure(Source source, UUID id) {
        return request(source.owner(), GET, source.job(id), 200).getBody().at("/data/failureCode").asText();
    }

    private String candidate(UUID id) {
        return jdbc.queryForObject("SELECT candidate_draft::text FROM app.resume_parse_jobs WHERE id = ?", String.class, id);
    }
}
