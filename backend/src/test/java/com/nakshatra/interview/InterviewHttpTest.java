package com.nakshatra.interview;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.auth.SessionTestClient;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"app.rate-limit.enabled=true","app.rate-limit.rules.interview-write.capacity=20",
        "app.rate-limit.rules.interview-write.refill-seconds=3600","app.rate-limit.rules.login.capacity=100"})
class InterviewHttpTest extends InterviewDatabase {
    @Autowired TestRestTemplate client;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;
    private static final String R = "/api/v1/recruiter/interviews";
    private static final String A = "/api/v1/applicant/interviews";
    private static final String PRIVATE = "https://meet.example.invalid/secret";
    private static final String VERSION = "{\"expectedRevision\":0}";
    private final HttpClient http = HttpClient.newHttpClient();
    private Browser manager;
    private Browser candidate;
    private Pair p;
    private String path;
    private String mine;

    private record Browser(UUID id, String cookie) {
        @Override public String toString() { return "Test browser"; }
    }

    private Browser login(Role role) {
        var email = UUID.randomUUID() + "@example.invalid";
        var password = UUID.randomUUID() + "Az1!";
        var user = new User(email, encoder.encode(password), UserStatus.ACTIVE);
        user.addRole(role);
        user.setEmailVerifiedAt(Instant.now());
        users.saveAndFlush(user);
        var result = client.postForEntity("/api/v1/auth/login",new LoginRequest(email,password),String.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        return new Browser(user.getId(),SessionTestClient.cookie(result));
    }

    @BeforeEach
    void setup() {
        SessionTestClient.configure(client);
        manager = login(Role.RECRUITER);
        candidate = login(Role.APPLICANT);
        p = pair(manager.id(),candidate.id());
        path = "/api/v1/recruiter/jobs/"+p.job()+"/applications/"+p.application()+"/interviews";
        mine = "/api/v1/applicant/applications/"+p.application()+"/interviews";
    }

    private HttpResponse<String> request(Browser actor,String method,String url,String body,Map<String,String> headers)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+url))
                .timeout(java.time.Duration.ofSeconds(10));
        if (actor != null) builder.header("Cookie",actor.cookie());
        if (body != null) builder.header("Content-Type","application/json");
        headers.forEach(builder::header);
        return http.send(builder.method(method,body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode call(Browser actor,String method,String url,String body,int code) throws Exception {
        var response = request(actor,method,url,body, Map.of("X-Requested-With","XMLHttpRequest"));
        assertThat(response.statusCode()).as("%s %s",method,url).isEqualTo(code);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        var result = mapper.readTree(response.body());
        assertThat(result.path("success").asBoolean()).isEqualTo(code<300);
        if (code == 201) assertThat(response.headers().firstValue("Location")).contains(R+"/"+result.at("/data/id").asText());
        return result.path("data");
    }

    private String body(int minutes) {
        return """
                {"expectedApplicationRevision":2,"roundLabel":"Panel","start":"%s","zoneId":"UTC",
                 "durationMinutes":45,"mode":"ONLINE","meetingUrl":"%s"}
                """.formatted(start.plusMinutes(minutes),PRIVATE);
    }

    private String invitation() throws Exception {
        var response = call(manager,"POST",path,body(0),201);
        assertThat(response.path("meetingUrl").asText()).isEqualTo(PRIVATE);
        return "/"+response.path("id").asText();
    }

    @Test
    void invitationThroughReplacementRequiresFreshConsentAndRedactsAllEarlierSecrets() throws Exception {
        var eligible = call(manager,"GET",path,null,200);
        assertThat(eligible.path("canSchedule").asBoolean()).isTrue();
        assertThat(eligible.path("applicationRevision").asLong()).isEqualTo(2);
        var id = invitation();
        var current = call(manager,"GET",path,null,200);
        assertThat(current.path("activeInterviewId").asText()).isEqualTo(id.substring(1));
        assertThat(current.path("canSchedule").asBoolean()).isFalse();
        call(manager,"POST",path,body(0),409);
        var invitation = call(candidate,"GET",A+id,null,200);
        assertThat(invitation.toString()).doesNotContain(PRIVATE,"meetingUrl","fullName","phoneInstructions");
        assertThat(invitation.path("allowedActions").toString()).contains("ACCEPTED","DECLINED").doesNotContain("COMPLETED");
        var request = """
                {"expectedRevision":0,"proposedStart":"%s","proposedZone":"UTC"}
                """.formatted(start.plusHours(1));
        var proposed = call(candidate,"PATCH",A+id+"/reschedule-request",request,200);
        assertThat(proposed.path("requestPending").asBoolean()).isTrue();
        assertThat(proposed.path("proposal").path("zoneId").asText()).isEqualTo("UTC");
        call(manager,"PATCH",R+id+"/decline-request","{\"expectedRevision\":1}",200);
        var accept = "{\"expectedRevision\":2,\"response\":\"ACCEPTED\"}";
        var accepted = call(candidate,"PATCH",A+id+"/response",accept,200);
        assertThat(accepted.path("meetingUrl").asText()).isEqualTo(PRIVATE);
        assertThat(accepted.path("events").size()).isEqualTo(4);
        call(candidate,"PATCH",A+id+"/response",accept,409);
        assertThat(call(candidate,"GET",mine,null,200).toString()).doesNotContain(PRIVATE,"fullName","meetingUrl");
        assertThat(call(manager,"GET",R,null,200).toString()).contains("Candidate").doesNotContain(PRIVATE);
        var change = body(60).replace("expectedApplicationRevision\":2","expectedRevision\":3")
                .replace(PRIVATE,"https://meet.example.invalid/another");
        var result = call(manager,"PATCH",R+id+"/reschedule",change,200);
        assertThat(result.path("status").asText()).isEqualTo("SCHEDULED");
        assertThat(call(candidate,"GET",A+id,null,200).toString()).doesNotContain(PRIVATE,"another","meetingUrl");
        call(candidate,"PATCH",A+id+"/response","{\"expectedRevision\":4,\"response\":\"ACCEPTED\"}",200);
        var cancelled = call(candidate,"PATCH",A+id+"/cancel","{\"expectedRevision\":5}",200);
        assertThat(cancelled.toString()).doesNotContain("another",PRIVATE);
        assertThat(call(manager,"GET",R+id,null,200).has("meetingUrl")).isFalse();
        assertThat(call(manager,"GET",path,null,200).path("canSchedule").asBoolean()).isTrue();
    }

    @Test
    void sessionOwnershipRoleAndCsrfAreRequiredEvenWhenIdsAreKnown() throws Exception {
        var id = invitation();
        call(null,"GET",R,null,401);
        call(manager,"GET",A+id,null,403);
        call(candidate,"GET",R,null,403);
        call(candidate,"POST",path,body(60),403);
        var another = login(Role.RECRUITER);
        call(another,"GET",R+id,null,404);
        call(another,"GET",R+"?jobId="+p.job(),null,404);
        call(another,"PATCH",R+id+"/cancel",VERSION,404);
        call(manager,"GET",path.replace(p.job().toString(),UUID.randomUUID().toString()),null,404);
        call(login(Role.APPLICANT),"GET",A+id,null,404);
        call(candidate,"GET",A+"/"+UUID.randomUUID(),null,404);
        assertThat(request(manager,"PATCH",R+id+"/cancel",VERSION,Map.of()).statusCode()).isEqualTo(403);
        assertThat(request(manager,"PATCH",R+id+"/cancel",VERSION,Map.of("X-Requested-With","XMLHttpRequest",
                "Origin","https://evil.invalid")).statusCode()).isEqualTo(403);
        db.update("UPDATE app.users SET session_version=session_version+1 WHERE id=?",candidate.id());
        call(candidate,"GET",A+id,null,401);
        assertThat(status(UUID.fromString(id.substring(1)))).isEqualTo("SCHEDULED");
    }

    @Test
    void filtersAreScopedAndSyntheticExpirationDoesNotDuplicateHistory() throws Exception {
        var id = schedule(p,0);
        db.update("""
                UPDATE app.interviews SET starts_at=date_trunc('minute',now())-interval '2 hours',
                    ends_at=date_trunc('minute',now())-interval '75 minutes',
                    created_at=now()-interval '3 hours',updated_at=now()-interval '3 hours' WHERE id=?
                """,id);
        var expired = call(candidate,"GET",A+"/"+id,null,200);
        assertThat(expired.path("status").asText()).isEqualTo("EXPIRED");
        assertThat(expired.path("events").size()).isEqualTo(2);
        assertThat(status(id)).isEqualTo("SCHEDULED");
        assertThat(call(candidate,"GET",A,null,200).path("totalElements").asInt()).isZero();
        assertThat(call(candidate,"GET",A+"?view=PAST&status=EXPIRED",null,200).path("totalElements").asInt()).isOne();
        assertThat(call(manager,"GET",path,null,200).path("canSchedule").asBoolean()).isTrue();
        var fresh = invitation();
        assertThat(call(manager,"GET",R+"/"+id,null,200).path("events").size()).isEqualTo(2);
        var page = call(manager,"GET",R+"?view=ALL&jobId="+p.job()+"&size=1&page=0",null,200);
        assertThat(page.path("totalPages").asInt()).isEqualTo(2);
        assertThat(page.at("/items/0/id").asText()).isEqualTo(fresh.substring(1));
        assertThat(call(manager,"GET",path+"?size=1&page=1",null,200).path("activeInterviewId").asText())
                .isEqualTo(fresh.substring(1));
        assertThat(call(candidate,"GET",A+"?status=SCHEDULED",null,200).path("totalElements").asInt()).isOne();
        db.update("UPDATE app.job_application_attachments SET purge_after=now() WHERE application_id=?",p.application());
        assertThat(call(candidate,"GET",A+"?view=ALL",null,200).path("totalElements").asInt()).isZero();
        call(manager,"GET",R+fresh,null,404);
        call(candidate,"GET",mine,null,404);
    }

    @Test
    void pastAcceptedOutcomeAndRecruiterCancellationNeverExposeAnEndedRoom() throws Exception {
        var id = invitation();
        call(candidate,"PATCH",A+id+"/response","{\"expectedRevision\":0,\"response\":\"ACCEPTED\"}",200);
        db.update("""
                UPDATE app.interviews SET starts_at=date_trunc('minute',now())-interval '2 hours',
                    ends_at=date_trunc('minute',now())-interval '75 minutes',
                    created_at=now()-interval '3 hours',updated_at=now()-interval '3 hours' WHERE id=?
                """,UUID.fromString(id.substring(1)));
        assertThat(call(candidate,"GET",A+id,null,200).toString()).doesNotContain(PRIVATE);
        assertThat(call(manager,"GET",R+"?view=PAST",null,200).at("/items/0/awaitingOutcome").asBoolean()).isTrue();
        var result = call(manager,"PATCH",R+id+"/outcome","{\"expectedRevision\":1,\"outcome\":\"NO_SHOW\"}",200);
        assertThat(result.path("status").asText()).isEqualTo("NO_SHOW");
        var next = invitation();
        assertThat(call(manager,"PATCH",R+next+"/cancel",VERSION,200).toString()).doesNotContain(PRIVATE);
    }

    @Test
    void rejectsUntrustedTypesOffsetsIrrelevantKeysAndQueryShape() throws Exception {
        for (var query : new String[]{"status=missing","page=0&page=1","size=101","page=1001","jobId="+p.job(),"view=", "owner=x"}) {
            call(candidate,"GET",A+"?"+query,null,400);
        }
        call(manager,"GET",path+"?view=ALL",null,400);
        call(manager,"POST",path+"?owner=other",body(0),400);
        for (var bad : new String[]{
                body(0).replace(":2,",":\"2\","),body(0).replace(":2,",":2.0,"),
                body(0).replace("UTC","Asia/Kolkata"),body(0).replace("45,","46,"),
                body(0).replace("ONLINE","0"),body(0).replace("https:","http:"),
                body(0).replace("Z\"","\""),body(0).replace("45,","45,\"venue\":\"private\","),
                body(0).replace("{","{\"status\":\"ACCEPTED\","),body(0).replace("{","{\"mode\":\"ONLINE\","),
                body(0)+"{}", "{}"}) {
            call(manager,"POST",path,bad,400);
        }
    }

    @Test
    void responseAndOutcomeDoNotAcceptDifferentActorsDecisions() throws Exception {
        var id = invitation();
        call(manager,"GET",R+id+"?status=ACCEPTED",null,400);
        call(manager,"PATCH",R+id+"/cancel?expectedRevision=1",VERSION,400);
        call(candidate,"PATCH",A+id+"/response","{\"response\":\"COMPLETED\",\"expectedRevision\":0}",400);
        call(candidate,"PATCH",A+id+"/response","{\"response\":1,\"expectedRevision\":0}",400);
        call(manager,"PATCH",R+id+"/outcome","{\"outcome\":\"ACCEPTED\",\"expectedRevision\":0}",400);
        call(manager,"PATCH",R+id+"/cancel",VERSION,200);
    }

    @Test
    void limiterIsPerPrincipalAcrossDecisionsAndRespondsWithRetryAfter() throws Exception {
        for (int i=0;i<20;i++) call(manager,"PATCH",R+"/"+UUID.randomUUID()+"/cancel",VERSION,404);
        var blocked = request(manager,"POST",path,body(0),Map.of("X-Requested-With","XMLHttpRequest"));
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.headers().firstValue("Retry-After").map(Long::parseLong).orElse(0L)).isPositive();
        assertThat(blocked.body()).doesNotContain(PRIVATE);
        var id = schedule(p,0);
        call(candidate,"PATCH",A+"/"+id+"/response","{\"response\":\"DECLINED\",\"expectedRevision\":0}",200);
    }

    @Test
    void privateOnSiteAndPhoneDetailsNeverAppearInListsOrInactiveHistory() throws Exception {
        var online = body(0);
        var onSite = online.replace("ONLINE","IN_PERSON").replace("meetingUrl","venue").replace(PRIVATE,"Floor 3");
        var id = "/" + call(manager,"POST",path,onSite,201).path("id").asText();
        var before = call(candidate,"GET",A+id,null,200);
        assertThat(before.path("location").asText()).isEqualTo("Surat");
        assertThat(before.toString()).doesNotContain("Floor 3","venue","phoneInstructions");
        call(candidate,"PATCH",A+id+"/response","{\"expectedRevision\":0,\"response\":\"ACCEPTED\"}",200);
        assertThat(call(candidate,"GET",A+id,null,200).path("venue").asText()).isEqualTo("Floor 3");
        var phone = online.replace("ONLINE","PHONE").replace("meetingUrl","phoneInstructions")
                .replace(PRIVATE,"Call reception").replace("expectedApplicationRevision","expectedRevision").replace(":2,",":1,");
        call(manager,"PATCH",R+id+"/reschedule",phone,200);
        assertThat(call(candidate,"GET",A+id,null,200).toString()).doesNotContain("Floor 3","Call reception");
        assertThat(call(manager,"GET",R,null,200).toString()).doesNotContain("Call reception","Floor 3");
        assertThat(call(manager,"GET",R+id,null,200).path("phoneInstructions").asText()).isEqualTo("Call reception");
        call(candidate,"PATCH",A+id+"/response","{\"expectedRevision\":2,\"response\":\"ACCEPTED\"}",200);
        assertThat(call(candidate,"GET",A+id,null,200).path("phoneInstructions").asText()).isEqualTo("Call reception");
        assertThat(call(manager,"PATCH",R+id+"/cancel","{\"expectedRevision\":3}",200).toString())
                .doesNotContain("Call reception","Floor 3");
    }

    @Test
    void ambiguousCreateRecoversByParentLookupAndReturnsGenericConflict() throws Exception {
        var id = invitation();
        var hidden = pair(manager.id(),account("APPLICANT"));
        var other = path.replace(p.job().toString(),hidden.job().toString())
                .replace(p.application().toString(),hidden.application().toString());
        var conflict = request(manager,"POST",other,body(0),Map.of("X-Requested-With","XMLHttpRequest"));
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(conflict.body()).doesNotContain(id.substring(1),p.application().toString(),PRIVATE,
                p.applicant().toString(),start.toString());
        assertThat(call(manager,"GET",path,null,200).path("activeInterviewId").asText()).isEqualTo(id.substring(1));
        assertThat(call(manager,"GET",other,null,200).path("totalElements").asInt()).isZero();
        assertThat(call(candidate,"GET",A+id,null,200).path("revision").asLong()).isZero();
    }
}
