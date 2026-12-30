package com.nakshatra.application.retention;

import com.nakshatra.application.retention.ErasureRegister.Instruction;
import java.util.Objects;
import java.util.UUID;
import com.nakshatra.application.service.SubmissionLifecycle;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Internal account lifecycle hook. The trusted caller verifies identity, authority,
 * scope and independent approval before supplying opaque operator references.
 * No product role or HTTP controller grants access to this contract.
 */
@Service
public class ApplicationPrivacyService {
    private final ApplicationEventPublisher events;
    public enum Scope { PRIVACY_ERASURE, ACCOUNT_DELETION }

    public record Approval(UUID requestId, Scope scope, UUID approvedBy, UUID executedBy) {
        public Approval {
            Objects.requireNonNull(requestId);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(approvedBy);
            Objects.requireNonNull(executedBy);
            if (approvedBy.equals(executedBy)) throw new IllegalArgumentException("Separate approval required");
        }
    }

    private final JdbcTemplate db;
    private final ErasureRegister register;

    public ApplicationPrivacyService(JdbcTemplate db, ErasureRegister register,
            ApplicationEventPublisher events) {
        this.events = events;
        this.register = register;
        this.db = db;
    }

    @Transactional
    public void revoke(UUID account, Instruction instruction) {
        var approval = register.authenticate(account, instruction);
        int first = db.update("""
                INSERT INTO app.application_erasure_receipts(request_id,scope,approved_by,executed_by,approved_at)
                VALUES (?,?,?,?,statement_timestamp()) ON CONFLICT DO NOTHING
                """, approval.requestId(), approval.scope().name(), approval.approvedBy(), approval.executedBy());
        if (first == 0) {
            if (!db.queryForObject("""
                    SELECT EXISTS(SELECT FROM app.application_erasure_receipts
                        WHERE request_id=? AND scope=? AND approved_by=? AND executed_by=?)
                    """, Boolean.class, approval.requestId(), approval.scope().name(),
                    approval.approvedBy(), approval.executedBy())) throw new IllegalArgumentException("Request conflict");
            return;
        }
        // Erasure changes non-key columns. Stay exclusive with account/calendar writes without
        // blocking the actor foreign-key lock held by a reviewer waiting on an owned job.
        var group = db.queryForList("SELECT application_cleanup_group FROM app.users WHERE id=? FOR NO KEY UPDATE",
                UUID.class, account).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown subject"));
        // The session filter checks both values on every request, including a late concurrent session save.
        if (db.update("""
                UPDATE app.users SET status='SUSPENDED',application_cleanup_group=gen_random_uuid(),
                    session_version=session_version+1,
                    updated_at=clock_timestamp() WHERE id=?
                """, account) != 1) throw new IllegalArgumentException("Unknown subject");
        db.update("DELETE FROM app.spring_session WHERE principal_name=?", account.toString());
        // Drafts cannot be closed or have a null owner. They have never accepted submissions.
        db.update("DELETE FROM app.jobs WHERE recruiter_id=? AND status='DRAFT'", account);
        db.update("""
                UPDATE app.jobs SET status='CLOSED',closed_at=statement_timestamp(),updated_at=statement_timestamp(),
                    revision=revision+1 WHERE recruiter_id=? AND status='PUBLISHED'
                """, account);
        // Close and lock owned listings before locking submissions. Capture both directions before unlinking.
        var affected = db.queryForList("""
                SELECT a.id FROM app.job_applications a JOIN app.jobs j ON j.id=a.job_id
                WHERE a.applicant_id=? OR j.recruiter_id=? ORDER BY a.id FOR UPDATE OF a
                """, UUID.class, account, account);
        events.publishEvent(new SubmissionLifecycle.Purge(affected));
        db.update("UPDATE app.jobs SET recruiter_id=NULL WHERE recruiter_id=? AND status='CLOSED'", account);

        db.update("""
                UPDATE app.job_application_upload_staging SET erasure_id=?,owner_id=NULL,
                    expires_at=greatest(created_at+interval '1 microsecond',clock_timestamp())
                WHERE owner_id=?
                """, approval.requestId(), account);
        // A failed upload or retired attachment may already have left owner-scoped history.
        // Lock the uncertain queue first. A simultaneous acknowledgement either waits or is
        // visible in the next statement as an expired, cleanup-only staging row.
        db.update("""
                UPDATE app.job_application_unsettled_writes SET erasure_id=?,cleanup_group=NULL,
                    due_since=least(due_since,statement_timestamp()),retry_at=statement_timestamp(),claim_id=NULL
                WHERE cleanup_group=?
                """, approval.requestId(), group);
        db.update("""
                UPDATE app.job_application_upload_staging SET erasure_id=?,cleanup_group=NULL,
                    retry_at=statement_timestamp(),claim_id=NULL
                WHERE cleanup_group=?
                """, approval.requestId(), group);
        db.update("""
                UPDATE app.job_application_status_history h SET actor_user_id=NULL
                WHERE actor_user_id=? OR EXISTS (SELECT FROM app.job_applications a
                    WHERE a.id=h.application_id AND a.applicant_id=?)
                """, account, account);
        db.update("""
                UPDATE app.job_application_attachments f SET state='PURGE_PENDING',
                    purge_after=least(purge_after,statement_timestamp()),erasure_id=?,retry_at=statement_timestamp()
                FROM app.job_applications a WHERE f.application_id=a.id AND a.applicant_id=? AND f.state <> 'PURGED'
                """, approval.requestId(), account);
        db.update("""
                UPDATE app.job_applications SET applicant_id=NULL,applicant_snapshot=NULL,profile_revision=NULL
                WHERE applicant_id=?
                """, account);
        // Set the epoch once at the successful transaction's final write. Rollback leaves issuance pending.
        if (db.update("""
                WITH executed AS (
                    UPDATE app.application_erasure_receipts SET revoked_at=clock_timestamp()
                    WHERE request_id=? RETURNING request_id, revoked_at
                )
                UPDATE app.application_erasure_verification v SET expires_at=e.revoked_at + interval '720 hours'
                FROM executed e WHERE e.request_id=v.request_id AND v.expires_at IS NULL
                """, approval.requestId()) != 1) throw ErasureRegister.conflict();
    }

