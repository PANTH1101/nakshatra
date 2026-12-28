ALTER TABLE app.user_verification_tokens
    ADD COLUMN failed_attempts integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_verification_failed_attempts CHECK (failed_attempts BETWEEN 0 AND 5);
