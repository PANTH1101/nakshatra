-- V4: External OAuth2 identities and short-lived OAuth2 PKCE transactions (Milestone 2.8)

CREATE TABLE app.user_external_identities (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          UUID         NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    provider         VARCHAR(50)  NOT NULL,
    provider_subject VARCHAR(255) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_external_identities_provider_subject UNIQUE (provider, provider_subject),
    CONSTRAINT uq_user_external_identities_user_provider    UNIQUE (user_id, provider),
    CONSTRAINT chk_user_external_identities_provider
        CHECK (provider IN ('GOOGLE'))
);

CREATE INDEX idx_user_external_identities_user_id ON app.user_external_identities (user_id);

CREATE TABLE app.oauth_transactions (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    state_hash    VARCHAR(64)  NOT NULL,
    binding_hash  VARCHAR(64)  NOT NULL,
    code_verifier VARCHAR(128) NOT NULL,
    flow_type     VARCHAR(20)  NOT NULL,
    role          VARCHAR(50)  NULL,
    link_user_id  UUID         NULL REFERENCES app.users(id) ON DELETE CASCADE,
    expires_at    TIMESTAMPTZ  NOT NULL,
    used_at       TIMESTAMPTZ  NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_oauth_transactions_state_hash UNIQUE (state_hash),
    CONSTRAINT chk_oauth_transactions_flow_type CHECK (flow_type IN ('LOGIN', 'LINK')),
    CONSTRAINT chk_oauth_transactions_role CHECK (role IS NULL OR role IN ('APPLICANT', 'RECRUITER'))
);

CREATE INDEX idx_oauth_transactions_expires_at ON app.oauth_transactions (expires_at);
