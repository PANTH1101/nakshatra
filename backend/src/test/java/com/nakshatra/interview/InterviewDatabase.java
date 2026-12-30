package com.nakshatra.interview;

import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import com.nakshatra.interview.service.InterviewService;
import com.nakshatra.interview.service.InterviewService.Offer;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@org.testcontainers.junit.jupiter.Testcontainers
@org.springframework.test.annotation.DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.resume.parsing.worker-enabled=false", "app.application.cleanup.enabled=false"})
@ActiveProfiles("test")
abstract class InterviewDatabase {
    @org.testcontainers.junit.jupiter.Container
    static final org.testcontainers.containers.PostgreSQLContainer<?> pg =
            new org.testcontainers.containers.PostgreSQLContainer<>("postgres:16-alpine");

    @org.springframework.test.context.DynamicPropertySource
    static void database(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", pg::getJdbcUrl);
        registry.add("spring.datasource.username", pg::getUsername);
        registry.add("spring.datasource.password", pg::getPassword);
        registry.add("spring.flyway.url", pg::getJdbcUrl);
        registry.add("spring.flyway.user", pg::getUsername);
        registry.add("spring.flyway.password", pg::getPassword);
    }

    @Autowired JdbcTemplate db;
    @Autowired InterviewService service;
    @Autowired TransactionTemplate tx;

    record Pair(UUID recruiter, UUID applicant, UUID job, UUID application) {
        Owner candidate() { return new Owner(applicant, false); }
        Owner manager() { return new Owner(recruiter, true); }
    }

    UUID account(String role) {
        var id = UUID.randomUUID();
        db.update("INSERT INTO app.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",
                id, id + "@example.invalid");
        db.update("INSERT INTO app.user_roles(user_id,role) VALUES (?,?)", id, role);
        return id;
    }

    Pair pair() {
        return pair(account("RECRUITER"), account("APPLICANT"));
    }

    Pair pair(UUID owner, UUID candidate) {
        return pair(owner, candidate, 90);
    }

    Pair shortRetention() {
        return pair(account("RECRUITER"), account("APPLICANT"), 1);
    }

    private Pair pair(UUID owner, UUID candidate, int days) {
        UUID job = db.queryForObject("""
                INSERT INTO app.jobs(recruiter_id,title,company_display_name,description,employment_type,workplace_type,
                    status,created_at,published_at,updated_at)
                VALUES (?,'Engineer','Example','Synthetic role','FULL_TIME','REMOTE','PUBLISHED',now(),now(),now())
                RETURNING id
                """, UUID.class, owner);
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO app.job_applications(id,job_id,applicant_id,status,revision,submitted_at,updated_at,
                    snapshot_schema_version,job_revision,profile_revision,job_snapshot,applicant_snapshot,
                    event_days,max_days,history_until)
                VALUES (?,?,?,'SUBMITTED',0,now(),now(),1,0,0,
                    '{"title":"Engineer","companyDisplayName":"Example","location":"Surat"}','{"fullName":"Candidate"}',
                    ?,365,now()+interval '1 year')
                """, id, job, candidate, days);
        db.update("""
                INSERT INTO app.job_application_attachments(application_id,object_key,source_version_id,version_number,
                    original_filename,content_type,size_bytes,sha256,state,purge_after)
                VALUES (?,gen_random_uuid(),gen_random_uuid(),1,'fixture.pdf','application/pdf',10,repeat('a',64),
                    'AVAILABLE',now()+interval '365 days')
                """, id);
        db.update("UPDATE app.job_applications SET status='SHORTLISTED',revision=2 WHERE id=?", id);
        return new Pair(owner, candidate, job, id);
    }

    final OffsetDateTime start = OffsetDateTime.now(ZoneOffset.UTC).plusDays(3).truncatedTo(ChronoUnit.MINUTES);

    Offer offer(int offset) {
        return new Offer(InterviewSlot.of(start.plusMinutes(offset), "UTC", 45), InterviewMode.ONLINE,
                "Round", "https://room.example.invalid/private");
    }

    UUID schedule(Pair pair, int offset) {
        return service.schedule(pair.recruiter(), pair.job(), pair.application(), 2, offer(offset));
    }

    String status(UUID id) {
        return db.queryForObject("SELECT status FROM app.interviews WHERE id=?", String.class, id);
    }
}
