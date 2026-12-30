package com.nakshatra.application.service;

import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.auth.service.CalendarParticipants;
import com.nakshatra.common.exception.ResourceNotFoundException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Application owns the access predicate, including retained snapshots, roles and both account links. */
@Service
public class InterviewAccess {
    public record Owner(UUID user, boolean recruiter) {
        public String predicate() {
            return recruiter ? "a.recruiter_id=?" : "a.applicant_id=?";
        }
    }

    public record Parent(UUID id, UUID job, UUID applicant, UUID recruiter, long revision,
                         ApplicationStatus status, Instant cutoff) {
        public boolean eligible() { return status == ApplicationStatus.SHORTLISTED; }
    }

    // Alias a is always app.application_access. Use the same predicate for calendars, pages and counts.
    private static final String ACCESS = """
            a.state='AVAILABLE' AND a.applicant_snapshot IS NOT NULL AND a.applicant_id <> a.recruiter_id
            AND EXISTS (SELECT FROM app.jobs job WHERE job.id=a.job_id AND job.status IN ('PUBLISHED','CLOSED'))
            AND a.history_until > %1$s AND a.cutoff > %1$s
            AND EXISTS (SELECT FROM app.users u JOIN app.user_roles r ON r.user_id=u.id
                        WHERE u.id=a.applicant_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                          AND r.role='APPLICANT')
            AND EXISTS (SELECT FROM app.users u JOIN app.user_roles r ON r.user_id=u.id
                        WHERE u.id=a.recruiter_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                          AND r.role='RECRUITER')
            """;

    public static final String VISIBLE = ACCESS.formatted("statement_timestamp()");
    public static final String SNAPSHOT = ACCESS.formatted("transaction_timestamp()");

    private final JdbcTemplate db;
    private final CalendarParticipants accounts;

    public InterviewAccess(JdbcTemplate db, CalendarParticipants accounts) {
        this.db = db;
        this.accounts = accounts;
    }

    public static ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Interview unavailable");
    }

    public Parent resolve(Owner owner, UUID id, UUID job) {
        var parent = db.query("""
                SELECT a.id,a.job_id,a.applicant_id,a.recruiter_id,a.revision,a.status,least(a.cutoff,a.history_until)
                FROM app.application_access a WHERE a.id=? AND
                """ + owner.predicate() + " AND " + VISIBLE,
                (r, n) -> new Parent(id, r.getObject(2, UUID.class), r.getObject(3, UUID.class),
                        r.getObject(4, UUID.class), r.getLong(5), ApplicationStatus.valueOf(r.getString(6)),
                        r.getTimestamp(7).toInstant()), id, owner.user()).stream().findFirst().orElseThrow(InterviewAccess::missing);
        if (job != null && !job.equals(parent.job())) throw missing();
        return parent;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Parent lock(Owner owner, UUID id, UUID job) {
        var hint = resolve(owner, id, job);
        if (!accounts.lock(hint.applicant(), hint.recruiter())
                || db.queryForList("SELECT id FROM app.jobs WHERE id=? AND recruiter_id=? FOR UPDATE",
                        UUID.class, hint.job(), hint.recruiter()).isEmpty()
                || db.queryForList("SELECT id FROM app.job_applications WHERE id=? AND job_id=? AND applicant_id=? FOR UPDATE",
                        UUID.class, id, hint.job(), hint.applicant()).isEmpty()) throw missing();
        return resolve(owner, id, hint.job());
    }

    public Instant now() {
        return db.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
    }
}
