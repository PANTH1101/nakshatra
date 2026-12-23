CREATE TABLE app.resume_parse_jobs (
    id UUID PRIMARY KEY,
    resume_version_id UUID NOT NULL REFERENCES app.resume_versions(id) ON DELETE CASCADE,
    status VARCHAR(24) NOT NULL DEFAULT 'QUEUED' CHECK (status IN (
        'QUEUED', 'PROCESSING', 'READY_FOR_REVIEW', 'FAILED', 'CONFIRMED', 'DISCARDED', 'EXPIRED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    lease_token UUID,
    lease_expires_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > created_at),
    schema_version INTEGER NOT NULL DEFAULT 1 CHECK (schema_version > 0),
    candidate_draft JSONB,
    failure_code VARCHAR(32) CHECK (failure_code IN (
        'UNSUPPORTED_FORMAT', 'UNREADABLE_DOCUMENT', 'NO_TEXT', 'LIMIT_EXCEEDED',
        'EXTRACTION_BUSY', 'STORAGE_UNAVAILABLE', 'SOURCE_UNAVAILABLE', 'LEASE_EXHAUSTED', 'INTERNAL_ERROR')),
    CHECK ((status = 'PROCESSING') = (lease_token IS NOT NULL)),
    CHECK ((status = 'PROCESSING') = (lease_expires_at IS NOT NULL)),
    CHECK ((status = 'READY_FOR_REVIEW') = (candidate_draft IS NOT NULL)),
    CHECK (candidate_draft IS NULL OR jsonb_typeof(candidate_draft) = 'object'),
    CHECK ((status = 'FAILED') = (failure_code IS NOT NULL))
);

CREATE UNIQUE INDEX resume_parse_jobs_one_active_idx ON app.resume_parse_jobs (resume_version_id)
    WHERE status IN ('QUEUED', 'PROCESSING', 'READY_FOR_REVIEW');
CREATE INDEX resume_parse_jobs_version_idx ON app.resume_parse_jobs (resume_version_id);
CREATE INDEX resume_parse_jobs_queued_idx ON app.resume_parse_jobs (next_attempt_at, created_at) WHERE status = 'QUEUED';
CREATE INDEX resume_parse_jobs_lease_idx ON app.resume_parse_jobs (lease_expires_at) WHERE status = 'PROCESSING';
CREATE INDEX resume_parse_jobs_expiry_idx ON app.resume_parse_jobs (expires_at)
    WHERE status IN ('QUEUED', 'PROCESSING', 'READY_FOR_REVIEW');
