# Database Design

## Current Schema (Phase 1 — Implemented)

The only applied Flyway migration is `V1__initial_schema.sql`. It contains a single statement:

```sql
CREATE SCHEMA IF NOT EXISTS app;
```

**No business tables exist yet.** The `app` schema is an empty namespace baseline. All future application tables will be created within this schema by subsequent Flyway migrations.

### Flyway metadata table

Flyway automatically manages a `flyway_schema_history` table in the default (`public`) schema. It tracks which migrations have been applied, their checksums, and their success status. This table must never be modified manually.

## Entity Relationships (Phase 1)

None — no domain entities are implemented in Phase 1.

## Flyway Migration Strategy

- **Source of truth:** All schema changes are delivered as versioned Flyway SQL files in `src/main/resources/db/migration/`.
- **Naming convention:** `V{version}__{description}.sql` — double underscore between version and description. Example: `V2__auth_schema.sql`.
- **Never edit an applied migration.** Once a migration file has been run against any shared environment (dev, staging, production), its content is locked. Changes require a new migration file.
- **Hibernate validates, never creates.** `ddl-auto: validate` is set in all Spring profiles. If a Flyway migration and a JPA entity are out of sync, the application will fail to start — this is intentional.
- **Two connection URLs:** Flyway uses `DB_DIRECT_URL` (direct connection, bypasses PgBouncer) to avoid prepared-statement conflicts during DDL execution on Neon.

---

## Planned Phase 2 Schema Additions

> **Status: PLANNED — not yet implemented.** The following tables are the design target for Phase 2 (`V2__auth_schema.sql`). None of these tables exist in the database today. They will be created when Milestone 2.1 is implemented.

### Primary Key Type: Implementation Decision

The tables below can use either `bigserial` (auto-incrementing integer) or `UUID` as primary keys.

| Option | Pros | Cons |
|---|---|---|
| `bigserial` | Compact, fast index, simple FK joins | Sequential — exposes row count; not portable across shards |
| `UUID` | Globally unique, non-sequential, works across distributed systems | Larger index; random UUIDs fragment B-tree indexes (use UUID v7 or `gen_random_uuid()` for sequential-ish UUIDs) |

**Decision to confirm during Milestone 2.1 implementation.** Either is valid for Phase 2 scale. The `app.refresh_tokens.replaced_by_token_id` self-referencing FK works with both. The tables below show `bigserial` as the default; substitute `uuid DEFAULT gen_random_uuid()` if UUID is chosen.

---

### `app.users`

The central identity table for all platform users.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` (or `uuid`) | PRIMARY KEY | Surrogate key — confirm type during Milestone 2.1 |
| `email` | `varchar(255)` | UNIQUE NOT NULL | Login identifier. Application normalizes to lowercase before storage. |
| `password_hash` | `varchar(255)` | NULL allowed | Null for OAuth2-only accounts (OD-7) |
| `role` | `varchar(20)` | NOT NULL | Enum: `APPLICANT`, `RECRUITER`, `ADMIN` (OD-8) |
| `status` | `varchar(30)` | NOT NULL | Enum: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED` (OD-8) |
| `created_at` | `timestamptz` | NOT NULL DEFAULT now() | |
| `updated_at` | `timestamptz` | NOT NULL DEFAULT now() | |

**Status values (OD-8 — CONFIRMED):**
- `PENDING_VERIFICATION` — registered, email not yet verified
- `ACTIVE` — email verified, account usable
- `SUSPENDED` — suspended by admin; authentication rejected

**Status transitions (OD-8 — CONFIRMED):**
- Register → `PENDING_VERIFICATION`
- Verify email → `ACTIVE`
- Admin suspend → `SUSPENDED`
- Admin restore → `ACTIVE` (only if email is already verified)

**Notes:**
- `DEACTIVATED` is not in scope for Phase 2 (removed by OD-8 decision).
- `role` and `status` are stored as `varchar` mapped to Java enums at the application layer. This avoids PostgreSQL `CREATE TYPE` migrations when enum values change.
- An index on `email` is implicit from the `UNIQUE` constraint.

**Recommended additional indexes:**
- `CREATE INDEX idx_users_email ON app.users(email);` — index is implicit from UNIQUE constraint; explicit form shown for clarity.

---

### `app.refresh_tokens`

