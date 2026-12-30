package com.nakshatra.offer.service;

import com.nakshatra.application.service.InterviewAccess.Parent;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class OfferAvailability {
    private final JdbcTemplate db;

    public OfferAvailability(JdbcTemplate db) { this.db = db; }

    public boolean unresolvedInterview(UUID application, Instant now) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT FROM app.interviews WHERE application_id=?
                    AND (status='ACCEPTED' OR (status='SCHEDULED' AND starts_at>?)))
                """, Boolean.class, application, Timestamp.from(now)));
    }

    public boolean pendingOffer(UUID application, Instant now) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT FROM app.offers WHERE application_id=? AND status='PENDING' AND expires_at>?)
                """, Boolean.class, application, Timestamp.from(now)));
    }

    public static Instant latestDeadline(Parent parent, Instant now) {
        Instant limit = now.plus(30, ChronoUnit.DAYS);
        return parent.cutoff().isBefore(limit) ? parent.cutoff() : limit;
    }

    public static Instant defaultDeadline(Parent parent, Instant now) {
        Instant normal = now.plus(7, ChronoUnit.DAYS);
        return parent.cutoff().isBefore(normal) ? parent.cutoff() : normal;
    }
}
