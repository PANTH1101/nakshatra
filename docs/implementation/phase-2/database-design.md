# Phase 2 Database Design

> **Status: PLANNED — design only.** None of these tables exist in the database today. They will be created by the Flyway migration `V2__auth_schema.sql` during Milestone 2.1.

## Migration File

**File:** `src/main/resources/db/migration/V2__auth_schema.sql`

This is the only new migration file for Phase 2. It creates all four tables below within the existing `app` schema.

---

## Primary Key Type: Implementation Decision

The following tables show `bigserial` as the primary key type. UUID is an equally valid alternative.

| Option | Pros | Cons |
|---|---|---|
| `bigserial` | Compact, fast B-tree index, simple FK joins | Sequential — exposes row count; not portable across shards |
| `uuid DEFAULT gen_random_uuid()` | Globally unique, non-sequential, works across distributed systems | Larger index; random UUIDs can fragment B-tree indexes (use UUID v7 or `gen_random_uuid()` for approximately sequential behavior on PG 16) |

**Confirm during Milestone 2.1 implementation.** Either is valid for Phase 2 scale. The `app.refresh_tokens.replaced_by_token_id` self-referencing FK works with both. If UUID is chosen, all FK columns must also change to `uuid`.

---

## Table: `app.users`

The central identity table for all platform users.

```sql
CREATE TABLE app.users (
    id            bigserial     PRIMARY KEY,
    email         varchar(255)  NOT NULL,
    password_hash varchar(255)  NULL,        -- NULL for OAuth2-only accounts (OD-7)
    role          varchar(20)   NOT NULL,    -- APPLICANT | RECRUITER | ADMIN
    status        varchar(30)   NOT NULL,    -- PENDING_VERIFICATION | ACTIVE | SUSPENDED
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email)
);
```

**Column notes:**
- `password_hash`: nullable to support Google OAuth2 accounts that have no password (OD-7).
- `role`: stored as `varchar`, mapped to `Role` Java enum at application layer. Using `varchar` avoids PostgreSQL `CREATE TYPE` migration when enum values change.
- `status`: stored as `varchar`, mapped to `UserStatus` Java enum. Values: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`. `DEACTIVATED` is not in scope (removed by OD-8).

**Status transitions (OD-8 — CONFIRMED):**
- Register → `PENDING_VERIFICATION`
- Verify email → `ACTIVE`
- Admin suspend → `SUSPENDED`
- Admin restore → `ACTIVE` (only if email is already verified)
- Suspended users cannot authenticate; all existing refresh tokens revoked on suspension.

**Indexes:**
- Unique constraint on `email` creates an implicit index — no separate `CREATE INDEX` needed.
- Application must normalize email to lowercase before storage to avoid case-insensitive duplicate issues.

---

## Table: `app.refresh_tokens`

Stores server-side refresh-token records. OD-4 confirms PostgreSQL storage.

```sql
CREATE TABLE app.refresh_tokens (
    id                   bigserial     PRIMARY KEY,
    user_id              bigint        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    token_hash           varchar(255)  NOT NULL,
    expires_at           timestamptz   NOT NULL,                -- 7 days from issuance (OD-2)
    revoked_at           timestamptz   NULL,                    -- NULL = active; timestamp = revoked
    created_at           timestamptz   NOT NULL DEFAULT now(),
    replaced_by_token_id bigint        NULL REFERENCES app.refresh_tokens(id)
);

CREATE INDEX idx_refresh_tokens_token_hash ON app.refresh_tokens(token_hash);
CREATE INDEX idx_refresh_tokens_user_id    ON app.refresh_tokens(user_id);
```

**Column notes:**
- `token_hash`: only the hash of the raw refresh token is stored (BCrypt or SHA-256). The raw value is returned to the client once and never persisted (OD-4).
- `revoked_at`: a nullable timestamp (not a boolean) so revocation time is auditable. `NULL` means the token is active.
- `replaced_by_token_id`: self-referencing FK. When a token is rotated, the old token's `replaced_by_token_id` is set to the new token's `id`. Following this chain identifies the full rotation family (OD-3).
- `ON DELETE CASCADE`: removes all tokens when the user account is deleted.

**Reuse detection logic (OD-3 — CONFIRMED):**
If a token with a non-null `replaced_by_token_id` is presented (meaning it has already been rotated), the service must:
1. Traverse the rotation chain from that token to find all tokens in the family.
2. Set `revoked_at` on every token in the family.
3. Return `401 Unauthorized` and require re-authentication.

**Token transport (OD-5 — CONFIRMED):**
The raw refresh token is delivered to the client via an `HttpOnly Secure` cookie with `SameSite=Strict` (or `Lax` — confirm during implementation) and `Path=/api/v1/auth/refresh`. It is never accessible via JavaScript and never placed in the response body.

---

## Table: `app.email_verification_tokens`

Stores tokens sent to users to verify their email address at registration.

```sql
CREATE TABLE app.email_verification_tokens (
    id         bigserial     PRIMARY KEY,
    user_id    bigint        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    token_hash varchar(255)  NOT NULL,
    expires_at timestamptz   NOT NULL,       -- 24 hours from creation (OD-9)
    used_at    timestamptz   NULL,            -- NULL = not yet used; timestamp = consumed
    created_at timestamptz   NOT NULL DEFAULT now()
);