Stores server-side refresh-token records. Storage in PostgreSQL is confirmed by OD-4.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` (or `uuid`) | PRIMARY KEY | |
| `user_id` | `bigint` (or `uuid`) | NOT NULL FK → `app.users(id)` ON DELETE CASCADE | |
| `token_hash` | `varchar(255)` | NOT NULL | Hash of the raw token (BCrypt or SHA-256). Raw value never stored. |
| `expires_at` | `timestamptz` | NOT NULL | 7-day expiry from issuance (OD-2) |
| `revoked_at` | `timestamptz` | NULL | NULL = active; set to revocation timestamp when revoked |
| `created_at` | `timestamptz` | NOT NULL DEFAULT now() | |
| `replaced_by_token_id` | `bigint` (or `uuid`) | NULL FK → `app.refresh_tokens(id)` | Self-referencing; records the successor token for rotation chain and reuse detection |

**Notes (OD-3, OD-4 — CONFIRMED):**
- `revoked_at` is a timestamp (not a boolean) so revocation time is auditable.
- `replaced_by_token_id` forms the rotation chain (token family). Following this chain from any token reaches all related tokens for a session.
- Reuse detection: if a token with a non-null `replaced_by_token_id` is presented, traverse the family from root and set `revoked_at` on every member.
- `ON DELETE CASCADE` removes tokens when the user account is deleted.

**Recommended indexes:**
```sql
CREATE INDEX idx_refresh_tokens_token_hash ON app.refresh_tokens(token_hash);
CREATE INDEX idx_refresh_tokens_user_id ON app.refresh_tokens(user_id);
```

---

### `app.email_verification_tokens`

Stores tokens sent to users to verify their email address at registration.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` (or `uuid`) | PRIMARY KEY | |
| `user_id` | `bigint` (or `uuid`) | NOT NULL FK → `app.users(id)` ON DELETE CASCADE | |
| `token_hash` | `varchar(255)` | NOT NULL | Hash of the raw token. Raw value never stored. |
| `expires_at` | `timestamptz` | NOT NULL | 24 hours from issuance (OD-9) |
| `used_at` | `timestamptz` | NULL | NULL = not yet used; set to consumption timestamp when used |
| `created_at` | `timestamptz` | NOT NULL DEFAULT now() | |

**Notes (OD-9 — CONFIRMED):**
- `used_at` is a timestamp (not a boolean) so consumption time is auditable.
- Verification tokens expire 24 hours after issuance. Expired tokens are rejected even if `used_at` is null.
- When a resend is requested, all existing unused (`used_at IS NULL`) tokens for the same user are marked used before the new token is created. Only one active token per user at a time.

**Recommended indexes:**
```sql
CREATE INDEX idx_email_verification_tokens_token_hash ON app.email_verification_tokens(token_hash);
CREATE INDEX idx_email_verification_tokens_user_id ON app.email_verification_tokens(user_id);
```

---

### `app.password_reset_tokens`

Stores tokens sent to users who request a password reset.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` (or `uuid`) | PRIMARY KEY | |
| `user_id` | `bigint` (or `uuid`) | NOT NULL FK → `app.users(id)` ON DELETE CASCADE | |
| `token_hash` | `varchar(255)` | NOT NULL | Hash of the raw token. Raw value never stored. |
| `expires_at` | `timestamptz` | NOT NULL | 1 hour from issuance |
| `used_at` | `timestamptz` | NULL | NULL = not yet used; set to consumption timestamp when used |
| `created_at` | `timestamptz` | NOT NULL DEFAULT now() | |

**Notes:**
- Password-reset tokens expire 1 hour after issuance.
- A new reset request invalidates (sets `used_at`) any existing unused token for the same user before the new token is created.
- After a successful reset, all active `app.refresh_tokens` for that user are revoked.

**Recommended indexes:**
```sql
CREATE INDEX idx_password_reset_tokens_token_hash ON app.password_reset_tokens(token_hash);
CREATE INDEX idx_password_reset_tokens_user_id ON app.password_reset_tokens(user_id);
```

---

## Entity Relationships (Phase 2 — Planned)

```
app.users (1) ──< app.refresh_tokens              (many per user; self-referencing via replaced_by_token_id for rotation chain)
app.users (1) ──< app.email_verification_tokens   (many per user, one active at a time)
app.users (1) ──< app.password_reset_tokens       (many per user, one active at a time)
```

---

## Planned Later Schema Additions

| Phase | Addition |
|---|---|
| 3 | File/resume metadata tables |
| 4 | `jobs`, `job_applications` tables |
| 5 | `interviews` table |
| 6 | `offers` table |
| 7–9 | `vector` columns (pgvector extension) for embeddings |
