package com.nakshatra.interview.service;

import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.application.service.SubmissionLifecycle.*;
import com.nakshatra.interview.entity.InterviewEvent.ActorRole;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import com.nakshatra.interview.entity.InterviewStatus;
import com.nakshatra.interview.repository.InterviewRepository;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Parent operations already hold their locks. Never take calendar locks from these callbacks. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class InterviewLifecycleListener {
    private final JdbcTemplate db;
    private final InterviewAccess access;
    private final InterviewRepository rounds;
    private final InterviewService service;

    public InterviewLifecycleListener(JdbcTemplate db, InterviewAccess access, InterviewRepository rounds,
                                      InterviewService service) {
        this.db = db;
        this.access = access;
        this.rounds = rounds;
        this.service = service;
    }

    @EventListener
    public void terminated(Terminated event) {
        close(event.applicationId());
    }

    @EventListener
    public void listingClosed(ListingClosed event) {
        rounds.flush(); // Publish the JPA closure to the application_access view in this transaction.
        var ids = db.queryForList("""
                SELECT a.id FROM app.job_applications a JOIN app.application_access v ON v.id=a.id
                JOIN app.interviews i ON i.application_id=a.id
                WHERE a.job_id=? AND i.status IN ('SCHEDULED','ACCEPTED')
                    AND (i.ends_at > least(v.cutoff,v.history_until) OR v.cutoff <= statement_timestamp())
                ORDER BY a.id FOR UPDATE OF a
                """, UUID.class, event.jobId());
        ids.forEach(this::close);
    }

    private void close(UUID application) {
        rounds.lockOpen(application).ifPresent(i -> {
            var now = access.now();
            var kind = i.effectiveStatus(now) == InterviewStatus.EXPIRED ? Kind.EXPIRED : Kind.CANCELLED;
            service.record(i, kind, ActorRole.SYSTEM, now, null, null);
        });
    }

    @EventListener
    public void purge(Purge event) {
        if (event.applications().isEmpty()) return;
        UUID[] parents = event.applications().toArray(UUID[]::new);
        db.update("DELETE FROM app.interviews WHERE application_id=ANY(?)", (Object) parents);
        if (Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT FROM app.interviews WHERE application_id=ANY(?))", Boolean.class, (Object) parents))) {
            throw new IllegalStateException("Interview cleanup incomplete");
        }
    }
}
