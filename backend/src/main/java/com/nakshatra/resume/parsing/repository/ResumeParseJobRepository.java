package com.nakshatra.resume.parsing.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import com.nakshatra.resume.parsing.dto.ResumeParseJob;
import com.nakshatra.resume.parsing.dto.ResumeParseStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ResumeParseJobRepository {
    private static final String ACTIVE = "status IN ('QUEUED', 'PROCESSING', 'READY_FOR_REVIEW')";
    private static final String LIVE_LEASE = """
            WHERE id = ? AND status = 'PROCESSING' AND lease_token = ?
              AND lease_expires_at > clock_timestamp() AND expires_at > clock_timestamp()
            """;
    private static final int MAINTENANCE_BATCH = 100;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public ResumeParseJobRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record Claim(UUID jobId, UUID ownerId, UUID resumeId, UUID versionId, UUID leaseToken, int attemptCount,
            boolean geminiConsented, boolean recoveredLease, long waitMs, long overdueMs) {}

    public ResumeParseJob start(UUID versionId, Duration ttl, boolean gemini) {
        if (gemini) {
            jdbc.update("""
                    UPDATE app.resume_parse_jobs SET status = 'DISCARDED', updated_at = clock_timestamp(),
                        lease_token = NULL, lease_expires_at = NULL, candidate_draft = NULL, profile_revision = NULL
                    WHERE resume_version_id = ? AND gemini_consented_at IS NULL AND
                    """ + ACTIVE, versionId);
        }
        UUID id = UUID.randomUUID();
        return jdbc.queryForObject("""
                INSERT INTO app.resume_parse_jobs (id, resume_version_id, expires_at, gemini_consented_at)
                VALUES (?, ?, clock_timestamp() + (? * interval '1 millisecond'),
                        CASE WHEN ? THEN clock_timestamp() END)
                ON CONFLICT (resume_version_id) WHERE
                """ + ACTIVE + """
                 DO UPDATE SET resume_version_id = EXCLUDED.resume_version_id
                RETURNING *
                """, this::mapJob, id, versionId, ttl.toMillis(), gemini);
    }

    public Optional<ResumeParseJob> find(UUID versionId, UUID id) {
        return jdbc.query("SELECT * FROM app.resume_parse_jobs WHERE resume_version_id = ? AND id = ?",
                this::mapJob, versionId, id).stream().findFirst();
    }

    public Optional<ResumeParseJob> findReviewableForUpdate(UUID versionId, UUID id) {
        return jdbc.query("""
                SELECT * FROM app.resume_parse_jobs WHERE resume_version_id = ? AND id = ?
                    AND status = 'READY_FOR_REVIEW' AND expires_at > clock_timestamp()
                FOR UPDATE
                """, this::mapJob, versionId, id).stream().findFirst();
    }

    public void expireVersion(UUID versionId) {
        jdbc.update("""
                UPDATE app.resume_parse_jobs SET status = 'EXPIRED', updated_at = clock_timestamp(),
                    lease_token = NULL, lease_expires_at = NULL, candidate_draft = NULL, profile_revision = NULL
                WHERE resume_version_id = ? AND expires_at <= clock_timestamp() AND
                """ + ACTIVE, versionId);
    }

    public boolean discard(UUID versionId, UUID id) {
        return jdbc.update("""
                UPDATE app.resume_parse_jobs SET status = 'DISCARDED', updated_at = clock_timestamp(),
                    lease_token = NULL, lease_expires_at = NULL, candidate_draft = NULL, profile_revision = NULL,
                    failure_code = NULL
                WHERE resume_version_id = ? AND id = ? AND expires_at > clock_timestamp()
                    AND status IN ('QUEUED', 'PROCESSING', 'READY_FOR_REVIEW', 'FAILED')
                """, versionId, id) == 1;
    }

    public void expireBatch() {
        jdbc.update("""
                WITH due AS (
                    SELECT id FROM app.resume_parse_jobs
                    WHERE expires_at <= clock_timestamp() AND
                """ + ACTIVE + """
                    ORDER BY expires_at, id LIMIT ? FOR UPDATE SKIP LOCKED
                )
                UPDATE app.resume_parse_jobs AS job SET status = 'EXPIRED', updated_at = clock_timestamp(),
                    lease_token = NULL, lease_expires_at = NULL, candidate_draft = NULL, profile_revision = NULL
                FROM due WHERE job.id = due.id
                """, MAINTENANCE_BATCH);
    }

    public void failExhaustedLeases(int maxAttempts) {
        jdbc.update("""
                WITH due AS (
                    SELECT id FROM app.resume_parse_jobs WHERE status = 'PROCESSING'
                      AND lease_expires_at <= clock_timestamp() AND expires_at > clock_timestamp()
                      AND attempt_count >= ?
                    ORDER BY lease_expires_at, id LIMIT ? FOR UPDATE SKIP LOCKED
                )
                UPDATE app.resume_parse_jobs AS job SET status = 'FAILED', updated_at = clock_timestamp(),
                    lease_token = NULL, lease_expires_at = NULL, failure_code = 'LEASE_EXHAUSTED'
                FROM due WHERE job.id = due.id
                """, maxAttempts, MAINTENANCE_BATCH);
    }

    public Optional<Claim> claim(Duration lease, int maxAttempts) {
        return jdbc.query("""
                WITH candidate AS (
                    SELECT job.id, resume.id AS resume_id, resume.applicant_id,
                        job.status = 'PROCESSING' AS recovered_lease, job.updated_at AS previous_update,
                        CASE WHEN job.status = 'PROCESSING' THEN job.lease_expires_at
                             ELSE job.next_attempt_at END AS eligible_at
                    FROM app.resume_parse_jobs job
                    JOIN app.resume_versions version ON version.id = job.resume_version_id
                    JOIN app.resumes resume ON resume.id = version.resume_id
                    JOIN app.users account ON account.id = resume.applicant_id
                    WHERE NOT resume.deletion_pending AND account.status = 'ACTIVE'
                      AND account.email_verified_at IS NOT NULL
                      AND EXISTS (SELECT 1 FROM app.user_roles
                                  WHERE user_id = account.id AND role = 'APPLICANT')
                      AND job.expires_at > clock_timestamp() AND job.attempt_count < ?
                      AND ((job.status = 'QUEUED' AND job.next_attempt_at <= clock_timestamp())
                           OR (job.status = 'PROCESSING' AND job.lease_expires_at <= clock_timestamp()))
                    ORDER BY job.next_attempt_at, job.created_at, job.id LIMIT 1 FOR UPDATE OF job SKIP LOCKED
                )
                UPDATE app.resume_parse_jobs AS job SET status = 'PROCESSING', updated_at = clock_timestamp(),
                    attempt_count = attempt_count + 1, lease_token = ?,
                    lease_expires_at = clock_timestamp() + (? * interval '1 millisecond')
                FROM candidate WHERE job.id = candidate.id
                RETURNING job.id, job.resume_version_id, job.lease_token, job.attempt_count,
                    candidate.resume_id, candidate.applicant_id, job.gemini_consented_at, candidate.recovered_lease,
                    greatest(0, extract(epoch FROM job.updated_at - candidate.previous_update) * 1000)::bigint AS wait_ms,
                    greatest(0, extract(epoch FROM job.updated_at - candidate.eligible_at) * 1000)::bigint AS overdue_ms
                """, (row, index) -> new Claim(row.getObject("id", UUID.class), row.getObject("applicant_id", UUID.class),
                        row.getObject("resume_id", UUID.class), row.getObject("resume_version_id", UUID.class),
                        row.getObject("lease_token", UUID.class), row.getInt("attempt_count"),
                        row.getObject("gemini_consented_at") != null, row.getBoolean("recovered_lease"),
                        row.getLong("wait_ms"), row.getLong("overdue_ms")),
                maxAttempts, UUID.randomUUID(), lease.toMillis()).stream().findFirst();
    }

    public boolean eligible(Claim claim) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM app.resume_versions version
                    JOIN app.resumes resume ON resume.id = version.resume_id
                    JOIN app.users account ON account.id = resume.applicant_id
                    WHERE version.id = ? AND resume.id = ? AND resume.applicant_id = ?
                      AND NOT resume.deletion_pending AND account.status = 'ACTIVE'
                      AND account.email_verified_at IS NOT NULL
                      AND EXISTS (SELECT 1 FROM app.user_roles
                                  WHERE user_id = account.id AND role = 'APPLICANT'))
                """, Boolean.class, claim.versionId(), claim.resumeId(), claim.ownerId()));
    }

    public boolean hasGenerationBudget(Claim claim, Duration timeout) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM app.resume_parse_jobs
                """ + LIVE_LEASE + """
                  AND least(lease_expires_at, expires_at) > clock_timestamp() + (? * interval '1 millisecond'))
                """, Boolean.class, claim.jobId(), claim.leaseToken(), timeout.toMillis()));
    }

    public boolean publish(Claim claim, ResumeCandidateDraft draft, long profileRevision) {
        return jdbc.update("""
                UPDATE app.resume_parse_jobs SET status = 'READY_FOR_REVIEW', updated_at = clock_timestamp(),
                    lease_token = NULL, lease_expires_at = NULL, candidate_draft = CAST(? AS jsonb), profile_revision = ?
                """ + LIVE_LEASE, encodeDraft(draft), profileRevision, claim.jobId(), claim.leaseToken()) == 1;
    }

    public boolean confirm(UUID versionId, UUID id, long expectedRevision) {
        return jdbc.update("""
                UPDATE app.resume_parse_jobs SET status = 'CONFIRMED', updated_at = clock_timestamp(),
                    candidate_draft = NULL, profile_revision = NULL
                WHERE resume_version_id = ? AND id = ? AND status = 'READY_FOR_REVIEW'
                    AND expires_at > clock_timestamp() AND profile_revision = ?
                """, versionId, id, expectedRevision) == 1;
    }

    public boolean retry(Claim claim, Duration delay) {
        return jdbc.update("""
                UPDATE app.resume_parse_jobs SET status = 'QUEUED', updated_at = clock_timestamp(),
                    lease_token = NULL, lease_expires_at = NULL,
                    next_attempt_at = clock_timestamp() + (? * interval '1 millisecond')
                """ + LIVE_LEASE + """
                  AND expires_at > clock_timestamp() + (? * interval '1 millisecond')
                """, delay.toMillis(), claim.jobId(), claim.leaseToken(), delay.toMillis()) == 1;
    }

    public boolean fail(Claim claim, ResumeParseFailure failure) {
        return jdbc.update("""
                UPDATE app.resume_parse_jobs SET status = 'FAILED', updated_at = clock_timestamp(),
                    lease_token = NULL, lease_expires_at = NULL, failure_code = ?
                """ + LIVE_LEASE, failure.name(), claim.jobId(), claim.leaseToken()) == 1;
    }

    private ResumeParseJob mapJob(ResultSet row, int index) throws SQLException {
        String payload = row.getString("candidate_draft");
        String failure = row.getString("failure_code");
        return new ResumeParseJob(row.getObject("id", UUID.class), row.getObject("resume_version_id", UUID.class),
                ResumeParseStatus.valueOf(row.getString("status")), row.getInt("attempt_count"),
                instant(row, "created_at"), instant(row, "updated_at"), instant(row, "expires_at"),
                row.getInt("schema_version"), row.getObject("profile_revision", Long.class),
                payload == null ? null : decodeDraft(payload),
                failure == null ? null : ResumeParseFailure.valueOf(failure));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }

    private String encodeDraft(ResumeCandidateDraft draft) {
        try {
            return mapper.writeValueAsString(draft);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not encode a resume candidate");
        }
    }

    private ResumeCandidateDraft decodeDraft(String json) {
        try {
            return mapper.readValue(json, ResumeCandidateDraft.class);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not decode a resume candidate");
        }
    }
}
