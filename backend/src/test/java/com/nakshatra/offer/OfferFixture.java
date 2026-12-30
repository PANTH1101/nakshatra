package com.nakshatra.offer;

import com.nakshatra.application.service.InterviewAccess.Owner;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class OfferFixture {
    record Parent(UUID recruiter, UUID applicant, UUID job, UUID application) {
        Owner manager() { return new Owner(recruiter, true); }
        Owner candidate() { return new Owner(applicant, false); }
    }

    static UUID user(JdbcTemplate db, String role) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO app.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",
                id, id + "@example.invalid");
        db.update("INSERT INTO app.user_roles(user_id,role) VALUES (?,?)", id, role);
        return id;
    }

    static Parent parent(JdbcTemplate db) {
        return parent(db,90);
    }

    static Parent parent(JdbcTemplate db, int eventDays) {
        UUID recruiter = user(db, "RECRUITER");
        UUID applicant = user(db, "APPLICANT");
        UUID job = db.queryForObject("""
                INSERT INTO app.jobs(recruiter_id,title,company_display_name,description,employment_type,workplace_type,
                    status,created_at,published_at,updated_at)
                VALUES (?,'Engineer','Example','Synthetic role','FULL_TIME','REMOTE','PUBLISHED',now(),now(),now())
                RETURNING id
                """, UUID.class, recruiter);
        UUID application = UUID.randomUUID();
        db.update("""
                INSERT INTO app.job_applications(id,job_id,applicant_id,status,revision,submitted_at,updated_at,
                    snapshot_schema_version,job_revision,profile_revision,job_snapshot,applicant_snapshot,
                    event_days,max_days,history_until)
                VALUES (?,?,?,'SUBMITTED',0,now(),now(),1,0,0,'{"title":"Engineer"}','{"fullName":"Candidate"}',
                    ?,365,now()+interval '2 years')
                """, application, job, applicant,eventDays);
        db.update("""
                INSERT INTO app.job_application_attachments(application_id,object_key,source_version_id,version_number,
                    original_filename,content_type,size_bytes,sha256,state,purge_after)
                VALUES (?,gen_random_uuid(),gen_random_uuid(),1,'fixture.pdf','application/pdf',10,repeat('a',64),
                    'AVAILABLE',now()+interval '365 days')
                """, application);
        db.update("UPDATE app.job_applications SET status='SHORTLISTED',revision=2 WHERE id=?", application);
        return new Parent(recruiter, applicant, job, application);
    }
}
