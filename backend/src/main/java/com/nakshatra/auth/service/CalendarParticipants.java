package com.nakshatra.auth.service;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CalendarParticipants {
    private final JdbcTemplate db;

    public CalendarParticipants(JdbcTemplate db) {
        this.db = db;
    }

    /** A single PostgreSQL ordering even when one account participates in both roles. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lock(UUID applicant, UUID recruiter) {
        return db.queryForList("""
                SELECT id FROM app.users WHERE id IN (?,?) ORDER BY id FOR NO KEY UPDATE
                """, UUID.class, applicant, recruiter).size() == 2;
    }

    /** The V12 actor foreign key takes this lock on history insert. Take it before the parent,
     * so a withdrawal cannot hold the application while waiting for an erasure's account lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockActorKey(UUID actor) {
        db.queryForList("SELECT id FROM app.users WHERE id=? FOR KEY SHARE", UUID.class, actor);
    }
}
