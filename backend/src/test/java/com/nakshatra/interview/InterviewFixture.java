package com.nakshatra.interview;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Synthetic V12 parent, usable before the interview migration exists. */
final class InterviewFixture {
    private InterviewFixture() {}

    static UUID submission(JdbcTemplate db) {
        var id = UUID.randomUUID();
        db.update("""
                WITH owner AS (
                    INSERT INTO app.users(email) VALUES ('owner-' || gen_random_uuid() || '@example.invalid') RETURNING id
                ), candidate AS (
                    INSERT INTO app.users(email) VALUES ('candidate-' || gen_random_uuid() || '@example.invalid') RETURNING id
                ), listing AS (
                    INSERT INTO app.jobs(recruiter_id,title) SELECT id,'Fixture engineer' FROM owner RETURNING id
                )
                INSERT INTO app.job_applications(id,job_id,applicant_id,status,revision,submitted_at,updated_at,
                    snapshot_schema_version,job_revision,profile_revision,job_snapshot,applicant_snapshot,
                    event_days,max_days,history_until)
                SELECT ?,listing.id,candidate.id,'SUBMITTED',0,now(),now(),1,0,0,'{}','{}',90,365,
                    now()+interval '1 year' FROM listing CROSS JOIN candidate
                """, id);
        return id;
    }
}
