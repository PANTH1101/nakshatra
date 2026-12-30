package com.nakshatra.application.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nakshatra.application.dto.ApplicationRequest.Query;
import com.nakshatra.application.dto.ApplicationResponse.*;
import com.nakshatra.application.dto.SubmissionSnapshot;
import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.service.ApplicationPolicy;
import com.nakshatra.applicant.entity.ApplicantProfile;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.job.dto.JobResponse;
import com.nakshatra.job.entity.Job;
import com.nakshatra.resume.dto.ResumeMetadata.Version;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ApplicationRepository {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    public ApplicationRepository(JdbcTemplate db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    // Never load a protected snapshot into a response after revocation, even during purge retries.
    private static final String VISIBLE = "state='AVAILABLE' AND cutoff > statement_timestamp()";
    private static final String OWN = " applicant_id = ? ";
    private static final String PIPELINE = " recruiter_id = ? AND job_id = ? ";
    private static final String LIVE = " FROM app.application_access WHERE history_until > statement_timestamp() AND ";

    public record Scope(UUID actor, UUID jobId) {
        public boolean recruiter() { return jobId != null; }
        private String predicate() { return recruiter() ? PIPELINE : OWN; }
        private Object[] args(UUID id) {
            return recruiter() ? new Object[]{actor, jobId, id} : new Object[]{actor, id};
        }
    }

    public boolean submitted(UUID actor, UUID job) {
        return db.queryForObject("SELECT EXISTS(SELECT FROM app.job_applications WHERE applicant_id=? AND job_id=?)",
                Boolean.class, actor, job);
    }

    public UUID existingApplication(UUID actor, UUID job) {
        return db.query("""
                SELECT id FROM app.job_applications
                WHERE applicant_id=? AND job_id=? AND history_until > statement_timestamp()
                """, (row, index) -> row.getObject("id", UUID.class), actor, job).stream().findFirst().orElse(null);
    }

    private String encode(Object data) {
        try {
            return mapper.writeValueAsString(data);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Unable to encode submission snapshot");
        }
    }

    private JsonNode decode(String json) {
        if (json == null) return null;
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Unable to read submission snapshot");
        }
    }

    public UUID insert(UUID actor, Job job, ApplicantProfile profile, UUID key, Version file,
                       OffsetDateTime now, ApplicationPolicy policy) {
        UUID id = UUID.randomUUID();
        int inserted = db.update("""
                INSERT INTO app.job_applications(id, job_id, applicant_id, status, revision, submitted_at, updated_at,
                    snapshot_schema_version, job_revision, profile_revision, job_snapshot, applicant_snapshot,
                    event_days, max_days, history_until)
                VALUES (?,?,?,'SUBMITTED',0,?,?,1,?,?,?::jsonb,?::jsonb,?,?,?)
                ON CONFLICT (job_id, applicant_id) DO NOTHING
                """, id, job.id(), actor, now, now, job.revision(), profile.revision(),
                encode(SubmissionSnapshot.Listing.capture(job)), encode(SubmissionSnapshot.Applicant.capture(profile.data())),
                policy.eventDays(), policy.maxDays(), now.plusYears(2));
        if (inserted == 0) throw duplicate();
        db.update("""
                INSERT INTO app.job_application_attachments(application_id,object_key,source_version_id,version_number,
                    original_filename,content_type,size_bytes,sha256,state,purge_after)
                VALUES (?,?,?,?,?,?,?,?,'AVAILABLE',?)
                """, id, key, file.id(), file.versionNumber(), file.originalFilename(), file.contentType(),
                file.sizeBytes(), file.sha256(), now.plusDays(policy.maxDays()));
        event(new Scope(actor, null), id, 0, null, ApplicationStatus.SUBMITTED, now);
        return id;
    }

    public static ConflictException duplicate() {
        return new ConflictException("Already applied to this job");
    }

    public JobResponse.Page<Summary> list(Scope scope, Query query) {
        var args = new java.util.ArrayList<Object>();
        args.add(scope.actor());
        if (scope.recruiter()) args.add(scope.jobId());
        String source = LIVE + scope.predicate();
        if (query.status() != null) {
            source += " AND status = ?";
            args.add(query.status().name());
        }
        long total = db.queryForObject("SELECT count(*)" + source, Long.class, args.toArray());
        var page = query.pagination();
        args.add(page.size());
        args.add(page.offset());
        var items = db.query("""
                SELECT id,job_id,status,revision,submitted_at,job_snapshot->>'title' AS title,
                       job_snapshot->>'companyDisplayName' AS company,
                       CASE WHEN %s THEN applicant_snapshot->>'fullName' END AS full_name
                """.formatted(VISIBLE) + source + " ORDER BY submitted_at DESC,id DESC LIMIT ? OFFSET ?",
                (rs, index) -> new Summary(rs.getObject("id", UUID.class), rs.getObject("job_id", UUID.class),
                        ApplicationStatus.valueOf(rs.getString("status")), rs.getLong("revision"),
                        rs.getTimestamp("submitted_at").toInstant(), rs.getString("title"),
                        rs.getString("company"), rs.getString("full_name")), args.toArray());
        return JobResponse.Page.of(items, page.page(), page.size(), total);
    }

    private static ApplicationStatus status(String name) {
        return name == null ? null : ApplicationStatus.valueOf(name);
    }

    private List<Event> history(UUID id) {
        return db.query("""
                SELECT sequence, actor_role, from_status, to_status, occurred_at
                FROM app.job_application_status_history WHERE application_id=? ORDER BY sequence
                """, (r, i) -> new Event(r.getLong(1), r.getString(2), status(r.getString(3)),
                status(r.getString(4)), r.getTimestamp(5).toInstant()), id);
    }

    public Detail detail(Scope scope, UUID id) {
        var row = db.query("""
                SELECT id,job_id,status,revision,submitted_at,updated_at,snapshot_schema_version,job_snapshot,state,
                       CASE WHEN %1$s THEN applicant_snapshot END AS candidate,
                       CASE WHEN %1$s THEN original_filename END AS filename,
                       CASE WHEN %1$s THEN version_number END AS version,
                       CASE WHEN %1$s THEN content_type END AS mime,
                       CASE WHEN %1$s THEN size_bytes END AS bytes
                """.formatted(VISIBLE) + LIVE + scope.predicate() + " AND id=?",
                (rs, index) -> detailRow(rs, history(id)), scope.args(id));
        return row.stream().findFirst().orElseThrow(ApplicationRepository::missing);
    }

    private Detail detailRow(ResultSet row, List<Event> history) throws SQLException {
        String name = row.getString("filename");
        String state = name == null && !"PURGED".equals(row.getString("state")) ? "PURGE_PENDING" : row.getString("state");
        var file = new Attachment(state, name, row.getObject("version", Integer.class),
                row.getString("mime"), row.getObject("bytes", Long.class));
        return new Detail(row.getObject("id", UUID.class), row.getObject("job_id", UUID.class),
                status(row.getString("status")), row.getLong("revision"), row.getTimestamp("submitted_at").toInstant(),
                row.getTimestamp("updated_at").toInstant(), row.getInt("snapshot_schema_version"),
                decode(row.getString("job_snapshot")), decode(row.getString("candidate")), history, file);
    }

    public record PrivateFile(UUID key, int versionNumber, String filename, String type, long size, String hash) {}

    public PrivateFile accessibleFile(Scope scope, UUID id) {
        return db.query("SELECT object_key,original_filename,content_type,size_bytes,sha256,version_number" + LIVE
                        + scope.predicate() + " AND id=? AND " + VISIBLE + " AND applicant_snapshot IS NOT NULL",
                (r, i) -> new PrivateFile(r.getObject(1, UUID.class), r.getInt("version_number"), r.getString(2), r.getString(3),
                        r.getLong(4), r.getString(5)), scope.args(id)).stream().findFirst()
                .orElseThrow(ApplicationRepository::missing);
    }

    public record Current(ApplicationStatus status, long revision) {}

    public Current lock(Scope scope, UUID id) {
        // Lock base row first. Always re-read after waiting, including ownership changes.
        db.query("SELECT a.id FROM app.job_applications a JOIN app.jobs j ON j.id=a.job_id WHERE a.id=? AND "
                        + (scope.recruiter() ? "j.recruiter_id=? AND a.job_id=?" : "a.applicant_id=?") + " FOR UPDATE OF a",
                (r, i) -> r.getObject(1), scope.recruiter() ? new Object[]{id, scope.actor(), scope.jobId()}
                        : new Object[]{id, scope.actor()}).stream().findFirst().orElseThrow(ApplicationRepository::missing);
        return db.query("SELECT status,revision" + LIVE + scope.predicate() + " AND id=?",
                (r, i) -> new Current(status(r.getString(1)), r.getLong(2)), scope.args(id))
                .stream().findFirst().orElseThrow(ApplicationRepository::missing);
    }

    public void advance(Scope scope, UUID id, Current previous, ApplicationStatus next, OffsetDateTime now) {
        int changed = db.update("""
                UPDATE app.job_applications SET status=?, revision=revision+1, updated_at=?, terminal_at=?
                WHERE id=? AND revision=?
                """, next.name(), now, next.terminal() ? now : null, id, previous.revision());
        if (changed != 1) throw new ConflictException("Application revision changed");
        event(scope, id, previous.revision() + 1, previous.status(), next, now);
        if (next.terminal()) {
            db.update("""
                    UPDATE app.job_application_attachments f SET purge_after=least(f.purge_after,v.cutoff)
                    FROM app.application_access v WHERE f.application_id=v.id AND v.id=?
                    """, id);
        }
    }

    /** Called with the participant, listing and application locks held by offer acceptance. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hireFromOffer(UUID applicant, UUID application, UUID offer, long previousRevision, OffsetDateTime now) {
        int changed = db.update("""
                UPDATE app.job_applications a SET status='HIRED', revision=revision+1, updated_at=?, terminal_at=?
                WHERE a.id=? AND a.applicant_id=? AND a.status='SHORTLISTED' AND a.revision=?
                  AND EXISTS (SELECT FROM app.offers o WHERE o.id=? AND o.application_id=a.id AND o.status='ACCEPTED')
                """, now, now, application, applicant, previousRevision, offer);
        if (changed != 1) throw new ConflictException("Application revision changed");
        event(new Scope(applicant,null), application, previousRevision+1, ApplicationStatus.SHORTLISTED,
                ApplicationStatus.HIRED, now);
    }

    private void event(Scope scope, UUID id, long sequence, ApplicationStatus from, ApplicationStatus to,
                       OffsetDateTime now) {
        db.update("""
                INSERT INTO app.job_application_status_history(application_id,sequence,actor_user_id,actor_role,
                    from_status,to_status,occurred_at) VALUES (?,?,CASE WHEN EXISTS(
                        SELECT FROM app.application_access WHERE id=? AND applicant_snapshot IS NOT NULL
                        AND cutoff > statement_timestamp())
                        THEN ?::uuid END,?,?,?,?)
                """, id, sequence, id, scope.actor(), scope.recruiter() ? "RECRUITER" : "APPLICANT",
                from == null ? null : from.name(), to.name(), now);
    }

    public static ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Application not found");
    }
}
