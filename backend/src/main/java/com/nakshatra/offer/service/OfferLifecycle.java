package com.nakshatra.offer.service;

import com.nakshatra.application.service.SubmissionLifecycle.*;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Parent operations own the locks. Listeners only acquire child locks after the parent. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class OfferLifecycle {
    private final JdbcTemplate db;

    private final EntityManager entities;

    public OfferLifecycle(JdbcTemplate db, EntityManager entities) {
        this.db = db;
        this.entities = entities;
    }

    @EventListener
    public void terminated(Terminated event) {
        close(event.applicationId(),"APPLICATION_ENDED");
    }

    @EventListener
    public void listingClosed(ListingClosed event) {
        entities.flush(); // Publish the new listing state to the cutoff view in this transaction.
        var parents = db.queryForList("""
                SELECT a.id FROM app.job_applications a JOIN app.application_access v ON v.id=a.id
                JOIN app.offers o ON o.application_id=a.id
                WHERE a.job_id=? AND o.status='PENDING'
                    AND o.expires_at>least(v.cutoff,v.history_until)
                ORDER BY a.id FOR UPDATE OF a
                """, UUID.class,event.jobId());
        parents.forEach(id -> close(id,"LISTING_CLOSED"));
    }

    private void close(UUID application, String reason) {
        db.update("""
                WITH transition AS MATERIALIZED (SELECT clock_timestamp() AS at)
                UPDATE app.offers o SET revision=revision+1,resolved_at=t.at,
                  status=CASE WHEN o.expires_at<=t.at THEN 'EXPIRED' ELSE 'WITHDRAWN' END,
                  reason=CASE WHEN o.expires_at<=t.at THEN NULL ELSE ? END
                FROM transition t WHERE o.application_id=? AND o.status='PENDING'
                """,reason,application);
    }

    @EventListener
    public void purge(Purge event) {
        if (!event.applications().isEmpty()) {
            db.update("DELETE FROM app.offers WHERE application_id=ANY(?)",
                    (Object) event.applications().toArray(UUID[]::new));
        }
    }
}
