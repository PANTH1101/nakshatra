# Phase 2 Database Design

> **Status: PLANNED — design only.** None of these tables exist in the database today. They will be created by the Flyway migration `V2__auth_schema.sql` during Milestone 2.1.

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
    status        varchar(30)   NOT NULL,    -- PENDING_VERIFICATION | ACTIVE | SUSPENDED
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email)
);
```

**Notes:**
- `password_hash` is nullable to support Google OAuth2 accounts that have no password.
- `role` and `status` are stored as `varchar` mapped to Java enums at the application layer. This avoids PostgreSQL `CREATE TYPE` migrations when enum values are added, at the cost of stricter DB-level constraint enforcement.
- **Account status values (OD-8, DECIDED):** `PENDING_VERIFICATION` (registered, email not yet verified), `ACTIVE` (email verified, account usable), `SUSPENDED` (admin action). `DEACTIVATED` is not in scope for Phase 2.
- **Status transition rules (OD-8, DECIDED):**
  - Register → `PENDING_VERIFICATION`
  - Verify email → `ACTIVE`
  - Admin suspend → `SUSPENDED`
  - Admin restore → `ACTIVE` (only if email verified)
  - Suspended users cannot authenticate.
  - No permanent account deletion.
- An index on `email` is implicit from the unique constraint.

---

## Table: `app.refresh_tokens`

Stores server-side refresh-token records. Storage in PostgreSQL is confirmed by OD-4.

```sql
CREATE TABLE app.refresh_tokens (
    id                   bigserial     PRIMARY KEY,
    user_id              bigint        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    token_hash           varchar(255)  NOT NULL,
    expires_at           timestamptz   NOT NULL,
    revoked_at           timestamptz   NULL,
    created_at           timestamptz   NOT NULL DEFAULT now(),
    replaced_by_token_id bigint        NULL REFERENCES app.refresh_tokens(id)
);

CREATE INDEX idx_refresh_tokens_user_id ON app.refresh_tokens(user_id);
```

**Notes (decisions now confirmed):**
- **OD-4 (DECIDED):** Only the **hash** of the refresh token is stored. The raw token is returned to the client once and never persisted.
- **OD-3 (DECIDED):** `replaced_by_token_id` supports rotate-on-use. When a refresh token is used, it is replaced by a new token; this column records the successor. Following the chain of `replaced_by_token_id` values identifies the token family. If a token that has already been replaced is presented again (reuse detection), the entire family is revoked.
- `revoked_at` is `NULL` for active tokens and set to the revocation timestamp when revoked. This replaces the previous `revoked boolean` column.
- `ON DELETE CASCADE` removes tokens when the user account is deleted.
- The index on `user_id` supports efficient lookup of all tokens for a user (e.g. logout-all-devices).
- **OD-5 (DECIDED):** The raw refresh token value is delivered to the client via an `HttpOnly Secure` cookie with an appropriate `SameSite` policy. It is never accessible via JavaScript and never stored in `localStorage`. The access token is returned in the response body and sent via `Authorization: Bearer` header.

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
- **OD-9 (DECIDED):** Verification is mandatory before login is permitted. When a resend is requested, any existing unused token for the same user is invalidated (marked `used = true`) before the new token is created.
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
- A new reset request invalidates (marks `used = true`) any existing unused token for the same user, so only the most recent token is valid.

---

## Entity Relationships

```
app.users (1) ──< app.refresh_tokens              (many per user; self-referencing via replaced_by_token_id for rotation chain)
app.users (1) ──< app.email_verification_tokens   (many per user, one active at a time)
app.users (1) ──< app.password_reset_tokens       (many per user, one active at a time)
```

---

## Decided Schema Impacts

| Decision | Impact | Status |
|---|---|---|
| OD-3: Rotation on use with reuse detection | `replaced_by_token_id` column on `refresh_tokens`; `revoked_at` timestamp instead of boolean | DECIDED |
| OD-4: PostgreSQL storage, never raw tokens | `app.refresh_tokens` table with `token_hash` only | DECIDED |
| OD-5: HttpOnly cookie for refresh, Bearer header for access | No schema impact; affects controller and security config | DECIDED |
| OD-8: Account status model | `status` values are `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED` | DECIDED |
| OD-9: No login before verification | Enforced in login service logic, no additional schema needed | DECIDED |
| OD-10: Super-admin bootstrap | Bootstrap command only; no seed row in migration SQL | DECIDED |

---

## Hibernate Entity Mapping Notes

Each table must be mapped to a `@Entity` class with `@Table(schema = "app", name = "...")`. Enum fields (`role`, `status`) must use `@Enumerated(EnumType.STRING)` to match the `varchar` column type. All entities follow constructor injection and no-business-logic rules from `coding-standards.md`.
