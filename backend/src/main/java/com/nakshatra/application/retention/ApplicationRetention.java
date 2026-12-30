package com.nakshatra.application.retention;

import com.nakshatra.resume.storage.ResumeStorage;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import com.nakshatra.application.service.SubmissionLifecycle;
import org.springframework.context.ApplicationEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ResumeStorageEnabled
public class ApplicationRetention {
    private final ApplicationEventPublisher events;
    private static final Logger log = LoggerFactory.getLogger(ApplicationRetention.class);
    private static final int BATCH = 25;
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final ResumeStorage storage;
    private String cursor = "";

    public ApplicationRetention(JdbcTemplate db, PlatformTransactionManager manager, ResumeStorage storage,
            ApplicationEventPublisher events) {
        this.events = events;
        this.db = db;
        this.transactions = new TransactionTemplate(manager);
        this.storage = storage;
    }

    public void processBatch() {
        ErasureRegister.retireExpired(db);
        int revoked = transactions.execute(tx -> revokeExpired());
        purge(Queue.ATTACHMENTS);
        quarantine();
        purge(Queue.STAGING);
        purge(Queue.UNSETTLED);
        int removed = transactions.execute(tx -> deleteHistory());
        if (revoked + removed > 0) log.info("Application retention revoked={} removed={}", revoked, removed);
        if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT FROM app.job_application_attachments
                    WHERE state='PURGE_PENDING' AND least(purge_after, failed_since) <= statement_timestamp() - interval '24 hours'
                UNION ALL SELECT FROM app.job_application_upload_staging
                    WHERE expires_at <= statement_timestamp() - interval '24 hours'
                UNION ALL SELECT FROM app.job_application_unsettled_writes
                    WHERE due_since <= statement_timestamp() - interval '24 hours')
                """, Boolean.class))) {
            log.error("Application purge overdue. Escalate to operations and privacy owners");
        }
    }

    private int revokeExpired() {
        var revoked = db.queryForList("""
                WITH due AS MATERIALIZED (
                    SELECT a.id,v.cutoff FROM app.job_applications a JOIN app.application_access v ON v.id=a.id
                    WHERE v.state='AVAILABLE' AND (v.cutoff <= statement_timestamp() OR v.history_until <= statement_timestamp())
                    ORDER BY v.cutoff,a.id LIMIT ? FOR UPDATE OF a SKIP LOCKED
                ), revoked AS (
                    UPDATE app.job_applications SET applicant_snapshot=NULL,profile_revision=NULL
                    WHERE id IN (SELECT id FROM due)
                ), unlinked AS (
                    UPDATE app.job_application_status_history SET actor_user_id=NULL
                    WHERE application_id IN (SELECT id FROM due)
                )
                UPDATE app.job_application_attachments f SET state='PURGE_PENDING', purge_after=due.cutoff
                FROM due WHERE f.application_id=due.id
                RETURNING f.application_id
                """, UUID.class, BATCH);
        if (!revoked.isEmpty()) events.publishEvent(new SubmissionLifecycle.Purge(revoked));
        return revoked.size();
    }

    // Retire even if the provider is down. Transfer only the opaque cleanup key and retry data.
    private int deleteHistory() {
        var ids = db.queryForList("""
                SELECT id FROM app.job_applications WHERE history_until <= statement_timestamp()
                ORDER BY history_until,id LIMIT ? FOR UPDATE SKIP LOCKED
                """, UUID.class, BATCH);
        if (ids.isEmpty()) return 0;
        var batch = ids.toArray(UUID[]::new);
        db.update("""
                WITH removed AS (DELETE FROM app.job_application_attachments f USING app.job_applications a
                    WHERE f.application_id=a.id AND a.id=ANY(?) RETURNING f.*,a.applicant_id)
                INSERT INTO app.job_application_upload_staging
                    (object_key,created_at,expires_at,retry_at,failures,failed_since,erasure_id,write_state,cleanup_group)
                SELECT object_key,statement_timestamp()-interval '1 second',statement_timestamp(),
                       retry_at,failures,failed_since,erasure_id,'ACKNOWLEDGED',
                       (SELECT application_cleanup_group FROM app.users WHERE id=removed.applicant_id)
                FROM removed WHERE object_key IS NOT NULL
                """, (Object) batch);
        return db.update("DELETE FROM app.job_applications WHERE id=ANY(?)", (Object) batch);
    }

    // Expiry removes admission, never the reference to a possibly outstanding writer.
    // Atomic transfer covers a crash between the two operations and preserves erasure linkage.
    private void quarantine() {
        db.update("""
                WITH due AS (
                    SELECT s.object_key FROM app.job_application_upload_staging s
                    WHERE expires_at <= statement_timestamp() AND write_state IN ('WRITING','UNKNOWN')
                      AND NOT EXISTS (SELECT FROM app.job_application_attachments f WHERE f.object_key=s.object_key)
                    ORDER BY expires_at,object_key LIMIT ? FOR UPDATE SKIP LOCKED
                ), moved AS (
                    DELETE FROM app.job_application_upload_staging s USING due
                    WHERE s.object_key=due.object_key RETURNING s.*
                )
                INSERT INTO app.job_application_unsettled_writes
                    (object_key,erasure_id,due_since,retry_at,failures,failed_since,cleanup_group)
                SELECT object_key,erasure_id,expires_at,retry_at,failures,failed_since,
                       (SELECT application_cleanup_group FROM app.users WHERE id=moved.owner_id) FROM moved
                """, BATCH);
    }

    private enum Queue {
        UNSETTLED("app.job_application_unsettled_writes", """
                NOT EXISTS (SELECT FROM app.job_application_attachments f
                            WHERE f.object_key=job_application_unsettled_writes.object_key)
                AND NOT EXISTS (SELECT FROM app.job_application_upload_staging s
                            WHERE s.object_key=job_application_unsettled_writes.object_key)
                """),
        STAGING("app.job_application_upload_staging", """
                expires_at <= statement_timestamp() AND write_state IN ('RESERVED','ACKNOWLEDGED') AND NOT EXISTS (
                    SELECT FROM app.job_application_attachments f
                    WHERE f.object_key=job_application_upload_staging.object_key)
                """),
        ATTACHMENTS("app.job_application_attachments", "state='PURGE_PENDING'");

        final String table;
        final String due;

        Queue(String table, String due) {
            this.table = table;
            this.due = due;
        }
    }

    // One atomic, expiring claim per key. Never wait for object storage in a database transaction.
    private record Claim(UUID key, boolean settled) {}

    private void purge(Queue queue) {
        UUID token = UUID.randomUUID();
        var keys = db.query("""
                WITH batch AS (
                    SELECT object_key FROM %1$s WHERE %2$s AND retry_at <= statement_timestamp()
                    ORDER BY retry_at,object_key LIMIT ? FOR UPDATE SKIP LOCKED
                )
                UPDATE %1$s q SET retry_at=statement_timestamp()+interval '12 minutes',claim_id=?
                FROM batch WHERE q.object_key=batch.object_key RETURNING q.object_key,
                    %3$s AS settled
                """.formatted(queue.table, queue.due, queue == Queue.UNSETTLED ? "q.settled_at IS NOT NULL" : "true"),
                (rs, i) -> new Claim(rs.getObject(1, UUID.class),rs.getBoolean(2)), BATCH, token);
        if (!keys.isEmpty()) log.info("Application cleanup queue={} claimed={}", queue, keys.size());
        for (var claim : keys) {
            var key = claim.key();
            try {
                String path = ResumeStorage.applicationKey(key);
                storage.delete(path);
                if (storage.exists(path)) throw new IOException("Deletion unconfirmed");
                if (!claim.settled()) {
                    // Best-effort removal. Even repeated successful absence is not writer settlement.
                    db.update("""
                            UPDATE app.job_application_unsettled_writes SET last_absent_at=clock_timestamp(),
                                retry_at=clock_timestamp()+interval '1 hour', claim_id=NULL
                            WHERE object_key=? AND claim_id=? AND settled_at IS NULL
                            """, key, token);
                } else if (queue == Queue.STAGING) {
                    db.update("DELETE FROM app.job_application_upload_staging WHERE object_key=? AND claim_id=?", key, token);
                } else if (queue == Queue.UNSETTLED) {
                    db.update("""
                            DELETE FROM app.job_application_unsettled_writes
                            WHERE object_key=? AND claim_id=? AND settled_at IS NOT NULL
                            """, key, token);
                } else {
                    db.update("""
                            UPDATE app.job_application_attachments SET state='PURGED',claim_id=NULL,purged_at=clock_timestamp(),
                                object_key=NULL,source_version_id=NULL,version_number=NULL,original_filename=NULL,
                                content_type=NULL,size_bytes=NULL,sha256=NULL,failed_since=NULL,failures=0,erasure_id=NULL
                            WHERE object_key=? AND state='PURGE_PENDING' AND claim_id=?
                            """, key, token);
                }
            } catch (IOException | RuntimeException failure) {
                db.update("""
                        UPDATE %s SET claim_id=NULL,failures=least(30, failures+1),
                            failed_since=coalesce(failed_since,clock_timestamp()),
                            retry_at=clock_timestamp()+least(3600,30*(1 << least(failures,7))) * interval '1 second'
                        WHERE object_key=? AND claim_id=?
                        """.formatted(queue.table), key, token);
                log.warn("Application object cleanup deferred. Queue={}", queue);
            }
        }
    }

    // Also covers an orphan left by a delayed provider write after a process crash.
    public synchronized void reconcile() throws IOException {
        var keys = storage.applicationKeys(cursor, BATCH);
        int orphans = 0;
        for (var key : keys) {
            // Read both owners in one snapshot. A unique conflict alone can wait for an
            // in-flight DELETE, then insert from an obsolete view of the attachment.
            orphans += db.update("""
                    INSERT INTO app.job_application_upload_staging(object_key,write_state)
                    SELECT ?, 'UNKNOWN' WHERE NOT EXISTS (SELECT FROM app.job_application_attachments WHERE object_key=?)
                               AND NOT EXISTS (SELECT FROM app.job_application_upload_staging WHERE object_key=?)
                               AND NOT EXISTS (SELECT FROM app.job_application_unsettled_writes WHERE object_key=?)
                    ON CONFLICT DO NOTHING
                    """, key, key, key, key);
        }
        if (orphans > 0) log.warn("Unclaimed application objects reserved for cleanup. Count={}", orphans);
        cursor = keys.size() < BATCH ? "" : keys.getLast().toString();
    }
}
