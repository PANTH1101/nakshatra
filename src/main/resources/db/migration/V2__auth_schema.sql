-- V2: Authentication schema (Phase 2)
-- Creates the user identity, role, token, and verification tables required for
-- JWT-based authentication with refresh-token rotation and email verification.

-- ---------------------------------------------------------------------------
-- Table: app.users
-- ---------------------------------------------------------------------------
CREATE TABLE app.users (
    id                    UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    email                 VARCHAR(255) NOT NULL,
    -- NULL is allowed for future OAuth2-only accounts that have no password (OD-7).
    password_hash         VARCHAR(255) NULL,
    status                VARCHAR(50)  NOT NULL DEFAULT 'PENDING_VERIFICATION',
    email_verified_at     TIMESTAMPTZ  NULL,
    failed_login_attempts INTEGER      NOT NULL DEFAULT 0,
    locked_until          TIMESTAMPTZ  NULL,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_users_status
        CHECK (status IN ('PENDING_VERIFICATION', 'ACTIVE', 'SUSPENDED')),
    CONSTRAINT chk_users_failed_login_attempts
        CHECK (failed_login_attempts >= 0)
);

-- Case-insensitive uniqueness: normalise email to lowercase at the application
-- layer, then enforce with an expression index so both paths agree.
CREATE UNIQUE INDEX idx_users_email_lower ON app.users (lower(email));

-- ---------------------------------------------------------------------------
-- Table: app.user_roles
-- ---------------------------------------------------------------------------
-- Join table storing the roles assigned to each user.
-- Composite PK prevents duplicate role assignments.
CREATE TABLE app.user_roles (
    user_id     UUID        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    role        VARCHAR(50) NOT NULL,
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, role),
    CONSTRAINT chk_user_roles_role
        CHECK (role IN ('APPLICANT', 'RECRUITER', 'ADMIN'))
);

-- ---------------------------------------------------------------------------
-- Table: app.refresh_tokens
-- ---------------------------------------------------------------------------
CREATE TABLE app.refresh_tokens (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID         NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    -- SHA-256 or BCrypt hash of the raw token; raw value is never stored.
    token_hash      VARCHAR(255) NOT NULL,
    -- Groups tokens in a rotation chain for reuse detection (OD-3).
    family_id       UUID         NOT NULL,
    expires_at      TIMESTAMPTZ  NOT NULL,
    revoked_at      TIMESTAMPTZ  NULL,
    -- Set to the successor token's id when this token is rotated.
    replaced_by_id  UUID         NULL REFERENCES app.refresh_tokens(id),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_refresh_tokens_token_hash    UNIQUE (token_hash),
    CONSTRAINT uq_refresh_tokens_replaced_by_id UNIQUE (replaced_by_id)
);

CREATE INDEX idx_refresh_tokens_user_id    ON app.refresh_tokens (user_id);
CREATE INDEX idx_refresh_tokens_family_id  ON app.refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_expires_at ON app.refresh_tokens (expires_at);

-- ---------------------------------------------------------------------------
-- Table: app.user_verification_tokens
-- ---------------------------------------------------------------------------
CREATE TABLE app.user_verification_tokens (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID         NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    -- Hash of the raw token; raw value is emailed to the user and never stored.
    token_hash VARCHAR(255) NOT NULL,
    -- 24 hours from creation (OD-9).
    expires_at TIMESTAMPTZ  NOT NULL,
    -- NULL = unused; non-null timestamp = consumed or invalidated by resend.
    used_at    TIMESTAMPTZ  NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_verification_tokens_token_hash UNIQUE (token_hash)
);

CREATE INDEX idx_user_verification_tokens_user_id    ON app.user_verification_tokens (user_id);
CREATE INDEX idx_user_verification_tokens_expires_at ON app.user_verification_tokens (expires_at);

-- ---------------------------------------------------------------------------
-- Table: app.password_reset_tokens
-- ---------------------------------------------------------------------------
CREATE TABLE app.password_reset_tokens (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID         NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    -- Hash of the raw token; raw value is emailed to the user and never stored.
    token_hash VARCHAR(255) NOT NULL,
    -- 1 hour from creation (shorter window due to higher sensitivity).
    expires_at TIMESTAMPTZ  NOT NULL,
    -- NULL = unused; non-null timestamp = consumed or invalidated by new request.
    used_at    TIMESTAMPTZ  NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_password_reset_tokens_token_hash UNIQUE (token_hash)
);

CREATE INDEX idx_password_reset_tokens_user_id    ON app.password_reset_tokens (user_id);
CREATE INDEX idx_password_reset_tokens_expires_at ON app.password_reset_tokens (expires_at);
