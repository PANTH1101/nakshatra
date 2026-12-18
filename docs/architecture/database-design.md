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

## Planned Phase 2 Schema Additions

> **Status: PLANNED — not yet implemented.** The following tables are the design target for Phase 2 (`V2__auth_schema.sql`). They do not exist in the database today.

### `app.users`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` | PRIMARY KEY | Auto-incrementing surrogate key |
| `email` | `varchar(255)` | UNIQUE, NOT NULL | Login identifier |
| `password_hash` | `varchar(255)` | NULL allowed | Null for OAuth-only accounts |
| `role` | `varchar(20)` | NOT NULL | Enum: `APPLICANT`, `RECRUITER`, `ADMIN` |
| `status` | `varchar(30)` | NOT NULL | Enum: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`, `DEACTIVATED` |
| `created_at` | `timestamptz` | NOT NULL, DEFAULT now() | |
| `updated_at` | `timestamptz` | NOT NULL, DEFAULT now() | |

### `app.refresh_tokens`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` | PRIMARY KEY | |
| `user_id` | `bigint` | NOT NULL, FK → `app.users(id)` | |
| `token_hash` | `varchar(255)` | NOT NULL | Store hash, never raw token |
| `expires_at` | `timestamptz` | NOT NULL | |
| `revoked` | `boolean` | NOT NULL, DEFAULT false | |
| `created_at` | `timestamptz` | NOT NULL, DEFAULT now() | |

### `app.email_verification_tokens`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` | PRIMARY KEY | |
| `user_id` | `bigint` | NOT NULL, FK → `app.users(id)` | |
| `token_hash` | `varchar(255)` | NOT NULL | Store hash, never raw token |
| `expires_at` | `timestamptz` | NOT NULL | |
| `used` | `boolean` | NOT NULL, DEFAULT false | |
| `created_at` | `timestamptz` | NOT NULL, DEFAULT now() | |

### `app.password_reset_tokens`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `id` | `bigserial` | PRIMARY KEY | |
| `user_id` | `bigint` | NOT NULL, FK → `app.users(id)` | |
| `token_hash` | `varchar(255)` | NOT NULL | Store hash, never raw token |
| `expires_at` | `timestamptz` | NOT NULL | |
| `used` | `boolean` | NOT NULL, DEFAULT false | |
| `created_at` | `timestamptz` | NOT NULL, DEFAULT now() | |

### Open Decisions Affecting Phase 2 Schema

- **Refresh-token storage approach** (OPEN DECISION A13): If Redis or in-memory is chosen instead of DB persistence, the `refresh_tokens` table may not be needed.
- **Account status states** (OPEN DECISION S1/S2): The exact set of `status` enum values and transition rules is not finalized.
- **Role as DB enum vs. varchar**: Using `varchar` with application-level enum gives more Flyway flexibility; using a PostgreSQL `CREATE TYPE` is stricter. Not decided.

## Planned Later Schema Additions

| Phase | Addition |
|---|---|
| 3 | File/resume metadata tables |
| 4 | `jobs`, `job_applications` tables |
| 5 | `interviews` table |
| 6 | `offers` table |
| 7–9 | `vector` columns (pgvector extension) for embeddings |
