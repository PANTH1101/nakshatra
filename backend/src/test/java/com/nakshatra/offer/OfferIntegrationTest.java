package com.nakshatra.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import com.nakshatra.application.retention.ApplicationPrivacyService;
import com.nakshatra.application.retention.ApplicationRetention;
import com.nakshatra.application.retention.ErasureRegister;
import com.nakshatra.application.service.ApplicationService;
import com.nakshatra.auth.SessionTestClient;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import com.nakshatra.interview.service.InterviewService;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.SalaryPeriod;
import com.nakshatra.job.service.RecruiterJobService;
import com.nakshatra.offer.dto.OfferRequest.*;
import com.nakshatra.offer.entity.OfferStatus;
import com.nakshatra.offer.entity.OfferTerms;
import com.nakshatra.offer.repository.OfferRepository;
import com.nakshatra.offer.service.OfferQueries;
import com.nakshatra.offer.service.OfferService;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DirtiesContext
@ActiveProfiles("test")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "app.rate-limit.enabled=true", "app.rate-limit.rules.offer-write.capacity=8",
    "app.rate-limit.rules.offer-write.refill-seconds=3600", "app.rate-limit.rules.login.capacity=100"})
class OfferIntegrationTest {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",pg::getJdbcUrl);
        registry.add("spring.datasource.username",pg::getUsername);
        registry.add("spring.datasource.password",pg::getPassword);
    }

    @Autowired JdbcTemplate db;
    @Autowired OfferService offers;
    @Autowired OfferQueries queries;
    @Autowired OfferRepository repository;
    @Autowired ApplicationService applications;
    @Autowired InterviewService interviews;
    @Autowired RecruiterJobService jobs;
    @Autowired ApplicationPrivacyService privacy;
    @Autowired ApplicationRetention retention;
    @Autowired ErasureRegister register;
    @Autowired TestRestTemplate client;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    static final OfferTerms TERMS = new OfferTerms(new BigDecimal("7500.00"),"INR",SalaryPeriod.MONTHLY,
            EmploymentType.FULL_TIME,LocalDate.of(2030,1,10),"Surat",List.of("Health"),"Private terms");
    private static final Revision FIRST = new Revision(0,2);
    private static final String APPLICANT = "/api/v1/applicant/offers";
    private static final String RECRUITER = "/api/v1/recruiter/offers";
    private final HttpClient http = HttpClient.newHttpClient();

    private UUID issue(OfferFixture.Parent p) {
        return offers.issue(p.recruiter(),p.job(),p.application(),new Issue(2,TERMS,null)).summary().id();
    }

    private String status(UUID application) {
        return db.queryForObject("SELECT status FROM app.job_applications WHERE id=?",String.class,application);
    }

    private int count(UUID application,String offerStatus) {
        return db.queryForObject("SELECT count(*) FROM app.offers WHERE application_id=? AND status=?",
                Integer.class,application,offerStatus);
    }

    private Instant clock() {
        return db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();
    }

    @Test
    void acceptCommitsOneHireEventWithoutShorteningPrivacyCutoff() {
        var p = OfferFixture.parent(db);
        var before = db.queryForObject("SELECT cutoff FROM app.application_access WHERE id=?",OffsetDateTime.class,p.application());
        var id = issue(p);
        var accepted = offers.respond(p.applicant(),id,FIRST,true);
        assertThat(accepted.summary().status()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(accepted.applicationStatus()).isEqualTo(ApplicationStatus.HIRED);
        assertThat(accepted.applicationRevision()).isEqualTo(3);
        assertThat(accepted.allowedActions()).isEmpty();
        assertThat(db.queryForList("""
                SELECT from_status,to_status,actor_role FROM app.job_application_status_history WHERE application_id=?
                """,p.application())).hasSize(1).first().satisfies(event ->
                assertThat(event).containsEntry("from_status","SHORTLISTED").containsEntry("to_status","HIRED")
                        .containsEntry("actor_role","APPLICANT"));
        assertThat(db.queryForObject("SELECT cutoff FROM app.application_access WHERE id=?",OffsetDateTime.class,p.application()))
                .isEqualTo(before);
        assertThatThrownBy(() -> offers.respond(p.applicant(),id,new Revision(1,3),false)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> applications.transition(new Scope(p.applicant(),null),p.application(),3,ApplicationStatus.WITHDRAWN))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void aFailedApplicationHistoryWriteRollsBackAcceptanceAndHiring() {
        var p = OfferFixture.parent(db);
        var id = issue(p);
        // Collide with the revision acceptance must write. The fixture does not call the offer service.
        db.update("""
                INSERT INTO app.job_application_status_history(application_id,sequence,actor_role,from_status,to_status,occurred_at)
                VALUES (?,3,'RECRUITER','SHORTLISTED','REJECTED',now())
                """,p.application());
        assertThatThrownBy(() -> offers.respond(p.applicant(),id,FIRST,true))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(status(p.application())).isEqualTo("SHORTLISTED");
        assertThat(count(p.application(),"PENDING")).isOne();
        assertThat(count(p.application(),"ACCEPTED")).isZero();
    }

    @Test
    void replacementAndExpiryRequireFreshAcceptanceAndKeepShortlist() {
        var p = OfferFixture.parent(db);
        var initial = issue(p);
        assertThatThrownBy(() -> offers.replace(p.recruiter(),initial,new Replacement(FIRST,TERMS,clock().minusSeconds(1))))
                .isInstanceOf(InvalidRequestException.class);
        assertThat(count(p.application(),"PENDING")).isOne();
        var replacement = offers.replace(p.recruiter(),initial,new Replacement(FIRST,TERMS,null));
        assertThat(replacement.summary().id()).isNotEqualTo(initial);
        assertThat(replacement.summary().revision()).isZero();
        assertThatThrownBy(() -> offers.respond(p.applicant(),initial,FIRST,true)).isInstanceOf(ConflictException.class);
        offers.respond(p.applicant(),replacement.summary().id(),FIRST,false);
        assertThat(status(p.application())).isEqualTo("SHORTLISTED");
        var old = clock().minusSeconds(60);
        var expired = repository.insert(p.application(),TERMS,old,old.plusSeconds(1));
        assertThat(queries.detail(p.candidate(),expired.id()).summary().status()).isEqualTo(OfferStatus.EXPIRED);
        assertThatThrownBy(() -> offers.respond(p.applicant(),expired.id(),FIRST,true)).isInstanceOf(ConflictException.class);
        var next = issue(p);
        assertThat(count(p.application(),"EXPIRED")).isOne();
        offers.withdraw(p.recruiter(),next,FIRST);
        assertThat(status(p.application())).isEqualTo("SHORTLISTED");
    }

    @Test
    void interviewAndOfferBothUseTheParentFence() throws Exception {
        var p = OfferFixture.parent(db);
        var slot = InterviewSlot.of(OffsetDateTime.now(ZoneOffset.UTC).plusDays(2).truncatedTo(ChronoUnit.MINUTES),"UTC",45);
        var round = new InterviewService.Offer(slot,InterviewMode.ONLINE,"Panel","https://room.example.invalid/room");
        List<Object> outcomes = race(() -> issue(p), () -> interviews.schedule(p.recruiter(),p.job(),p.application(),2,round));
        assertThat(outcomes.stream().filter(UUID.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(ConflictException.class::isInstance)).hasSize(1);
        assertThat(db.queryForObject("SELECT count(*) FROM app.interviews WHERE application_id=?",Integer.class,p.application())
                + count(p.application(),"PENDING")).isOne();
    }

    @Test
    void simultaneousIssueAndCompetingResponsesHaveOneWinnerEach() throws Exception {
        var p = OfferFixture.parent(db);
        var sends = race(() -> issue(p),() -> issue(p));
        assertThat(sends.stream().filter(ConflictException.class::isInstance)).hasSize(1);
        var id = sends.stream().filter(UUID.class::isInstance).map(UUID.class::cast).findFirst().orElseThrow();
        var decisions = race(() -> offers.respond(p.applicant(),id,FIRST,true),
                () -> offers.respond(p.applicant(),id,FIRST,false));
        assertThat(decisions.stream().filter(ConflictException.class::isInstance)).hasSize(1);
        assertThat(count(p.application(),"ACCEPTED") + count(p.application(),"DECLINED")).isOne();
        assertThat(status(p.application())).isEqualTo(count(p.application(),"ACCEPTED")==1 ? "HIRED" : "SHORTLISTED");
    }

    @Test
    void offerAcceptAndApplicationWithdrawalSerializeWithoutPartialEffects() throws Exception {
        var p = OfferFixture.parent(db);
        var id = issue(p);
        var outcomes = race(() -> offers.respond(p.applicant(),id,FIRST,true),
                () -> applications.transition(new Scope(p.applicant(),null),p.application(),2,ApplicationStatus.WITHDRAWN));
        assertThat(outcomes.stream().filter(ConflictException.class::isInstance)).hasSize(1);
        boolean hired = status(p.application()).equals("HIRED");
        assertThat(count(p.application(),hired ? "ACCEPTED" : "WITHDRAWN")).isOne();
        assertThat(count(p.application(),"PENDING")).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM app.job_application_status_history WHERE application_id=?",
                Integer.class,p.application())).isOne();
    }

    @Test
    void acceptedInterviewWithElapsedSlotStillBlocksOfferUntilOutcome() {
        var p = OfferFixture.parent(db);
        db.update("""
                INSERT INTO app.interviews(id,application_id,round_number,status,starts_at,ends_at,zone_id,mode,venue,
                    created_at,updated_at,revision)
                VALUES (gen_random_uuid(),?,1,'SCHEDULED',date_trunc('minute',now())-interval '2 hours',date_trunc('minute',now())-interval '1 hour',
                    'UTC','IN_PERSON','Room A',now()-interval '1 day',now()-interval '1 day',0)
                """,p.application());
        db.update("""
                UPDATE app.interviews SET status='ACCEPTED', revision=1, updated_at=created_at+interval '1 minute'
                WHERE application_id=?
                """,p.application());
        assertThatThrownBy(() -> issue(p)).isInstanceOf(ConflictException.class);
    }

    @Test
    void deadlineIsBoundedAndClosedListingCanStillIssueWithShortenedDefault() {
        var p = OfferFixture.parent(db,1);
        assertThatThrownBy(() -> offers.issue(p.recruiter(),p.job(),p.application(),
                new Issue(2,TERMS,clock().plus(31,ChronoUnit.DAYS)))).isInstanceOf(InvalidRequestException.class);
        var existing = issue(p);
        jobs.close(p.recruiter(),p.job(),0);
        assertThat(queries.detail(p.candidate(),existing).summary().status()).isEqualTo(OfferStatus.WITHDRAWN);
        var next = queries.detail(p.candidate(),issue(p));
        var cutoff = db.queryForObject("SELECT cutoff FROM app.application_access WHERE id=?",OffsetDateTime.class,p.application());
        assertThat(next.summary().expiresAt()).isEqualTo(cutoff.toInstant());
    }

    @Test
    void rejectionWithdrawalErasureAndRetentionApplyToProtectedOffers() {
        var rejected = OfferFixture.parent(db);
        var first = issue(rejected);
        applications.transition(new Scope(rejected.recruiter(),rejected.job()),rejected.application(),2,ApplicationStatus.REJECTED);
        assertThat(queries.detail(rejected.candidate(),first).summary().status()).isEqualTo(OfferStatus.WITHDRAWN);

        var withdrawn = OfferFixture.parent(db);
        var second = issue(withdrawn);
        applications.transition(new Scope(withdrawn.applicant(),null),withdrawn.application(),2,ApplicationStatus.WITHDRAWN);
        assertThat(queries.detail(withdrawn.manager(),second).summary().status()).isEqualTo(OfferStatus.WITHDRAWN);

        var hired = OfferFixture.parent(db);
        var accepted = issue(hired);
        offers.respond(hired.applicant(),accepted,FIRST,true);
        var approval = new ApplicationPrivacyService.Approval(UUID.randomUUID(),
                ApplicationPrivacyService.Scope.ACCOUNT_DELETION,UUID.randomUUID(),UUID.randomUUID());
        privacy.revoke(hired.recruiter(),register.register(hired.recruiter(),approval));
        assertThat(count(hired.application(),"ACCEPTED")).isZero();
        assertThat(status(hired.application())).isEqualTo("HIRED");

        var retained = OfferFixture.parent(db);
        var id = issue(retained);
        db.update("UPDATE app.job_application_attachments SET purge_after=now()-interval '1 second' WHERE application_id=?",
                retained.application());
        assertThatThrownBy(() -> queries.detail(retained.candidate(),id)).isInstanceOf(ResourceNotFoundException.class);
        retention.processBatch();
        assertThat(count(retained.application(),"PENDING")).isZero();
    }

    @Test
    void apiEnforcesPrivacySessionCsrfAndRateLimit() throws Exception {
        var p = OfferFixture.parent(db);
        var manager = login(p.recruiter());
        var candidate = login(p.applicant());
        var outsider = login(OfferFixture.user(db,"APPLICANT"));
        String nested = "/api/v1/recruiter/jobs/" + p.job() + "/applications/" + p.application() + "/offers";
        String issue = """
                {"expectedApplicationRevision":2,"terms":{"amount":"7500.00","currency":"INR","salaryPeriod":"MONTHLY",
                  "employmentType":"FULL_TIME","joiningDate":"2030-01-10","location":"Surat","additionalTerms":"Private terms"}}
                """;
        assertThat(call(manager,"GET",nested,null,true,200).path("canIssue").asBoolean()).isTrue();
        call(candidate,"POST",nested,issue,true,403);
        call(manager,"POST",nested,issue,false,403);
        call(manager,"POST",nested,issue.replace("\"amount\":","\"unknown\":"),true,400);
        var created = call(manager,"POST",nested,issue,true,201);
        String id = created.at("/summary/id").asText();
        assertThat(id).isNotBlank();
        assertThat(call(candidate,"GET",APPLICANT,null,true,200).toString()).doesNotContain("7500","Private terms");
        assertThat(call(candidate,"GET",APPLICANT+"/"+id,null,true,200).at("/terms/additionalTerms").asText())
                .isEqualTo("Private terms");
        call(null,"GET",APPLICANT+"/"+id,null,true,401);
        call(manager,"GET",APPLICANT+"/"+id,null,true,403);
        call(outsider,"GET",APPLICANT+"/"+id,null,true,404);
        call(candidate,"PATCH",APPLICANT+"/"+id+"/accept","{\"expectedRevision\":0,\"expectedApplicationRevision\":2}",true,200);
        assertThat(call(manager,"GET",RECRUITER+"/"+id,null,true,200).path("applicationStatus").asText()).isEqualTo("HIRED");
        int code = 0;
        for (int i=0; i<9 && code!=429; i++) code = request(manager,"POST",nested,issue,true).statusCode();
        assertThat(code).isEqualTo(429);
    }

    @Test
    void applicantHistoryAndApplicationStatusFilterUseOnlyTheApplicantsRows() throws Exception {
        var p = OfferFixture.parent(db);
        var outsider = OfferFixture.parent(db);
        var candidate = login(p.applicant());
        var stranger = login(outsider.applicant());
        UUID id = issue(p);
        UUID foreign = issue(outsider);
        String path = "/api/v1/applicant/applications/" + p.application() + "/offers";
        var history = call(candidate,"GET",path+"?page=0&size=1",null,true,200);
        assertThat(history.path("totalElements").asInt()).isOne();
        assertThat(history.at("/items/0/id").asText()).isEqualTo(id.toString());
        assertThat(history.toString()).doesNotContain(foreign.toString(),"7500","Private terms");
        call(stranger,"GET",path,null,true,404);
        call(null,"GET",path,null,true,401);
        call(candidate,"GET",path+"?status=PENDING",null,true,400);

        offers.respond(p.applicant(),id,FIRST,true);
        String filter = "/api/v1/applicant/applications?status=";
        var hired = call(candidate,"GET",filter+"HIRED",null,true,200);
        assertThat(hired.path("totalElements").asInt()).isOne();
        assertThat(hired.at("/items/0/status").asText()).isEqualTo("HIRED");
        assertThat(call(candidate,"GET",filter+"SHORTLISTED",null,true,200).path("totalElements").asInt()).isZero();
        assertThat(call(stranger,"GET",filter+"HIRED",null,true,200).path("totalElements").asInt()).isZero();
        call(candidate,"GET",filter+"UNKNOWN",null,true,400);
    }

    private List<Object> race(Callable<?> left, Callable<?> right) throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = executor.submit(() -> compete(start,left));
            var b = executor.submit(() -> compete(start,right));
            start.countDown();
            return List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
        }
    }

    private Object compete(CountDownLatch start, Callable<?> call) throws Exception {
        start.await();
        try { return call.call(); } catch (ConflictException conflict) { return conflict; }
    }

    private String login(UUID id) {
        String password = UUID.randomUUID() + "Az1!";
        db.update("UPDATE app.users SET password_hash=? WHERE id=?",encoder.encode(password),id);
        SessionTestClient.configure(client);
        var r = client.postForEntity("/api/v1/auth/login",new LoginRequest(id+"@example.invalid",password),String.class);
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        return SessionTestClient.cookie(r);
    }

    private JsonNode call(String cookie, String method, String path, String json, boolean csrf, int expected) throws Exception {
        var response = request(cookie,method,path,json,csrf);
        assertThat(response.statusCode()).as("%s %s",method,path).isEqualTo(expected);
        if (expected<300) assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        return mapper.readTree(response.body()).path("data");
    }

    private HttpResponse<String> request(String cookie, String method, String path, String json, boolean csrf) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(10));
        if (cookie != null) request.header("Cookie",cookie);
        if (csrf) request.header("X-Requested-With","XMLHttpRequest");
        if (json != null) request.header("Content-Type","application/json");
        return http.send(request.method(method,json == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json)).build(),HttpResponse.BodyHandlers.ofString());
    }
}
