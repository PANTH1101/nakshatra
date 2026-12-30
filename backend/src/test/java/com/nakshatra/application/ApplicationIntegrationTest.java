package com.nakshatra.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.application.retention.ApplicationPrivacyService;
import com.nakshatra.application.retention.ApplicationPrivacyService.Approval;
import com.nakshatra.application.retention.ApplicationPrivacyService.Scope;
import com.nakshatra.application.retention.ApplicationRetention;
import com.nakshatra.application.retention.ErasureRegister;
import com.nakshatra.application.retention.ErasureRegister.Instruction;
import com.nakshatra.auth.SessionTestClient;
import com.nakshatra.auth.dto.LoginRequest;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import com.nakshatra.auth.repository.UserRepository;
import com.nakshatra.resume.ResumeDocuments;
import com.nakshatra.resume.storage.ResumeStorage;
import com.nakshatra.resume.storage.MinioResumeStorageService;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.resume.parsing.worker-enabled=false"})
class ApplicationIntegrationTest {
    private static final String JOBS = "/api/v1/recruiter/jobs";
    private static final String MINE = "/api/v1/applicant/applications";
    private static final String PROFILE = "/api/v1/applicant/profile";
    private static final String LIBRARY = "/api/v1/applicant/resumes";
    private static final String WRITE = "X-Requested-With";
    private static final String DETAILS = """
            {"title":"Platform engineer","companyDisplayName":"Example Co","description":"Build reliable services",
             "responsibilities":"Design and build","qualifications":"Programming",
             "requiredSkills":["Java","SQL"],"employmentType":"FULL_TIME","workplaceType":"REMOTE",
             "location":"Zurich","minExperienceMonths":12,"maxExperienceMonths":60,"vacancies":2,
             "salary":{"min":1000.01,"max":5000.50,"currency":"CHF","period":"MONTHLY"}}
            """;
    private static final String PERSON = """
            {"fullName":"Example Candidate","headline":"Engineer","phoneNumber":"+12025550123","city":"Hidden",
             "skills":["Java"],"workExperience":[{"employer":"Example Studio","title":"Analyst"}],
             "education":[{"institution":"Example Academy","degree":"Science"}],
             "projects":[{"name":"Fictional ledger"}]}
            """;
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final String ACCESS = UUID.randomUUID().toString();
    private static final String SECRET = UUID.randomUUID().toString();

    private static Path minioDockerfile() {
        Path file = Path.of("docker","minio","Dockerfile");
        return java.nio.file.Files.exists(file) ? file : Path.of("..").resolve(file);
    }

    @Container static final GenericContainer<?> minio = new GenericContainer<>(new ImageFromDockerfile()
            .withFileFromPath("Dockerfile", minioDockerfile()))
            .withEnv("MINIO_ROOT_USER", ACCESS).withEnv("MINIO_ROOT_PASSWORD", SECRET)
            .withExposedPorts(9000).withCommand("server", "/data")
            .waitingFor(Wait.forHttp("/minio/health/ready"));

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url", postgres::getJdbcUrl);
        props.add("spring.datasource.username", postgres::getUsername);
        props.add("spring.datasource.password", postgres::getPassword);
        props.add("app.resume.storage.provider", () -> "minio");
        props.add("app.resume.storage.minio.endpoint", () -> "http://" + minio.getHost() + ":" + minio.getMappedPort(9000));
        props.add("app.resume.storage.minio.access-key", () -> ACCESS);
        props.add("app.resume.storage.minio.secret-key", () -> SECRET);
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate client;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;
    @Autowired ApplicationPrivacyService privacy;
    @Autowired ErasureRegister register;
    @Autowired org.springframework.context.ApplicationEventPublisher lifecycleEvents;
    @Autowired ApplicationRetention retention;
    @Autowired com.nakshatra.resume.parsing.repository.ResumeParseJobRepository parseJobs;
    @Autowired com.nakshatra.resume.parsing.service.ResumeParsingService parsing;
    @MockitoSpyBean ResumeStorage storage;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private record Browser(UUID id, String cookie) {}
    private Browser owner;
    private Browser applicant;
    private String job;
    private String resume;
    private String version;
    private String selection;
    private byte[] pdf;