CREATE INDEX idx_email_verification_tokens_token_hash ON app.email_verification_tokens(token_hash);
CREATE INDEX idx_email_verification_tokens_user_id    ON app.email_verification_tokens(user_id);
```

**Column notes:**
- `token_hash`: only the hash is stored. The raw token is emailed to the user and never persisted.
- `used_at`: nullable timestamp (not a boolean) so consumption time is auditable. A token is considered used when `used_at IS NOT NULL`.
- `expires_at`: 24 hours from `created_at` (OD-9). Tokens are rejected if `now() > expires_at`, even if `used_at IS NULL`.

**Resend behavior (OD-9 — CONFIRMED):**
When a resend is requested, the service sets `used_at = now()` on all existing tokens for the user where `used_at IS NULL`, before creating the new token. Only the most recently issued token is valid at any time.

---

## Table: `app.password_reset_tokens`

Stores tokens sent to users who request a password reset.

```sql
CREATE TABLE app.password_reset_tokens (
    id         bigserial     PRIMARY KEY,
    user_id    bigint        NOT NULL REFERENCES app.users(id) ON DELETE CASCADE,
    token_hash varchar(255)  NOT NULL,
    expires_at timestamptz   NOT NULL,       -- 1 hour from creation
    used_at    timestamptz   NULL,            -- NULL = not yet used; timestamp = consumed
    created_at timestamptz   NOT NULL DEFAULT now()
);

CREATE INDEX idx_password_reset_tokens_token_hash ON app.password_reset_tokens(token_hash);
CREATE INDEX idx_password_reset_tokens_user_id    ON app.password_reset_tokens(user_id);
```

**Column notes:**
- `expires_at`: 1 hour from `created_at`. Shorter than verification tokens because password reset is higher-risk.
- `used_at`: nullable timestamp. A token is considered used when `used_at IS NOT NULL`.
- A new reset request sets `used_at = now()` on all existing unused tokens for the user before creating the new one.
- After a successful password reset, the service must also set `revoked_at` on all active `app.refresh_tokens` for that user.

---

## Entity Relationships (Phase 2)

```
app.users (1) ──< app.refresh_tokens              (many per user; self-referencing via replaced_by_token_id for rotation chain)
app.users (1) ──< app.email_verification_tokens   (many per user; one active/unused at a time)
app.users (1) ──< app.password_reset_tokens       (many per user; one active/unused at a time)
```

---

## Decided Schema Impacts

| Decision | Schema Impact | Status |
|---|---|---|
| OD-2: 7-day refresh token lifetime | `expires_at` column on `refresh_tokens` | CONFIRMED |
| OD-3: Rotation on use with reuse detection | `replaced_by_token_id` self-referencing FK; `revoked_at` timestamp (not boolean) on `refresh_tokens` | CONFIRMED |
| OD-4: PostgreSQL storage, never raw tokens | `app.refresh_tokens` table with `token_hash` only | CONFIRMED |
| OD-5: HttpOnly cookie for refresh, Bearer header for access | No schema impact — affects controller and Security config | CONFIRMED |
| OD-7: Google OAuth2 | `password_hash` nullable on `users` | CONFIRMED |
| OD-8: Account status model | `status` values: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`. No `DEACTIVATED`. | CONFIRMED |
| OD-9: No login before verification; 24h expiry | `email_verification_tokens.expires_at` = 24h; `used_at` timestamp | CONFIRMED |
| OD-10: Super-admin bootstrap | Bootstrap inserts a row into `app.users` at runtime — not in migration SQL | CONFIRMED |

---

## Hibernate Entity Mapping Notes

Each table must be mapped to an `@Entity` class with `@Table(schema = "app", name = "...")`. Enum fields (`role`, `status`) must use `@Enumerated(EnumType.STRING)` to match the `varchar` column type. Timestamp fields should use `java.time.Instant` or `java.time.OffsetDateTime` to match `timestamptz`.

All entities follow constructor injection and no-business-logic rules from `coding-standards.md`.

Token entities (`RefreshToken`, `EmailVerificationToken`, `PasswordResetToken`) must not expose the `token_hash` value through any DTO or response object. The hash is for server-side lookup only.
