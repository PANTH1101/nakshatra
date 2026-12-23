CREATE TABLE app.resumes (
    id UUID PRIMARY KEY,
    applicant_id UUID NOT NULL REFERENCES app.applicant_profiles(user_id),
    display_name VARCHAR(200) NOT NULL CHECK (btrim(display_name) <> ''),
    preferred BOOLEAN NOT NULL DEFAULT false,
    deletion_pending BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (NOT deletion_pending OR NOT preferred)
);

CREATE INDEX resumes_applicant_idx ON app.resumes (applicant_id, created_at DESC, id);
CREATE UNIQUE INDEX resumes_one_preferred_idx ON app.resumes (applicant_id) WHERE preferred;

CREATE TABLE app.resume_versions (
    id UUID PRIMARY KEY,
    resume_id UUID NOT NULL REFERENCES app.resumes(id) ON DELETE CASCADE,
    version_number INTEGER NOT NULL CHECK (version_number > 0),
    original_filename VARCHAR(200) NOT NULL,
    object_key UUID NOT NULL UNIQUE,
    content_type VARCHAR(100) NOT NULL CHECK (content_type IN (
        'application/pdf', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document')),
    size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
    sha256 CHAR(64) NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (resume_id, version_number)
);
