# Phase 2 Database Design

> **Status: PLANNED — design only.** None of these tables exist in the database today. They will be created by the Flyway migration `V2__auth_schema.sql` during Milestone 2.1. Do not write this migration until all open decisions that affect the schema are resolved.

## Migration File

**File:** `src/main/resources/db/migration/V2__auth_schema.sql`

This is the only new migration file for Phase 2. It creates all four tables below within the existing `app` schema.

---

## Table: `app.users`

The central identity table for all platform users.

```sql
CREATE TABLE app.users (
    id            bigserial     PRIMARY KEY,
    email         varchar(255)  NOT NULL,
    password_hash varchar(255)  NULL,        -- NULL for OAuth-only accounts
    role          varchar(20)   NOT NULL,    -- APPLICANT | RECRUITER | ADMIN
    status        varchar(30)   NOT NULL,    -- PENDING_VERIFICATION | ACTIVE | SUSPENDED | DEACTIVATED
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email)
);
```

**Notes:**
- `password_hash` is nullable to support Google OAuth2 accounts that have no password.
- `role` and `status` are stored as `varchar` mapped to Java enums at the application layer. This avoids PostgreSQL `CREATE TYPE` migrations when enum values are added, at the cost of stricter DB-level constraint enforcement.
- The exact set of `status` values is subject to OD-8.
- An index on `email` is implicit from the unique constraint.

---

## Table: `app.refresh_tokens`

Stores server-side refresh-token records. Required only if OD-4 resolves to database storage. If Redis or a stateless approach is chosen, this table may not be created.

```sql
CREATE TABLE app.refresh_tokens (
    id         bigserial     PRIMARY KEY,
    user_id    bigint        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    token_hash varchar(255)  NOT NULL,
    expires_at timestamptz   NOT NULL,
    revoked    boolean       NOT NULL DEFAULT false,
    created_at timestamptz   NOT NULL DEFAULT now()
);

CREATE INDEX idx_refresh_tokens_user_id ON app.refresh_tokens(user_id);
```

**Notes:**
- Only the **hash** of the refresh token is stored. The raw token is returned to the client once and never persisted.
- `ON DELETE CASCADE` removes tokens when the user account is deleted.
- The index on `user_id` supports efficient lookup of all tokens for a user (e.g. logout-all-devices).

---

## Table: `app.email_verification_tokens`

Stores tokens sent to users to verify their email address at registration.

```sql
CREATE TABLE app.email_verification_tokens (
    id         bigserial     PRIMARY KEY,
    user_id    bigint        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    token_hash varchar(255)  NOT NULL,
    expires_at timestamptz   NOT NULL,
    used       boolean       NOT NULL DEFAULT false,
    created_at timestamptz   NOT NULL DEFAULT now()
);

CREATE INDEX idx_email_verification_tokens_user_id ON app.email_verification_tokens(user_id);
```

**Notes:**
- `used = true` after the token has been consumed. Reuse of a consumed token must be rejected.
- Expired or used tokens should be periodically cleaned up (cleanup strategy not yet decided).

---

## Table: `app.password_reset_tokens`

Stores tokens sent to users who request a password reset.

```sql
CREATE TABLE app.password_reset_tokens (
    id         bigserial     PRIMARY KEY,
    user_id    bigint        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    token_hash varchar(255)  NOT NULL,
    expires_at timestamptz   NOT NULL,
    used       boolean       NOT NULL DEFAULT false,
    created_at timestamptz   NOT NULL DEFAULT now()
);

CREATE INDEX idx_password_reset_tokens_user_id ON app.password_reset_tokens(user_id);
```

**Notes:**
- Same single-use and expiry enforcement as email verification tokens.
- A new reset request should invalidate (mark `used = true`) any existing unused token for the same user, so only the most recent token is valid.

---

## Entity Relationships

```
app.users (1) ──< app.refresh_tokens         (many per user)
app.users (1) ──< app.email_verification_tokens (many per user, one active at a time)
app.users (1) ──< app.password_reset_tokens  (many per user, one active at a time)
```

---

## Open Decisions Affecting This Schema

| Decision | Impact |
|---|---|
| OD-4: Refresh-token storage | If not DB, `app.refresh_tokens` may be omitted from the migration |
| OD-8: Account status model | Determines the full set of valid `status` values |
| OD-3: Rotation policy | May affect indexes or additional columns on `refresh_tokens` |
| OD-10: Super-admin provisioning | May require a seed row in `app.users` within the migration (must not contain a real password) |

---

## Hibernate Entity Mapping Notes

Each table must be mapped to a `@Entity` class with `@Table(schema = "app", name = "...")`. Enum fields (`role`, `status`) must use `@Enumerated(EnumType.STRING)` to match the `varchar` column type. All entities follow constructor injection and no-business-logic rules from `coding-standards.md`.
