CREATE TABLE app.job_applications (
    id uuid PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES app.jobs(id) ON DELETE RESTRICT,
    applicant_id uuid REFERENCES app.users(id) ON DELETE SET NULL,
    status varchar(16) NOT NULL CHECK (status IN ('SUBMITTED','UNDER_REVIEW','SHORTLISTED','REJECTED','WITHDRAWN')),
    revision bigint NOT NULL CHECK (revision >= 0),
    submitted_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL CHECK (updated_at >= submitted_at),
    terminal_at timestamptz,
    snapshot_schema_version smallint NOT NULL CHECK (snapshot_schema_version > 0),
    job_revision bigint NOT NULL CHECK (job_revision >= 0),
    profile_revision bigint CHECK (profile_revision >= 0),
    job_snapshot jsonb NOT NULL CHECK (jsonb_typeof(job_snapshot) = 'object'),
    applicant_snapshot jsonb CHECK (jsonb_typeof(applicant_snapshot) = 'object'),
    event_days integer NOT NULL,
    max_days integer NOT NULL,
    history_until timestamptz NOT NULL CHECK (history_until > submitted_at AND history_until <= ((submitted_at AT TIME ZONE 'UTC') + interval '2 years') AT TIME ZONE 'UTC'),
    UNIQUE (job_id, applicant_id),
    CHECK (event_days BETWEEN 1 AND max_days AND max_days <= 365),
    CHECK ((status IN ('REJECTED','WITHDRAWN')) = (terminal_at IS NOT NULL)),
    CHECK (terminal_at IS NULL OR terminal_at = updated_at),
    CHECK ((revision = 0) = (status = 'SUBMITTED')),
    CHECK ((applicant_snapshot IS NULL) = (profile_revision IS NULL)),
    CHECK (applicant_id IS NOT NULL OR applicant_snapshot IS NULL)
);

CREATE FUNCTION app.check_submission_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.applicant_snapshot IS NULL OR NEW.status <> 'SUBMITTED' THEN
            RAISE EXCEPTION 'Incomplete submission' USING ERRCODE = '23514';
        END IF;
    ELSIF (NEW.job_snapshot, NEW.job_revision, NEW.job_id, NEW.snapshot_schema_version,
           NEW.event_days, NEW.max_days) IS DISTINCT FROM
          (OLD.job_snapshot, OLD.job_revision, OLD.job_id, OLD.snapshot_schema_version,
           OLD.event_days, OLD.max_days)
       OR (NEW.applicant_snapshot IS NOT NULL AND (NEW.applicant_snapshot, NEW.profile_revision)
           IS DISTINCT FROM (OLD.applicant_snapshot, OLD.profile_revision))
       OR (NEW.applicant_id IS NOT NULL AND NEW.applicant_id IS DISTINCT FROM OLD.applicant_id)
       OR NEW.history_until > OLD.history_until THEN
        RAISE EXCEPTION 'Immutable submission' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER immutable_submission BEFORE INSERT OR UPDATE ON app.job_applications
    FOR EACH ROW EXECUTE FUNCTION app.check_submission_snapshot();

CREATE INDEX application_owner_page ON app.job_applications(applicant_id, submitted_at DESC, id DESC);
CREATE INDEX application_job_page ON app.job_applications(job_id, submitted_at DESC, id DESC);
CREATE INDEX application_job_status_page ON app.job_applications(job_id, status, submitted_at DESC, id DESC);
CREATE INDEX application_history_expiry ON app.job_applications(history_until, id);

CREATE TABLE app.job_application_status_history (
    application_id uuid NOT NULL REFERENCES app.job_applications(id) ON DELETE CASCADE,
    sequence bigint NOT NULL CHECK (sequence >= 0),
    actor_user_id uuid REFERENCES app.users(id) ON DELETE SET NULL,
    actor_role varchar(16) NOT NULL CHECK (actor_role IN ('APPLICANT','RECRUITER')),
    from_status varchar(16),
    to_status varchar(16) NOT NULL,
    occurred_at timestamptz NOT NULL,
    PRIMARY KEY (application_id, sequence),
    CHECK (CASE WHEN sequence = 0 THEN
        from_status IS NULL AND to_status = 'SUBMITTED' AND actor_role = 'APPLICANT'
    ELSE from_status IS NOT NULL AND (
        (from_status IN ('SUBMITTED','UNDER_REVIEW','SHORTLISTED') AND
          ((actor_role = 'APPLICANT' AND to_status = 'WITHDRAWN') OR
           (actor_role = 'RECRUITER' AND to_status = 'REJECTED')))
        OR (actor_role = 'RECRUITER' AND (from_status, to_status) IN
            (('SUBMITTED','UNDER_REVIEW'),('UNDER_REVIEW','SHORTLISTED')))
    ) END)
);
CREATE INDEX application_event_actor ON app.job_application_status_history(actor_user_id)
    WHERE actor_user_id IS NOT NULL;