    // Cross-system completion and provider recovery remain independent operator checks.
    public record Completion(boolean accessRevoked, boolean linksSevered, boolean writersSettled,
                             boolean objectsDeleted) {
        public boolean moduleComplete() {
            return accessRevoked && linksSevered && writersSettled && objectsDeleted;
        }
    }

    @Transactional
    public Completion verifyCompletion(UUID account, Instruction instruction) {
        var approval = register.authenticate(account, instruction);
        UUID request = approval.requestId();
        // One snapshot covers both directions of the staging/attachment/history handoff.
        var result = db.query("""
                SELECT NOT EXISTS(SELECT FROM app.users WHERE id=? AND status<>'SUSPENDED'),
                       NOT EXISTS(SELECT FROM app.job_applications WHERE applicant_id=?
                           UNION ALL SELECT FROM app.jobs WHERE recruiter_id=?
                           UNION ALL SELECT FROM app.job_application_status_history WHERE actor_user_id=?
                           UNION ALL SELECT FROM app.job_application_upload_staging WHERE owner_id=?),
                       NOT EXISTS(SELECT FROM app.job_application_unsettled_writes
                                     WHERE erasure_id=? AND settled_at IS NULL
                           UNION ALL SELECT FROM app.job_application_upload_staging
                                     WHERE erasure_id=? AND write_state IN ('WRITING','UNKNOWN')),
                       NOT EXISTS(SELECT FROM app.job_application_attachments WHERE erasure_id=?
                           UNION ALL SELECT FROM app.job_application_upload_staging WHERE erasure_id=?
                           UNION ALL SELECT FROM app.job_application_unsettled_writes WHERE erasure_id=?)
                FROM app.application_erasure_receipts r
                JOIN app.application_erasure_verification v USING(request_id)
                WHERE r.request_id=? AND r.scope=? AND r.approved_by=? AND r.executed_by=?
                  AND v.expires_at > clock_timestamp()
                """, (rs, i) -> new Completion(rs.getBoolean(1),rs.getBoolean(2),rs.getBoolean(3),rs.getBoolean(4)),
                account,account,account,account,account,request,request,request,request,request,
                request,approval.scope().name(),approval.approvedBy(),approval.executedBy())
                .stream().findFirst().orElse(new Completion(false, false, false, false));
        if (result.moduleComplete() && db.update("""
                UPDATE app.application_erasure_receipts r SET verified_at=coalesce(verified_at,clock_timestamp())
                FROM app.application_erasure_verification v
                WHERE r.request_id=? AND v.request_id=r.request_id AND v.expires_at > clock_timestamp()
                """, request) != 1) throw ErasureRegister.conflict();
        return result;
    }
}
