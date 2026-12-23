ALTER TABLE app.applicant_profiles
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0);

ALTER TABLE app.resume_parse_jobs ADD COLUMN profile_revision BIGINT CHECK (profile_revision >= 0);

-- Existing drafts have no trusted snapshot revision. Drop the candidate and require a fresh parse.
UPDATE app.resume_parse_jobs SET status = 'EXPIRED', candidate_draft = NULL, updated_at = clock_timestamp()
WHERE status = 'READY_FOR_REVIEW';

ALTER TABLE app.resume_parse_jobs ADD CONSTRAINT resume_parse_jobs_review_revision
    CHECK ((status = 'READY_FOR_REVIEW') = (profile_revision IS NOT NULL));