CREATE TABLE app.job_application_upload_staging (
    object_key uuid PRIMARY KEY,
    owner_id uuid REFERENCES app.users(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    expires_at timestamptz NOT NULL DEFAULT statement_timestamp() + interval '15 minutes',
    failures integer NOT NULL DEFAULT 0 CHECK (failures >= 0),
    retry_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    failed_since timestamptz,
    CHECK (expires_at > created_at)
);
CREATE INDEX application_stage_expiry ON app.job_application_upload_staging (greatest(expires_at, retry_at), object_key);

CREATE TABLE app.job_application_attachments (
    application_id uuid PRIMARY KEY REFERENCES app.job_applications(id) ON DELETE RESTRICT,
    object_key uuid UNIQUE,
    source_version_id uuid, -- provenance only, independent of library deletion
    version_number integer CHECK (version_number > 0),
    original_filename varchar(200),
    content_type varchar(100) CHECK (content_type IN (
        'application/pdf','application/vnd.openxmlformats-officedocument.wordprocessingml.document')),
    size_bytes bigint CHECK (size_bytes > 0),
    sha256 char(64) CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    state varchar(16) NOT NULL CHECK (state IN ('AVAILABLE','PURGE_PENDING','PURGED')),
    purge_after timestamptz NOT NULL,
    purged_at timestamptz,
    retry_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    failures integer NOT NULL DEFAULT 0 CHECK (failures >= 0),
    failed_since timestamptz,
    CHECK (CASE WHEN state = 'PURGED' THEN purged_at IS NOT NULL AND
        num_nonnulls(object_key,source_version_id,version_number,original_filename,content_type,size_bytes,sha256) = 0
        ELSE purged_at IS NULL AND
        num_nulls(object_key,source_version_id,version_number,original_filename,content_type,size_bytes,sha256) = 0 END)
);
CREATE INDEX application_attachment_due ON app.job_application_attachments(state, purge_after, application_id);
CREATE INDEX application_attachment_retry ON app.job_application_attachments(retry_at, application_id)
    WHERE state = 'PURGE_PENDING';

-- Keep the closure cutoff effective even before the bounded sweeper has visited a row.
CREATE VIEW app.application_access AS
SELECT a.*, j.recruiter_id, f.state, f.object_key, f.original_filename, f.content_type,
       f.version_number, f.size_bytes, f.sha256,
       least(f.purge_after, a.submitted_at + a.max_days * interval '24 hours',
             least(a.terminal_at,j.closed_at) + a.event_days * interval '24 hours') AS cutoff
FROM app.job_applications a JOIN app.jobs j ON j.id = a.job_id
JOIN app.job_application_attachments f ON f.application_id = a.id;

-- Restricted internal receipts only. No subject identifier or document data.
CREATE TABLE app.application_erasure_receipts (
    request_id uuid PRIMARY KEY,
    scope varchar(24) NOT NULL CHECK (scope IN ('ACCOUNT_DELETION','PRIVACY_ERASURE')),
    approved_by uuid NOT NULL,
    executed_by uuid NOT NULL CHECK (executed_by <> approved_by),
    approved_at timestamptz NOT NULL,
    revoked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    verified_at timestamptz,
    CHECK (approved_at <= revoked_at),
    CHECK (verified_at IS NULL OR verified_at >= revoked_at)
);
ALTER TABLE app.job_application_attachments ADD COLUMN erasure_id uuid
    REFERENCES app.application_erasure_receipts(request_id);
ALTER TABLE app.job_application_upload_staging ADD COLUMN erasure_id uuid
    REFERENCES app.application_erasure_receipts(request_id);
CREATE INDEX application_erasure_files ON app.job_application_attachments(erasure_id) WHERE erasure_id IS NOT NULL;
CREATE INDEX application_erasure_stages ON app.job_application_upload_staging(erasure_id) WHERE erasure_id IS NOT NULL;
CREATE INDEX jobs_closed_retention ON app.jobs(closed_at, id) WHERE closed_at IS NOT NULL;
