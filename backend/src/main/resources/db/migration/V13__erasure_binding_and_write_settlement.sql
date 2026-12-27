-- Private register, separate from the permanent receipt. No subject column in either table.
-- The service role needs the private register. Ordinary audit readers must not inherit this grant.
CREATE TABLE app.application_erasure_verification (
    request_id uuid PRIMARY KEY,
    format_version smallint NOT NULL CHECK (format_version = 1),
    operation_key bytea NOT NULL CHECK (octet_length(operation_key) = 32),
    proof bytea NOT NULL CHECK (octet_length(proof) = 32),
    registered_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz
);
REVOKE ALL ON app.application_erasure_verification FROM PUBLIC;
CREATE INDEX erasure_verification_due ON app.application_erasure_verification(expires_at,request_id)
    WHERE expires_at IS NOT NULL;

-- Old staging rows have no write-outcome evidence. Only new reservations start as unadmitted.
ALTER TABLE app.job_application_upload_staging
    ADD COLUMN write_state varchar(12) NOT NULL DEFAULT 'UNKNOWN'
        CHECK (write_state IN ('RESERVED','WRITING','ACKNOWLEDGED','UNKNOWN')),
    ADD COLUMN claim_id uuid;
ALTER TABLE app.job_application_upload_staging ALTER COLUMN write_state SET DEFAULT 'RESERVED';
ALTER TABLE app.job_application_attachments ADD COLUMN claim_id uuid;

-- A cleanup ticket outlives admission, the receipt verification key and timeline retirement.
-- The private key is a fresh application object UUID, never a resume library key.
CREATE TABLE app.job_application_unsettled_writes (
    object_key uuid PRIMARY KEY,
    erasure_id uuid REFERENCES app.application_erasure_receipts(request_id),
    due_since timestamptz NOT NULL,
    settled_at timestamptz,
    last_absent_at timestamptz,
    retry_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    claim_id uuid,
    failures int NOT NULL DEFAULT 0 CHECK (failures >= 0),
    failed_since timestamptz
);
CREATE INDEX application_unsettled_retry ON app.job_application_unsettled_writes(retry_at,object_key);
CREATE INDEX application_unsettled_due ON app.job_application_unsettled_writes(due_since);
CREATE INDEX application_unsettled_request ON app.job_application_unsettled_writes(erasure_id)
    WHERE erasure_id IS NOT NULL;

-- Correlate detached retries until revocation without carrying the applicant ID into cleanup.
ALTER TABLE app.users ADD COLUMN application_cleanup_group uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE app.job_application_upload_staging ADD COLUMN cleanup_group uuid;
ALTER TABLE app.job_application_unsettled_writes ADD COLUMN cleanup_group uuid;
CREATE INDEX application_pending_group ON app.job_application_unsettled_writes(cleanup_group)
    WHERE cleanup_group IS NOT NULL;
CREATE INDEX application_staging_group ON app.job_application_upload_staging(cleanup_group)
    WHERE cleanup_group IS NOT NULL;

-- V12 did not fence transport retries. Keep its remaining keys under observation even after
-- history retirement. The worker excludes any ticket still protected by a live attachment.
INSERT INTO app.job_application_unsettled_writes(object_key,erasure_id,due_since,cleanup_group)
SELECT f.object_key,f.erasure_id,f.purge_after,u.application_cleanup_group
FROM app.job_application_attachments f
JOIN app.job_applications a ON a.id=f.application_id
LEFT JOIN app.users u ON u.id=a.applicant_id
WHERE f.object_key IS NOT NULL;