    private Browser login(Role role) {
        String email = UUID.randomUUID() + "@example.invalid";
        String password = UUID.randomUUID() + "Az1!";
        var user = new User(email, encoder.encode(password), UserStatus.ACTIVE);
        user.addRole(role);
        user.setEmailVerifiedAt(Instant.now());
        users.saveAndFlush(user);
        var response = client.postForEntity("/api/v1/auth/login", new LoginRequest(email, password), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return new Browser(user.getId(), SessionTestClient.cookie(response));
    }

    private JsonNode api(Browser browser, String method, String path, String body, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30)).header(WRITE, "XMLHttpRequest");
        if (browser != null) request.header("Cookie", browser.cookie());
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s %s", method, path, response.body()).isEqualTo(expected);
        if (expected == 204) return mapper.nullNode();
        var root = mapper.readTree(response.body());
        assertThat(root.path("success").asBoolean()).isEqualTo(expected < 400);
        if (expected == 201 && path.equals(submitPath())) {
            assertThat(response.headers().firstValue("Location")).contains(MINE + "/" + root.at("/data/id").asText());
        }
        return root.path("data");
    }

    private JsonNode upload(String suffix, String name, String type, byte[] bytes) {
        var form = new LinkedMultiValueMap<String, Object>();
        var part = new HttpHeaders();
        part.setContentType(MediaType.parseMediaType(type));
        form.add("file", new HttpEntity<>(new ByteArrayResource(bytes) {
            @Override public String getFilename() { return name; }
        }, part));
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.COOKIE, applicant.cookie());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        var response = client.exchange(LIBRARY + suffix, HttpMethod.POST, new HttpEntity<>(form, headers), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return response.getBody().path("data");
    }

    private String publish() throws Exception {
        var id = api(owner, "POST", JOBS, DETAILS, 201).path("id").asText();
        api(owner, "POST", JOBS + "/" + id + "/publish", revision(0), 200);
        return id;
    }

    private String revision(int n) { return "{\"expectedRevision\":" + n + "}"; }
    private String submitPath() { return "/api/v1/applicant/jobs/" + job + "/applications"; }
    private String queue() { return JOBS + "/" + job + "/applications"; }
    private String select(String library, String exact) {
        return "{\"resumeId\":\"" + library + "\",\"resumeVersionId\":\"" + exact + "\"}";
    }
    private String submit() throws Exception {
        return api(applicant,"POST",submitPath(),selection,201).path("id").asText();
    }
    private JsonNode review(String id, String status, int revision, int code) throws Exception {
        return api(owner, "PATCH", queue() + "/" + id + "/status",
                "{\"status\":\"" + status + "\",\"expectedRevision\":" + revision + "}", code);
    }

    @BeforeEach
    void prepare() throws Exception {
        SessionTestClient.configure(client);
        db.update("DELETE FROM app.resume_parse_jobs");
        db.update("TRUNCATE app.job_applications,app.job_application_upload_staging,app.job_application_unsettled_writes CASCADE");
        owner = login(Role.RECRUITER);
        applicant = login(Role.APPLICANT);
        api(applicant, "POST", PROFILE, null, 200);
        api(applicant, "PUT", PROFILE, PERSON, 200);
        pdf = ResumeDocuments.pdf();
        var first = upload("", "CV.pdf", "application/pdf", pdf);
        resume = first.at("/resume/id").asText();
        version = first.at("/versions/0/id").asText();
        selection = select(resume, version);
        job = publish();
    }

    private void download(Browser browser, String path, byte[] expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Cookie", browser.cookie()).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(response.headers().firstValue("Content-Disposition").orElseThrow()).contains("attachment");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(response.body()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ok", "recover", "twice", "missing", "forbidden", "checksum",
            "truncated", "expired", "changed", "interrupted", "recover-ambiguous-put"})
    void applicationSourceDispatchAndAtomicRecovery(String scenario) throws Exception {
        var newer = upload("/" + resume + "/versions", "Newest.docx", ResumeDocuments.DOCX,
                ResumeDocuments.docx()).path("id").asText();
        assertThat(newer).isNotEqualTo(version);
        String source = db.queryForObject("SELECT object_key::text FROM app.resume_versions WHERE id=?::uuid", String.class, version);
        String library = LIBRARY + "/" + resume + "/versions/" + version + "/download";
        var ports = new java.util.concurrent.CopyOnWriteArrayList<Integer>();
        var selectedOnly = new java.util.concurrent.atomic.AtomicBoolean(true);
        var server = HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                if ("location".equals(exchange.getRequestURI().getQuery()) ||
                        "location=".equals(exchange.getRequestURI().getQuery())) {
                    respond(exchange, 200, "application/xml",
                            "<LocationConstraint>us-east-1</LocationConstraint>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    return;
                }
                if (!exchange.getRequestURI().getPath().endsWith("/" + source) || !"GET".equals(exchange.getRequestMethod())) {
                    selectedOnly.set(false);
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                ports.add(exchange.getRemoteAddress().getPort());
                if ("twice".equals(scenario) || ports.size() == 1 && java.util.Set.of("recover","expired","changed","recover-ambiguous-put").contains(scenario)) {
                    if ("expired".equals(scenario)) expireReservations();
                    if ("changed".equals(scenario)) {
                        db.update("UPDATE app.resume_versions SET sha256=repeat('1',64) WHERE id=?::uuid", version);
                    }
                    // Terminate this HTTP/1 exchange without response headers.
                    return;
                }
                if ("missing".equals(scenario) || "forbidden".equals(scenario)) {
                    boolean missing = "missing".equals(scenario);
                    respond(exchange, missing ? 404 : 403, "application/xml",
                            ("<Error><Code>" + (missing ? "NoSuchKey" : "AccessDenied") + "</Code></Error>")
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } else if ("truncated".equals(scenario)) {
                    exchange.sendResponseHeaders(200, pdf.length);
                    exchange.getResponseBody().write(pdf, 0, pdf.length / 2);
                } else {
                    respond(exchange, 200, "application/pdf", "checksum".equals(scenario) ? new byte[pdf.length] : pdf);
                }
            }
        });
        server.start();

        var settings = new MinioResumeStorageService.Settings(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                ACCESS, SECRET, "fake-library", false, Duration.ofSeconds(3), Duration.ofSeconds(4));
        boolean success = java.util.Set.of("ok","recover").contains(scenario);
        boolean ambiguousPut = "recover-ambiguous-put".equals(scenario);
        try {
            var adapter = new MinioResumeStorageService(settings);
            try {
                doAnswer(invocation -> {
                    if ("interrupted".equals(scenario)) Thread.currentThread().interrupt();
                    try {
                        return adapter.openApplicationSource(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
                    } finally {
                        if ("interrupted".equals(scenario)) Thread.interrupted();
                    }
                }).when(storage).openApplicationSource(anyString(), org.mockito.ArgumentMatchers.anyBoolean(), any(Duration.class));

                if (ambiguousPut) {
                    doAnswer(call -> {
                        call.callRealMethod();
                        throw new java.net.SocketTimeoutException("Synthetic missing PUT acknowledgement");
                    }).when(storage).store(startsWith(ResumeStorage.APPLICATION_PREFIX), any(byte[].class), anyString());
                }
                var result = api(applicant,"POST",submitPath(),selection,success ? 201 : 503);
                int expected = java.util.Set.of("recover","twice","recover-ambiguous-put").contains(scenario) ? 2 :
                        "interrupted".equals(scenario) ? 0 : 1;
                assertThat(ports).hasSize(expected);
                assertThat(selectedOnly.get()).isTrue();
                if (expected == 2) assertThat(ports.getFirst()).isNotEqualTo(ports.getLast());
                assertThat(count("job_applications")).isEqualTo(success ? 1 : 0);
                assertThat(count("job_application_attachments")).isEqualTo(success ? 1 : 0);
                verify(storage, times(success || ambiguousPut ? 1 : 0))
                        .store(startsWith(ResumeStorage.APPLICATION_PREFIX), any(byte[].class), anyString());
                if (success) {
                    assertThat(result.at("/attachment/versionNumber").asInt()).isOne();
                    assertThat(count("job_application_upload_staging")).isZero();
                    download(applicant,MINE+"/"+result.path("id").asText()+"/resume",pdf);
                } else if (ambiguousPut) {
                    assertThat(db.queryForObject("SELECT write_state FROM app.job_application_upload_staging",
                            String.class)).isEqualTo("WRITING");
                    var ticket = db.queryForObject("SELECT object_key FROM app.job_application_upload_staging", UUID.class);
                    String target = ResumeStorage.applicationKey(ticket);
                    assertThat(storage.exists(target)).isTrue();
                    expireReservations();
                    retention.processBatch();
                    assertThat(count("job_application_upload_staging")).isZero();
                    assertThat(storage.exists(target)).isFalse();
                    assertThat(db.queryForObject("""
                            SELECT count(*) FROM app.job_application_unsettled_writes
                            WHERE object_key=? AND settled_at IS NULL
                            """, Integer.class, ticket)).isOne();
                } else {
                    assertThat(db.queryForObject("""
                            SELECT count(*) FROM app.job_application_upload_staging WHERE write_state='RESERVED'
                            """,Integer.class)).isOne();
                    String ticket=db.queryForObject("SELECT object_key::text FROM app.job_application_upload_staging",String.class);
                    assertThat(storage.exists(ResumeStorage.APPLICATION_PREFIX+ticket)).isFalse();
                    expireReservations();
                    retention.processBatch();
                    assertThat(count("job_application_upload_staging")).isZero();
                }
                if ("changed".equals(scenario)) {
                    var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(pdf));
                    db.update("UPDATE app.resume_versions SET sha256=? WHERE id=?::uuid",hash,version);
                }
                download(applicant,library,pdf);
            } finally {
                adapter.close();
            }
        } finally {
            server.stop(0);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String contentType, byte[] bytes)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type",contentType);
        exchange.sendResponseHeaders(status,bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Test
    void exactVersionSnapshotsSurviveProfileJobLibraryAndClosureChanges() throws Exception {
        var docx = ResumeDocuments.docx();
        var second = upload("/" + resume + "/versions", "New.docx", ResumeDocuments.DOCX, docx).path("id").asText();
        api(null,"GET","/api/v1/jobs/" + job,null,200);
        var detail = api(applicant, "POST", submitPath(), selection, 201);
        String id = detail.path("id").asText();
        String mine = MINE + "/" + id;
        String nested = queue() + "/" + id;
        assertThat(detail.path("revision").asInt(-1)).isZero();
        assertThat(detail.path("status").asText()).isEqualTo("SUBMITTED");
        assertThat(detail.at("/history/0/toStatus").asText()).isEqualTo("SUBMITTED");
        assertThat(detail.at("/attachment/versionNumber").asInt()).isOne();
        assertThat(detail.at("/applicantSnapshot/fullName").asText()).isEqualTo("Example Candidate");
        assertThat(detail.at("/applicantSnapshot/education/0/institution").asText()).isEqualTo("Example Academy");
        assertThat(detail.at("/applicantSnapshot/workExperience/0/employer").asText()).isEqualTo("Example Studio");
        assertThat(detail.at("/jobSnapshot/title").asText()).isEqualTo("Platform engineer");
        assertThat(detail.toString()).doesNotContain("phoneNumber","Hidden","objectKey","sha256","email",
                "applicantId","actorUserId","recruiterId","sourceVersionId","http://");
        assertThat(api(applicant,"GET",MINE,null,200).path("totalElements").asInt()).isOne();
        assertThat(api(owner,"GET",queue()+"?status=SUBMITTED",null,200).path("items")).hasSize(1);
        assertThat(api(owner,"GET",nested,null,200)).isEqualTo(detail);
        download(owner, nested + "/resume", pdf);
        download(applicant, mine + "/resume", pdf);
        api(applicant,"POST",submitPath(),selection,409);
        review(id,"UNDER_REVIEW",0,200);
        review(id,"SHORTLISTED",0,409);
        review(id,"SHORTLISTED",1,200);
        api(applicant,"PUT",PROFILE,"{\"fullName\":\"Updated Example\"}",200);
        api(owner,"PUT",JOBS + "/" + job,DETAILS.replace("Platform engineer","New role")
                .replace("Example Co","New Co").strip().replace("}}","},\"expectedRevision\":1}"),200);
        String previous = job;
        job = publish();
        selection = select(resume,second);
        String other = submit();
        api(applicant,"DELETE",LIBRARY + "/" + resume, null,200);
        download(applicant,MINE + "/" + other + "/resume",docx);
        job = previous;
        api(owner,"POST",JOBS + "/" + job + "/close",revision(2),200);
        var saved = api(applicant,"GET",mine,null,200);
        assertThat(saved.path("applicantSnapshot")).isEqualTo(detail.path("applicantSnapshot"));
        assertThat(saved.path("jobSnapshot")).isEqualTo(detail.path("jobSnapshot"));
        download(owner,nested + "/resume",pdf);
        var last = api(applicant,"POST",mine + "/withdraw",revision(2),200);
        assertThat(last.path("status").asText()).isEqualTo("WITHDRAWN");
        assertThat(last.path("history")).hasSize(4);
        review(id,"REJECTED",3,409);
        api(applicant,"POST",mine + "/withdraw",revision(3),409);
    }


    @Test
    void scopesEveryNestedResourceAndRejectsUnauthenticatedOrUnprotectedWrites() throws Exception {
        api(null,"GET",MINE,null,401);
        api(null,"POST",submitPath(),selection,401);
        api(owner,"POST",submitPath(),selection,403);
        api(applicant,"GET",queue(),null,403);
        api(owner,"GET",MINE,null,403);
        api(owner,"GET",LIBRARY + "/" + resume + "/versions/" + version + "/download",null,403);
        for (String header : new String[]{null,"bad"}) {
            var req = HttpRequest.newBuilder(URI.create(client.getRootUri() + submitPath()))
                    .header("Cookie",applicant.cookie()).header("Content-Type","application/json");
            if (header != null) req.header(WRITE,header);
            assertThat(http.send(req.POST(HttpRequest.BodyPublishers.ofString(selection)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        }
        var id = submit();
        var stranger = login(Role.APPLICANT);
        var unrelated = login(Role.RECRUITER);
        var another = publish();
        api(stranger,"GET",MINE,null,200);
        api(stranger,"GET",MINE + "/" + id,null,404);
        api(stranger,"GET",MINE + "/" + id + "/resume",null,404);
        api(stranger,"POST",MINE + "/" + id + "/withdraw",revision(0),404);
        api(unrelated,"GET",queue(),null,404);
        for (String suffix : new String[]{"","/resume"}) {
            api(unrelated,"GET",queue()+"/"+id+suffix,null,404);
            api(owner,"GET",JOBS+"/"+another+"/applications/"+id+suffix,null,404);
            api(null,"GET",MINE+"/"+id+suffix,null,401);
        }
        String change = "{\"status\":\"REJECTED\",\"expectedRevision\":0}";
        api(unrelated,"PATCH",queue()+"/"+id+"/status",change,404);
        api(owner,"PATCH",JOBS+"/"+another+"/applications/"+id+"/status",change,404);
        api(applicant,"PATCH",queue()+"/"+id+"/status",change,403);
        api(owner,"POST",MINE+"/"+id+"/withdraw",revision(0),403);
        assertThat(api(owner,"GET",queue()+"/"+id,null,200).path("history")).hasSize(1);
    }

    @Test
    void rejectsInvalidSelectionProfileAndUnavailableListing() throws Exception {
        for (var invalid : new String[]{"{}", "{\"resumeId\":\"" + resume + "\"}",
                selection.replace("}",",\"applicantId\":\"ignored\"}"), "{\"resumeId\":\"bad\"}"}) {
            api(applicant,"POST",submitPath(),invalid,400);
        }
        var other = login(Role.APPLICANT);
        api(other,"POST",submitPath(),selection,409);
        api(other,"POST",PROFILE,null,200);
        api(other,"POST",submitPath(),selection,409);
        api(other,"PUT",PROFILE,PERSON,200);
        api(other,"POST",submitPath(),selection,404);
        var another = upload("", "Other.pdf", "application/pdf", pdf);
        api(applicant,"POST",submitPath(),select(another.at("/resume/id").asText(),version),404);
        api(applicant,"POST",submitPath(),select(resume, UUID.randomUUID().toString()),404);
        var draft = api(owner,"POST",JOBS,DETAILS,201).path("id").asText();
        String published = job;
        job = draft;
        api(applicant,"POST",submitPath(),selection,404);
        job = published;
        db.update("UPDATE app.jobs SET application_deadline=clock_timestamp() WHERE id=?::uuid",job);
        api(applicant,"POST",submitPath(),selection,409);
        api(owner,"POST",JOBS+"/"+job+"/close",revision(1),200);
        api(applicant,"POST",submitPath(),selection,409);
        assertThat(count("job_application_upload_staging")).isZero();
    }

    private int count(String table) {
        return db.queryForObject("SELECT count(*) FROM app." + table, Integer.class);
    }

    @Test
    void boundsAndFiltersStablePagesAndPreventsReapplicationAfterRejection() throws Exception {
        String id = submit();
        review(id,"SHORTLISTED",0,409);
        review(id,"WITHDRAWN",0,409);
        review(id,"SUBMITTED",0,409);
        review(id,"UNSUPPORTED",0,400);
        api(owner,"PATCH",queue()+"/"+id+"/status","{\"status\":1,\"expectedRevision\":0}",400);
        review(id,"REJECTED",0,200);
        review(id,"REJECTED",1,409);
        api(applicant,"POST",submitPath(),selection,409);
        assertThat(api(owner,"GET",queue()+"?status=UNDER_REVIEW",null,200).path("totalElements").asLong()).isZero();
        assertThat(api(owner,"GET",queue()+"?status=REJECTED",null,200).path("totalElements").asLong()).isOne();
        for (String query : new String[]{"?page=-1","?page=1001","?size=0","?size=101","?size=2&size=3","?status=x"}) {
            api(applicant,"GET",MINE+query,null,400);
        }
        api(owner,"GET",queue()+"?status=OTHER",null,400);
        api(applicant,"POST",MINE+"/"+id+"/withdraw",revision(1),409);
        job = publish();
        var next = submit();
        assertThat(api(applicant,"GET",MINE+"?size=1",null,200).at("/items/0/id").asText()).isEqualTo(next);
        assertThat(api(applicant,"GET",MINE+"?page=1&size=1",null,200).at("/items/0/id").asText()).isEqualTo(id);
        api(applicant,"POST",MINE+"/"+next+"/withdraw",revision(0),200);
        api(applicant,"POST",submitPath(),selection,409);
        assertThat(count("job_application_status_history")).isEqualTo(4);
    }

    private String object() {
        return ResumeStorage.applicationKey(db.queryForObject(
                "SELECT object_key FROM app.job_application_attachments", UUID.class));
    }

    private void expireReservations() {
        db.update("""
                UPDATE app.job_application_upload_staging SET created_at=now()-interval '1 hour',
                    expires_at=now()-interval '1 second'
                """);
    }

    @Test
    void readFailureRollbackReservationAndOrphanRecoveryNeverDeleteLibraryFiles() throws Exception {
        String source = db.queryForObject("SELECT object_key::text FROM app.resume_versions WHERE id=?::uuid",String.class,version);
        doReturn(new ByteArrayInputStream(new byte[pdf.length])).when(storage)
                .openApplicationSource(org.mockito.ArgumentMatchers.eq(source), org.mockito.ArgumentMatchers.eq(false), any(Duration.class));
        api(applicant,"POST",submitPath(),selection,503);
        doCallRealMethod().when(storage)
                .openApplicationSource(org.mockito.ArgumentMatchers.eq(source), org.mockito.ArgumentMatchers.eq(false), any(Duration.class));
        doThrow(new java.net.SocketTimeoutException()).doCallRealMethod().when(storage)
                .store(startsWith(ResumeStorage.APPLICATION_PREFIX),any(byte[].class),anyString());
        api(applicant,"POST",submitPath(),selection,503);
        db.execute("ALTER TABLE app.job_application_status_history ADD CONSTRAINT simulate_rollback CHECK (sequence<>0)");
        try {
            api(applicant,"POST",submitPath(),selection,500);
        } finally {
            db.execute("ALTER TABLE app.job_application_status_history DROP CONSTRAINT simulate_rollback");
        }
        assertThat(count("job_applications")).isZero();
        assertThat(count("job_application_upload_staging")).isEqualTo(3);
        var orphan = ResumeStorage.applicationKey(UUID.randomUUID());
        storage.store(orphan,pdf,"application/pdf");
        retention.reconcile();
        assertThat(count("job_application_upload_staging")).isGreaterThanOrEqualTo(4);
        retention.processBatch();
        assertThat(storage.exists(orphan)).isTrue();
        expireReservations();
        retention.processBatch();
        assertThat(count("job_application_upload_staging")).isZero();
        assertThat(storage.exists(orphan)).isFalse();
        assertThat(storage.exists(source)).isTrue();
    }

    @Test
    void verifiesBeforeSendingHeadersAndNeverFallsBackToTheLibrary() throws Exception {
        var id = submit();
        String path = MINE+"/"+id+"/resume";
        String key = object();
        storage.delete(key);
        api(applicant,"GET",path,null,503);
        storage.store(key,new byte[]{1,2},"application/pdf");
        api(owner,"GET",queue()+"/"+id+"/resume",null,503);
        storage.delete(key);
        storage.store(key,new byte[pdf.length],"application/pdf");
        api(applicant,"GET",path,null,503);
        db.update("UPDATE app.job_application_attachments SET purge_after=statement_timestamp()");
        api(applicant,"GET",path,null,404);
        assertThat(api(owner,"GET",queue()+"/"+id,null,200).path("applicantSnapshot").isNull()).isTrue();
        storage.delete(key);
        retention.processBatch();
        assertThat(api(applicant,"GET",MINE+"/"+id,null,200).at("/attachment/state").asText()).isEqualTo("PURGED");
    }

    @Test
    void boundedRetriesHideSnapshotsBeforePhysicalDeletionAndEnforceHistoryLimit() throws Exception {
        String id = submit();
        String key = object();
        assertThat(db.queryForObject("""
                SELECT cutoff=submitted_at+interval '8760 hours' AND history_until=submitted_at+interval '2 years'
                FROM app.application_access
                """,Boolean.class)).isTrue();
        review(id,"REJECTED",0,200);
        assertThat(db.queryForObject("SELECT cutoff=terminal_at+interval '2160 hours' FROM app.application_access",
                Boolean.class)).isTrue();
        db.update("UPDATE app.job_application_attachments SET purge_after=now()-interval '1 second'");
        doThrow(new IOException("offline")).doCallRealMethod().when(storage).delete(key);
        retention.processBatch();
        assertThat(db.queryForObject("""
                SELECT applicant_snapshot IS NULL AND profile_revision IS NULL AND f.failures=1 AND f.retry_at>now()
                  AND state='PURGE_PENDING' AND object_key IS NOT NULL
                FROM app.job_application_attachments f JOIN app.job_applications a ON a.id=f.application_id
                """,Boolean.class)).isTrue();
        assertThat(db.queryForObject("""
                SELECT count(actor_user_id) FROM app.job_application_status_history
                """,Integer.class)).isZero();
        api(applicant,"GET",MINE+"/"+id+"/resume",null,404);
        db.update("UPDATE app.job_application_attachments SET retry_at=now()");
        retention.processBatch();
        assertThat(storage.exists(key)).isFalse();
        assertThat(db.queryForObject("SELECT object_key IS NULL AND original_filename IS NULL FROM app.application_access",
                Boolean.class)).isTrue();
        assertThat(api(applicant,"GET",MINE+"/"+id,null,200).path("history")).hasSize(2);
        db.update("""
                UPDATE app.job_applications SET submitted_at=now()-interval '3 years', history_until=now()-interval '1 year'
                """);
        api(applicant,"GET",MINE+"/"+id,null,404);
        retention.processBatch();
        assertThat(count("job_applications")).isZero();
        assertThat(count("job_application_status_history")).isZero();
    }

    @Test
    void verifiedErasureIsIdempotentRequiresTwoOperatorsAndRevokesBeforePurge() throws Exception {
        String id = submit();
        UUID operator = UUID.randomUUID();
        assertThatThrownBy(() -> new Approval(UUID.randomUUID(),Scope.PRIVACY_ERASURE,operator,operator))
                .isInstanceOf(IllegalArgumentException.class);
        var approval = new Approval(UUID.randomUUID(),Scope.PRIVACY_ERASURE,operator,UUID.randomUUID());
        executeErasure(applicant.id(),approval);
        executeErasure(applicant.id(),approval);
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isFalse();
        api(applicant,"GET",MINE,null,401);
        api(owner,"GET",queue()+"/"+id+"/resume",null,404);
        assertThat(api(owner,"GET",queue()+"/"+id,null,200).path("applicantSnapshot").isNull()).isTrue();
        assertThat(db.queryForObject("SELECT applicant_id IS NULL FROM app.job_applications",Boolean.class)).isTrue();
        retention.processBatch();
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isTrue();
    }

    @Test
    void recruiterDeletionClosesListingsWithoutTransferAndPreservesOwnerHistory() throws Exception {
        String id = submit();
        executeErasure(owner.id(),new Approval(UUID.randomUUID(),Scope.ACCOUNT_DELETION,UUID.randomUUID(),UUID.randomUUID()));
        api(owner,"GET",queue(),null,401);
        api(null,"GET","/api/v1/jobs/"+job,null,404);
        assertThat(db.queryForObject("""
                SELECT recruiter_id IS NULL AND status='CLOSED' FROM app.jobs WHERE id=?::uuid
                """,Boolean.class,job)).isTrue();
        assertThat(db.queryForObject("""
                SELECT cutoff=closed_at+interval '2160 hours' FROM app.application_access v
                JOIN app.jobs j ON v.job_id=j.id
                """,Boolean.class)).isTrue();
        download(applicant,MINE+"/"+id+"/resume",pdf);
        api(applicant,"POST",MINE+"/"+id+"/withdraw",revision(0),200);
    }



    private int postStatus(String selectedVersion) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(client.getRootUri()+submitPath())).header("Cookie", applicant.cookie())
                .header(WRITE,"XMLHttpRequest").header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(selectedVersion)).build();
        return http.send(req,HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void existingApplicationIsOwnerScopedAndSecondVersionCannotReapplyAfterWithdrawal() throws Exception {
        assertThat(db.queryForObject("""
                SELECT count(*) FROM pg_constraint
                WHERE conrelid='app.job_applications'::regclass AND contype='u' AND convalidated
                  AND pg_get_constraintdef(oid)='UNIQUE (job_id, applicant_id)'
                """, Integer.class)).isOne();
        assertThat(db.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history WHERE version='12' AND success
                """, Integer.class)).isOne();

        var lookup = submitPath().substring(0, submitPath().length() - 1);
        assertThat(api(applicant, "GET", lookup, null, 200).path("applicationId").isNull()).isTrue();
        api(owner, "GET", lookup, null, 403);
        api(null, "GET", lookup, null, 401);
        var second = upload("/" + resume + "/versions", "Other.docx", ResumeDocuments.DOCX,
                ResumeDocuments.docx()).path("id").asText();
        assertThat(second).isNotEqualTo(version);
        var id = submit();
        var otherVersion = select(resume, second);
        api(applicant, "POST", submitPath(), otherVersion, 409);
        api(applicant, "POST", MINE + "/" + id + "/withdraw", revision(0), 200);
        api(applicant, "POST", submitPath(), otherVersion, 409);
        assertThat(api(applicant, "GET", lookup, null, 200).path("applicationId").asText()).isEqualTo(id);
        assertThat(api(login(Role.APPLICANT), "GET", lookup, null, 200).path("applicationId").isNull()).isTrue();
        assertThat(api(applicant, "GET", MINE, null, 200).path("items")).hasSize(1);
        assertThat(api(owner, "GET", queue(), null, 200).path("items")).hasSize(1);
        assertThat(count("job_applications")).isOne();
        assertThat(count("job_application_attachments")).isOne();
    }

    @Test
    void simultaneousSubmissionsAcrossTheStorageBoundaryHaveOneWinner() throws Exception {
        var second = upload("/" + resume + "/versions", "Concurrent.docx", ResumeDocuments.DOCX,
                ResumeDocuments.docx()).path("id").asText();
        assertThat(second).isNotEqualTo(version);
        var writers = new CountDownLatch(2);
        doAnswer(call -> {
            call.callRealMethod();
            writers.countDown();
            if (!writers.await(10,TimeUnit.SECONDS)) throw new AssertionError("Writers did not overlap");
            return null;
        }).when(storage).store(startsWith(ResumeStorage.APPLICATION_PREFIX),any(byte[].class),anyString());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = executor.submit(() -> postStatus(selection));
            var right = executor.submit(() -> postStatus(select(resume, second)));
            assertThat(java.util.List.of(left.get(20,TimeUnit.SECONDS),right.get(20,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201,409);
        }
        assertThat(count("job_applications")).isOne();
        assertThat(count("job_application_attachments")).isOne();
        assertThat(count("job_application_upload_staging")).isOne();
        assertThat(count("job_application_status_history")).isOne();
        expireReservations();
        retention.processBatch();
        assertThat(storage.exists(object())).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings={"close","deadline","delete","edit","expire","corrupt"})
    void rechecksAfterStorageAndNeverPublishesPartialData(String change) throws Exception {
        doAnswer(call -> {
            call.callRealMethod();
            String key = call.getArgument(0);
            switch (change) {
                case "close" -> api(owner,"POST",JOBS+"/"+job+"/close",revision(1),200);
                case "deadline" -> db.update("UPDATE app.jobs SET application_deadline=clock_timestamp() WHERE id=?::uuid",job);
                case "delete" -> api(applicant,"DELETE",LIBRARY+"/"+resume,null,200);
                case "edit" -> api(applicant,"PUT",PROFILE,PERSON.replace("Example Candidate","Updated Candidate"),200);
                case "expire" -> {
                    expireReservations();
                    retention.processBatch();
                }
                case "corrupt" -> doReturn(new ByteArrayInputStream(new byte[pdf.length])).when(storage).open(key);
                default -> throw new AssertionError();
            }
            return null;
        }).when(storage).store(startsWith(ResumeStorage.APPLICATION_PREFIX),any(byte[].class),anyString());
        int expected = switch (change) {
            case "delete" -> 404;
            case "expire","corrupt" -> 503;
            case "edit" -> 201;
            default -> 409;
        };
        var result = api(applicant,"POST",submitPath(),selection,expected);
        if (expected == 201) {
            assertThat(result.at("/applicantSnapshot/fullName").asText()).isEqualTo("Updated Candidate");
            assertThat(db.queryForObject("""
                    SELECT a.profile_revision=p.revision FROM app.job_applications a
                    JOIN app.applicant_profiles p ON a.applicant_id=p.user_id WHERE a.id=?::uuid
                    """, Boolean.class,result.get("id").asText())).isTrue();
        } else {
            assertThat(count("job_applications")).isZero();
            assertThat(count("job_application_status_history")).isZero();
            expireReservations();
            retention.processBatch();
            assertThat(count("job_application_upload_staging")).isZero();
        }
    }

    private int change(String method, String path, Browser browser, String body, CountDownLatch ready) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(client.getRootUri()+path))
                .header("Cookie",browser.cookie()).header(WRITE,"XMLHttpRequest").header("Content-Type","application/json")
                .method(method,HttpRequest.BodyPublishers.ofString(body)).build();
        ready.countDown();
        assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue();
        return http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void oneStatusMutationWinsEachRevision(boolean withdraw) throws Exception {
        var id = submit();
        String status = queue()+"/"+id+"/status";
        var ready = new CountDownLatch(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> change("PATCH",status,owner,
                    "{\"status\":\"UNDER_REVIEW\",\"expectedRevision\":0}",ready));
            var second = executor.submit(() -> withdraw
                    ? change("POST",MINE+"/"+id+"/withdraw",applicant,revision(0),ready)
                    : change("PATCH",status,owner,"{\"status\":\"REJECTED\",\"expectedRevision\":0}",ready));
            assertThat(java.util.List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200,409);
        }
        var detail = api(applicant,"GET",MINE+"/"+id,null,200);
        assertThat(detail.path("revision").asInt()).isOne();
        assertThat(detail.path("history")).hasSize(2);
        assertThat(detail.at("/history/1/toStatus")).isEqualTo(detail.get("status"));
    }

    @Test
    void cleanupCanOverlapWithoutClaimingTheSameObjectOrPurgingLiveFiles() throws Exception {
        String id = submit();
        var key = object();
        retention.reconcile();
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.job_application_upload_staging WHERE object_key=?::uuid
                """,Integer.class,key.substring(ResumeStorage.APPLICATION_PREFIX.length()))).isZero();
        db.update("UPDATE app.job_application_attachments SET purge_after=now()");
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            if (!finish.await(12,TimeUnit.SECONDS)) throw new AssertionError("Purge blocked");
            return call.callRealMethod();
        }).when(storage).delete(key);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(retention::processBatch);
            try {
                assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
                executor.submit(retention::processBatch).get(5,TimeUnit.SECONDS);
                api(applicant,"GET",MINE+"/"+id+"/resume",null,404);
            } finally {
                finish.countDown();
            }
            first.get(5,TimeUnit.SECONDS);
        }
        verify(storage,times(1)).delete(key);
        assertThat(storage.exists(key)).isFalse();
    }

    @Test
    void databaseRejectsInvalidOrMutableSubmissionAndRestrictsListingDeletion() throws Exception {
        String id = submit();
        for (String sql : new String[]{
                "DELETE FROM app.jobs WHERE id=?::uuid",
                "UPDATE app.job_applications SET status='OFFERED' WHERE job_id=?::uuid",
                "UPDATE app.job_applications SET revision=-1 WHERE job_id=?::uuid",
                "UPDATE app.job_applications SET job_snapshot='{}' WHERE job_id=?::uuid",
                "UPDATE app.job_applications SET applicant_snapshot='{}' WHERE job_id=?::uuid"}) {
            assertThatThrownBy(() -> db.update(sql,job)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> db.update("UPDATE app.job_application_attachments SET state='PURGED' WHERE application_id=?::uuid",id))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("INSERT INTO app.job_application_upload_staging(object_key,expires_at) VALUES (?,now())",
                UUID.randomUUID())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(db.queryForObject("""
                SELECT count(*) FROM pg_indexes WHERE schemaname='app' AND tablename LIKE 'job_application%'
                  AND indexdef LIKE '%submitted_at DESC, id DESC%'
                """, Integer.class)).isEqualTo(3);
        api(null,"GET","/api/v1/jobs/"+job,null,200);
    }



    @Test
    void confirmedParsingAndReplacementOfProfileCollectionsCannotChangeTheSubmission() throws Exception {
        String path = MINE + "/" + submit();
        var snapshot = api(applicant,"GET",path,null,200).get("applicantSnapshot");
        String parses = LIBRARY+"/"+resume+"/versions/"+version+"/parses";
        String parse = api(applicant,"POST",parses,null,202).path("id").asText();
        var claim = parseJobs.claim(Duration.ofMinutes(1),3).orElseThrow();
        var draft = new com.nakshatra.resume.parsing.dto.ResumeCandidateDraft(
                null,null,null,null,null,List.of("Kotlin"),List.of(),List.of(),List.of(),List.of(),List.of(),List.of());
        assertThat(parsing.publish(claim,draft)).isTrue();
        var revision = api(applicant,"GET",parses+"/"+parse,null,200).path("profileRevision").asLong();
        var changed = api(applicant,"POST",parses+"/"+parse+"/confirm","""
                {"expectedProfileRevision":%d,"changes":{"selectedFields":["SKILLS"],"values":{"skills":["Kotlin"]}}}
                """.formatted(revision),200);
        assertThat(changed.at("/skills/0").asText()).isEqualTo("Kotlin");
        assertThat(api(applicant,"GET",path,null,200).get("applicantSnapshot")).isEqualTo(snapshot);
    }

    @Test
    void closureWinsOverLaterRejectionEvenWhileThePurgeWorkerIsOffline() throws Exception {
        var id = submit();
        api(owner,"POST",JOBS+"/"+job+"/close",revision(1),200);
        var before = db.queryForObject("SELECT cutoff FROM app.application_access",java.sql.Timestamp.class);
        review(id,"UNDER_REVIEW",0,200);
        review(id,"REJECTED",1,200);
        assertThat(db.queryForObject("SELECT cutoff FROM app.application_access",java.sql.Timestamp.class)).isEqualTo(before);
        api(applicant,"POST",submitPath(),selection,409);
        assertThat(api(owner,"GET",queue()+"/"+id,null,200).path("status").asText()).isEqualTo("REJECTED");
    }

    @Test
    void staleOrInvalidSessionsCannotStagePrivateDocuments() throws Exception {
        for (var role : new Role[]{Role.ADMIN,Role.RECRUITER}) {
            var browser = login(role);
            api(browser,"POST",submitPath(),selection,403);
            if (role == Role.ADMIN) api(browser,"GET",queue(),null,403);
        }
        db.update("UPDATE app.users SET email_verified_at=NULL WHERE id=?",applicant.id());
        api(applicant,"POST",submitPath(),selection,401);
        assertThat(count("job_application_upload_staging")).isZero();
    }

    @Test
    void confirmedPrivateDeletionIsRequiredEvenWhenHistoryExpiresDuringAnOutage() throws Exception {
        String id = submit();
        String key = object();
        var approval = new Approval(UUID.randomUUID(),Scope.ACCOUNT_DELETION,UUID.randomUUID(),UUID.randomUUID());
        executeErasure(applicant.id(),approval);
        db.update("UPDATE app.job_applications SET submitted_at=now()-interval '3 years',history_until=now()-interval '1 year'");
        doThrow(new IOException("unavailable")).doCallRealMethod().when(storage).delete(key);
        retention.processBatch();
        assertThat(count("job_applications")).isZero();
        assertThat(count("job_application_upload_staging")).isOne();
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isFalse();
        api(owner,"GET",queue()+"/"+id,null,404);
        db.update("UPDATE app.job_application_upload_staging SET retry_at=now()");
        retention.processBatch();
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isTrue();
        assertThat(storage.exists(key)).isFalse();
    }



    private final java.util.Map<UUID,Instruction> instructions = new java.util.concurrent.ConcurrentHashMap<>();

    private Instruction signed(Approval approval) {
        return new Instruction(approval, instructions.get(approval.requestId()).proof());
    }

    private void executeErasure(UUID subject, Approval approval) {
        instructions.computeIfAbsent(approval.requestId(), id -> register.register(subject, approval));
        privacy.revoke(subject, signed(approval));
    }

    private Approval approvedErasure() {
        return new Approval(UUID.randomUUID(), Scope.ACCOUNT_DELETION, UUID.randomUUID(), UUID.randomUUID());
    }

    @Test
    void deletingOnlyOwnedDraftsPreservesOtherListingsHistoryAndIndependentFiles() throws Exception {
        String id = submit();
        String file = object();
        String draft = api(owner, "POST", JOBS, DETAILS, 201).path("id").asText();
        String closed = publish();
        api(owner, "POST", JOBS + "/" + closed + "/close", revision(1), 200);
        var other = login(Role.RECRUITER);
        String unrelated = api(other, "POST", JOBS, DETAILS, 201).path("id").asText();
        api(other, "POST", JOBS + "/" + unrelated + "/publish", revision(0), 200);

        executeErasure(owner.id(), approvedErasure());
        assertThat(db.queryForObject("SELECT count(*) FROM app.jobs WHERE id=?::uuid", Integer.class, draft)).isZero();
        for (String retained : java.util.List.of(job, closed)) {
            assertThat(db.queryForObject("""
                    SELECT status='CLOSED' AND recruiter_id IS NULL FROM app.jobs WHERE id=?::uuid
                    """, Boolean.class, retained)).isTrue();
        }
        api(other, "GET", JOBS + "/" + unrelated, null, 200);
        api(null, "GET", "/api/v1/jobs/" + unrelated, null, 200);
        assertThat(api(applicant, "GET", MINE + "/" + id, null, 200).path("history")).hasSize(1);
        assertThat(storage.exists(file)).isTrue();
        download(applicant, MINE + "/" + id + "/resume", pdf);
    }

    @Test
    void approvalReplayCannotAffectASecondAccountAndRejectsConflictingOperatorsOrScope() throws Exception {
        var approval = approvedErasure();
        executeErasure(owner.id(), approval);
        var request = approval.requestId();
        assertThatThrownBy(() -> executeErasure(applicant.id(), new Approval(request, Scope.PRIVACY_ERASURE,
                approval.approvedBy(), approval.executedBy()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> executeErasure(applicant.id(), new Approval(request, approval.scope(),
                UUID.randomUUID(), approval.executedBy()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> executeErasure(applicant.id(), new Approval(request, approval.scope(),
                approval.approvedBy(), UUID.randomUUID()))).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> executeErasure(applicant.id(), approval))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("conflict");
        api(applicant, "GET", MINE, null, 200);
        api(owner, "GET", queue(), null, 401);
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.application_erasure_receipts WHERE request_id=?
                """, Integer.class, request)).isOne();
    }

    @Test
    void sameRequestIdSerializesConflictingSubjectsAndApprovalMetadata() throws Exception {
        var request = UUID.randomUUID();
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> executeApproval(applicant.id(), request, ready));
            var second = pool.submit(() -> executeApproval(owner.id(), request, ready));
            assertThat(java.util.List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.users WHERE id IN (?,?) AND status='SUSPENDED'
                """, Integer.class, applicant.id(), owner.id())).isOne();
    }

    private boolean executeApproval(UUID subject, UUID requestId, CountDownLatch ready) throws Exception {
        var instruction = new Approval(requestId, Scope.ACCOUNT_DELETION, UUID.randomUUID(), UUID.randomUUID());
        ready.countDown();
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            privacy.revoke(subject, register.register(subject, instruction));
            return true;
        } catch (IllegalArgumentException conflict) {
            assertThat(conflict.getMessage()).containsIgnoringCase("conflict");
            return false;
        }
    }

    @Test
    void anInterruptedErasureRollsBackTheReceiptAndCanBeRetriedWithTheSameApproval() throws Exception {
        String id = submit();
        var approval = approvedErasure();
        db.execute("""
                ALTER TABLE app.job_application_attachments ADD CONSTRAINT simulate_erasure_failure
                CHECK (state <> 'PURGE_PENDING')
                """);
        try {
            assertThatThrownBy(() -> executeErasure(applicant.id(), approval))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        } finally {
            db.execute("ALTER TABLE app.job_application_attachments DROP CONSTRAINT simulate_erasure_failure");
        }
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isFalse();
        assertThat(register.register(applicant.id(), approval).proof()).isEqualTo(signed(approval).proof());
        download(applicant, MINE + "/" + id + "/resume", pdf);
        executeErasure(applicant.id(), approval);
        api(applicant, "GET", MINE, null, 401);
        retention.processBatch();
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isTrue();
    }

    @Test
    void erasureDuringPrivateCopyWinsBeforeFinalAdmissionAndInvalidatesFreshLogin() throws Exception {
        String loginEmail = users.findById(applicant.id()).orElseThrow().getEmail();
        String password = UUID.randomUUID() + "Az1!";
        db.update("UPDATE app.users SET password_hash=? WHERE id=?", encoder.encode(password), applicant.id());
        var credentials = new LoginRequest(loginEmail, password);
        assertThat(client.postForEntity("/api/v1/auth/login",credentials,String.class).getStatusCode().value()).isEqualTo(200);
        var approval = approvedErasure();
        doAnswer(invocation -> {
            invocation.callRealMethod();
            executeErasure(applicant.id(), approval);
            return null;
        }).when(storage).store(startsWith(ResumeStorage.APPLICATION_PREFIX), any(byte[].class), anyString());
        assertThat(postStatus(selection)).isEqualTo(403);
        api(applicant, "GET", MINE, null, 401);
        assertThat(client.postForEntity("/api/v1/auth/login",credentials,String.class).getStatusCode().value()).isEqualTo(401);
        assertThat(count("job_applications")).isZero();
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isFalse();
        expireReservations();
        retention.processBatch();
        assertThat(privacy.verifyCompletion(applicant.id(), signed(approval)).moduleComplete()).isTrue();
    }

    @Test
    void withdrawalOfFileAccessDuringVerifiedReadPreventsBinaryHeaders() throws Exception {
        var id = submit();
        String key = object();
        doAnswer(call -> {
            Object stream = call.callRealMethod();
            executeErasure(owner.id(), approvedErasure());
            return stream;
        }).when(storage).open(key);
        var req = HttpRequest.newBuilder(URI.create(client.getRootUri()+queue()+"/"+id+"/resume"))
                .header("Cookie",owner.cookie()).GET().build();
        var response = http.send(req, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Content-Disposition")).isEmpty();
        api(owner, "GET", queue(), null, 401);
        download(applicant, MINE+"/"+id+"/resume", pdf);
    }

    @Test
    void lateProviderWriteAfterAReapedReservationIsRediscoveredOnTheNextInventoryPass() throws Exception {
        String source = db.queryForObject("SELECT object_key::text FROM app.resume_versions WHERE id=?::uuid",
                String.class,version);
        var delayed = new java.util.concurrent.atomic.AtomicReference<String>();
        doAnswer(call -> {
            String key = call.getArgument(0);
            delayed.set(key);
            // Emulate a paused PUT. Advance the database only, with the HTTP request still in flight.
            expireReservations();
            retention.processBatch();
            assertThat(count("job_application_upload_staging")).isZero();
            call.callRealMethod();
            return null;
        }).when(storage).store(startsWith(ResumeStorage.APPLICATION_PREFIX), any(byte[].class), anyString());
        assertThat(postStatus(selection)).isEqualTo(503);
        String key = delayed.get();
        assertThat(count("job_applications")).isZero();
        assertThat(storage.exists(key)).isTrue();
        retention.reconcile();
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.job_application_upload_staging WHERE object_key=?::uuid
                """, Integer.class, key.substring(ResumeStorage.APPLICATION_PREFIX.length()))).isOne();
        expireReservations();
        retention.processBatch();
        assertThat(storage.exists(key)).isFalse();
        assertThat(storage.exists(source)).isTrue();
    }



    @Autowired org.springframework.transaction.PlatformTransactionManager manager;

    // Establish a real PostgreSQL wait edge on this test's backend, independent of thread scheduling.
    private void awaitBlockedWriter(int blocker) {
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(8)).until(() ->
                Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS(SELECT FROM pg_stat_activity WHERE datname=current_database()
                            AND ?=ANY(pg_blocking_pids(pid)))
                        """, Boolean.class, blocker)));
    }

    @Test
    void aQueuedRecruiterCannotAdvanceAnApplicationAfterOwnershipIsRevoked() throws Exception {
        String id = submit();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = new org.springframework.transaction.support.TransactionTemplate(manager).execute(tx -> {
                int blocker = db.queryForObject("SELECT pg_backend_pid()",Integer.class);
                db.queryForList("SELECT id FROM app.jobs WHERE id=?::uuid FOR UPDATE", UUID.class,job);
                var review = pool.submit(() -> change("PATCH",queue()+"/"+id+"/status",owner,
                        "{\"status\":\"UNDER_REVIEW\",\"expectedRevision\":0}",new CountDownLatch(1)));
                awaitBlockedWriter(blocker);
                executeErasure(owner.id(), approvedErasure());
                return review;
            });
            assertThat(pending.get(15,TimeUnit.SECONDS)).isEqualTo(404);
        }
        var detail = api(applicant,"GET",MINE+"/"+id,null,200);
        assertThat(detail.path("revision").asLong()).isZero();
        assertThat(detail.path("history")).hasSize(1);
    }

    @Test
    void finalizationHoldingTheReservationFencesBothTheSweeperAndInventory() throws Exception {
        // Pause just before commit, after deleting the reservation in the uncommitted transaction.
        var table = "app.job_application_upload_staging";
        db.execute("""
                CREATE FUNCTION app.pause_reservation_release() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    PERFORM pg_advisory_xact_lock(14404401);
                    RETURN OLD;
                END $$
                """);
        db.execute("CREATE TRIGGER pause_release AFTER DELETE ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION app.pause_reservation_release()");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
             var connection = postgres.createConnection("")) {
            try (var lock = connection.createStatement()) {
                connection.setAutoCommit(false);
                int blocker;
                try (var result = lock.executeQuery("SELECT pg_backend_pid(),pg_advisory_xact_lock(14404401)")) {
                    result.next();
                    blocker = result.getInt(1);
                }
                var submit = pool.submit(() -> postStatus(selection));
                java.util.concurrent.Future<Boolean> inventory;
                try {
                    awaitBlockedWriter(blocker);
                    inventory = pool.submit(() -> {
                        retention.reconcile();
                        return true;
                    });
                    // Release the gate on either a finished inventory or a demonstrated wait on the finalizer.
                    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(8)).until(() ->
                            inventory.isDone() || Boolean.TRUE.equals(db.queryForObject("""
                                    SELECT EXISTS(SELECT FROM pg_stat_activity x, pg_stat_activity y
                                        WHERE ?=ANY(pg_blocking_pids(x.pid)) AND x.pid=ANY(pg_blocking_pids(y.pid)))
                                    """, Boolean.class, blocker)));
                    retention.processBatch();
                    // Earlier cases leave other private keys in the shared bucket for inventory.
                    assertThat(db.queryForObject("""
                            SELECT count(*) FROM app.job_application_upload_staging WHERE owner_id=?
                            """, Integer.class, applicant.id())).isOne();
                    assertThat(count("job_applications")).isZero();
                } finally {
                    connection.rollback();
                }
                assertThat(submit.get(15,TimeUnit.SECONDS)).isEqualTo(201);
                assertThat(inventory.get(15,TimeUnit.SECONDS)).isTrue();
            }
        } finally {
            db.execute("DROP TRIGGER pause_release ON " + table);
            db.execute("DROP FUNCTION app.pause_reservation_release()");
        }
        retention.reconcile();
        var liveKey = UUID.fromString(object().substring(ResumeStorage.APPLICATION_PREFIX.length()));
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.job_application_upload_staging WHERE object_key=?
                """, Integer.class, liveKey)).isZero();
        expireReservations();
        retention.processBatch();
        assertThat(storage.exists(object())).isTrue();
    }

    @Test
    void evenAnOldConflictingCleanupRecordCannotDeleteACommittedAttachment() throws Exception {
        String id = submit();
        String key = object();
        db.update("""
                INSERT INTO app.job_application_upload_staging(object_key,created_at,expires_at)
                SELECT object_key,now()-interval '1 hour',now()-interval '1 minute'
                FROM app.job_application_attachments WHERE application_id=?::uuid
                """, id);
        retention.processBatch();
        assertThat(storage.exists(key)).isTrue();
        download(applicant, MINE+"/"+id+"/resume", pdf);
    }

    @Test
    void localPrivateCopyClosesSynchronouslyAndCannotReplaceAnExistingKey(@org.junit.jupiter.api.io.TempDir Path root)
            throws Exception {
        var local = new com.nakshatra.resume.storage.LocalResumeStorage(root);
        String key = ResumeStorage.applicationKey(UUID.randomUUID());
        assertThat(local.acknowledgesSingleWrite()).isTrue();
        local.store(key, pdf, "application/pdf");
        assertThatThrownBy(() -> local.store(key, new byte[1], "application/pdf"))
                .isInstanceOf(java.nio.file.FileAlreadyExistsException.class);
        try (var contents = local.open(key)) {
            assertThat(contents.readAllBytes()).isEqualTo(pdf);
        }
        local.delete(key);
        assertThat(local.exists(key)).isFalse();
        var target = java.nio.file.Files.write(root.resolve("outside"), pdf);
        java.nio.file.Files.createSymbolicLink(root.resolve(key), target);
        assertThatThrownBy(() -> local.exists(key)).isInstanceOf(IOException.class);
        local.delete(key);
        assertThat(java.nio.file.Files.readAllBytes(target)).isEqualTo(pdf);
    }

    @Test
    void onlyThePreapprovedSubjectCanWinEvenWithIdenticalOperatorsAndScope() throws Exception {
        var instruction = register.register(applicant.id(), approvedErasure());
        var start = new CountDownLatch(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var correct = pool.submit(() -> {
                start.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                privacy.revoke(applicant.id(), instruction);
                return privacy.verifyCompletion(applicant.id(), instruction).moduleComplete();
            });
            var wrong = pool.submit(() -> {
                start.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> privacy.revoke(owner.id(), instruction)).isInstanceOf(IllegalArgumentException.class);
                return true;
            });
            assertThat(correct.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(wrong.get(15, TimeUnit.SECONDS)).isTrue();
        }
        api(owner, "GET", queue(), null, 200);
    }

    @Test
    void privateWriterAcknowledgementAfterRevocationRequiresAnotherDeletion() throws Exception {
        var ticket = register.register(applicant.id(), approvedErasure());
        var late = new java.util.concurrent.atomic.AtomicReference<String>();
        doAnswer(call -> {
            String key = call.getArgument(0);
            late.set(key);
            privacy.revoke(applicant.id(), ticket);
            expireReservations();
            retention.processBatch();
            assertThat(count("job_application_unsettled_writes")).isOne();
            assertThat(privacy.verifyCompletion(applicant.id(),ticket).writersSettled()).isFalse();
            call.callRealMethod();
            return null;
        }).when(storage).store(startsWith(ResumeStorage.APPLICATION_PREFIX), any(byte[].class), anyString());
        assertThat(postStatus(selection)).isEqualTo(503);
        assertThat(storage.exists(late.get())).isTrue();
        var acknowledged = privacy.verifyCompletion(applicant.id(),ticket);
        assertThat(acknowledged.writersSettled()).isTrue();
        assertThat(acknowledged.objectsDeleted()).isFalse();
        assertThat(acknowledged.moduleComplete()).isFalse();
        retention.processBatch();
        assertThat(storage.exists(late.get())).isFalse();
        assertThat(privacy.verifyCompletion(applicant.id(),ticket).moduleComplete()).isTrue();
    }

    @Test
    void independentRegisterRejectsSwappedSubjectAndAlteredInstructionsBeforeFirstUse() {
        var approval = approvedErasure();
        var instruction = register.register(applicant.id(), approval);
        assertThat(register.register(applicant.id(), approval).proof()).isEqualTo(instruction.proof());
        assertThatThrownBy(() -> register.register(owner.id(), approval)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> privacy.revoke(owner.id(), instruction)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> privacy.revoke(applicant.id(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Instruction(approval, null)).isInstanceOf(IllegalArgumentException.class);
        byte[] forged = instruction.proof();
        forged[31] ^= 1;
        assertThatThrownBy(() -> privacy.revoke(applicant.id(), new Instruction(approval, forged)))
                .isInstanceOf(IllegalArgumentException.class);
        var id = approval.requestId();
        for (var changed : java.util.List.of(
                new Approval(id, Scope.PRIVACY_ERASURE, approval.approvedBy(), approval.executedBy()),
                new Approval(id, approval.scope(), UUID.randomUUID(), approval.executedBy()),
                new Approval(id, approval.scope(), approval.approvedBy(), UUID.randomUUID()))) {
            assertThatThrownBy(() -> privacy.revoke(applicant.id(), new Instruction(changed, instruction.proof())))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(db.queryForObject("SELECT count(*) FROM app.application_erasure_receipts WHERE request_id=?",
                Integer.class, id)).isZero();
        privacy.revoke(applicant.id(), instruction);
        assertThatThrownBy(() -> privacy.verifyCompletion(owner.id(), instruction))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> privacy.verifyCompletion(applicant.id(), new Instruction(approval, forged)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(privacy.verifyCompletion(applicant.id(), instruction).moduleComplete()).isTrue();
    }

    @Test
    void legacyReceiptWithoutASubjectProofCannotBeClaimedByEitherAccount() {
        var approval = approvedErasure();
        db.update("""
                INSERT INTO app.application_erasure_receipts(request_id,scope,approved_by,executed_by,approved_at)
                VALUES (?,?,?,?,statement_timestamp())
                """, approval.requestId(), approval.scope().name(), approval.approvedBy(), approval.executedBy());
        for (var subject : java.util.List.of(owner.id(), applicant.id())) {
            assertThatThrownBy(() -> register.register(subject, approval)).isInstanceOf(IllegalArgumentException.class);
            var forged = new Instruction(approval, new byte[32]);
            assertThatThrownBy(() -> privacy.revoke(subject, forged)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> privacy.verifyCompletion(subject, forged)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void independentOperationKeysAndStoredProofIntegrityAreRequired() {
        var first = approvedErasure();
        var other = approvedErasure();
        var ticket = register.register(applicant.id(), first);
        register.register(applicant.id(), other);
        assertThat(db.queryForObject("""
                SELECT count(DISTINCT operation_key) FROM app.application_erasure_verification
                WHERE request_id IN (?,?)
                """, Integer.class, first.requestId(), other.requestId())).isEqualTo(2);
        db.update("""
                UPDATE app.application_erasure_verification SET proof=set_byte(proof,0,get_byte(proof,0) # 1)
                WHERE request_id=?
                """, first.requestId());
        assertThatThrownBy(() -> privacy.revoke(applicant.id(), ticket)).isInstanceOf(IllegalArgumentException.class);
    }

    private void expireProof(UUID request) {
        db.update("UPDATE app.application_erasure_verification SET expires_at=clock_timestamp() WHERE request_id=?", request);
    }

    @Test
    void successfulExecutionStartsOneFixedWindowAndRetirementNeverReopensTheId() {
        var approval = approvedErasure();
        var request = approval.requestId();
        var instruction = register.register(applicant.id(), approval);
        db.update("""
                UPDATE app.application_erasure_verification SET registered_at=now()-interval '60 days'
                WHERE request_id=?
                """, request);
        privacy.revoke(applicant.id(), instruction);
        var expiry = "SELECT expires_at FROM app.application_erasure_verification WHERE request_id=?";
        var deadline = db.queryForObject(expiry, java.sql.Timestamp.class, request);
        assertThat(db.queryForObject("""
                SELECT expires_at=revoked_at+interval '720 hours' FROM app.application_erasure_verification
                JOIN app.application_erasure_receipts USING(request_id) WHERE request_id=?
                """, Boolean.class, request)).isTrue();
        privacy.revoke(applicant.id(), instruction);
        assertThat(db.queryForObject(expiry, java.sql.Timestamp.class, request)).isEqualTo(deadline);
        db.update("UPDATE app.application_erasure_verification SET expires_at=now()+interval '1 minute' WHERE request_id=?",request);
        assertThat(privacy.verifyCompletion(applicant.id(), instruction).moduleComplete()).isTrue();
        expireProof(request);
        assertThatThrownBy(() -> privacy.verifyCompletion(applicant.id(), instruction)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> privacy.revoke(applicant.id(), instruction)).isInstanceOf(IllegalArgumentException.class);
        retention.processBatch();
        assertThat(db.queryForList(expiry, request)).isEmpty();
        assertThat(db.queryForObject("SELECT count(*) FROM app.application_erasure_receipts WHERE request_id=?",
                Integer.class, request)).isOne();
        assertThatThrownBy(() -> privacy.verifyCompletion(applicant.id(), instruction)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> register.register(owner.id(), approval)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> register.register(applicant.id(), approval)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ambiguousWriteSurvivesAbsenceRestartHistoryAndProofRetirement() throws Exception {
        String source = db.queryForObject("SELECT object_key::text FROM app.resume_versions WHERE id=?::uuid",
                String.class,version);
        doThrow(new java.net.SocketTimeoutException()).doCallRealMethod().when(storage)
                .store(startsWith(ResumeStorage.APPLICATION_PREFIX),any(byte[].class),anyString());
        assertThat(postStatus(selection)).isEqualTo(503);
        UUID key = db.queryForObject("SELECT object_key FROM app.job_application_upload_staging", UUID.class);
        String path = ResumeStorage.applicationKey(key);
        expireReservations();
        retention.processBatch();
        String pending = "SELECT count(*) FROM app.job_application_unsettled_writes WHERE object_key=? AND settled_at IS NULL";
        assertThat(db.queryForObject(pending+" AND last_absent_at IS NOT NULL",Integer.class,key)).isOne();
        assertThat(storage.exists(path)).isFalse();
        submit();
        var approval = approvedErasure();
        var instruction = register.register(applicant.id(), approval);
        privacy.revoke(applicant.id(), instruction);
        db.update("UPDATE app.job_applications SET submitted_at=now()-interval '3 years',history_until=now()-interval '1 year'");
        retention.processBatch();
        assertThat(count("job_applications")).isZero();
        var status = privacy.verifyCompletion(applicant.id(), instruction);
        assertThat(status.accessRevoked()).isTrue();
        assertThat(status.linksSevered()).isTrue();
        assertThat(status.writersSettled()).isFalse();
        assertThat(status.objectsDeleted()).isFalse();
        assertThat(status.moduleComplete()).isFalse();
        assertThat(db.queryForObject(pending+" AND erasure_id=? AND cleanup_group IS NULL",
                Integer.class,key,approval.requestId())).isOne();

        expireProof(approval.requestId());
        var restarted = new ApplicationRetention(db, manager, storage, lifecycleEvents);
        restarted.processBatch();
        assertThatThrownBy(() -> privacy.verifyCompletion(applicant.id(), instruction))
                .isInstanceOf(IllegalArgumentException.class);
        storage.store(path, pdf, "application/pdf");
        restarted.reconcile();
        db.update("UPDATE app.job_application_unsettled_writes SET retry_at=now() WHERE object_key=?", key);
        restarted.processBatch();
        assertThat(storage.exists(path)).isFalse();
        assertThat(storage.exists(source)).isTrue();
        assertThat(db.queryForObject(pending+" AND retry_at>now() AND claim_id IS NULL",Integer.class,key)).isOne();
    }

    @Test
    void settledTicketNeedsAFreshVerifiedDeleteAndUnknownWritersCannotStarveIt() throws Exception {
        UUID key = UUID.randomUUID();
        String path = ResumeStorage.applicationKey(key);
        storage.store(path,pdf,"application/pdf");
        db.update("""
                INSERT INTO app.job_application_unsettled_writes(object_key,due_since,retry_at)
                SELECT gen_random_uuid(),now()-interval '25 hours',now()-interval '1 hour' FROM generate_series(1,25)
                """);
        db.update("""
                INSERT INTO app.job_application_unsettled_writes(object_key,due_since,settled_at)
                VALUES (?,now(),now())
                """,key);
        retention.processBatch();
        assertThat(storage.exists(path)).isTrue();
        assertThat(count("job_application_unsettled_writes")).isEqualTo(26);
        assertThat(db.queryForObject("SELECT count(*) FROM app.job_application_unsettled_writes WHERE retry_at>now()",
                Integer.class)).isEqualTo(25);
        doReturn(true).doCallRealMethod().when(storage).exists(path);
        retention.processBatch();
        assertThat(db.queryForObject("""
                SELECT failures FROM app.job_application_unsettled_writes WHERE object_key=?
                """,Integer.class,key)).isOne();
        db.update("UPDATE app.job_application_unsettled_writes SET retry_at=now() WHERE object_key=?",key);
        retention.processBatch();
        assertThat(count("job_application_unsettled_writes")).isEqualTo(25);
        assertThat(storage.exists(path)).isFalse();
    }
}
