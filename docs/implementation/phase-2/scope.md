# Phase 2 Scope — Authentication and User Management

## Confirmed Decisions

All 11 open decisions for Phase 2 are now resolved. The table below is the authoritative reference; details follow in context throughout this document.

| ID | Decision | Outcome |
|---|---|---|
| OD-1 | JWT access-token lifetime | 10 minutes |
| OD-2 | Refresh-token lifetime | 7 days |
| OD-3 | Refresh-token rotation | Rotate on use; reuse detection revokes entire token family |
| OD-4 | Refresh-token storage | PostgreSQL (`app.refresh_tokens`), hashed only |
| OD-5 | JWT transport | Access token in response body / `Authorization: Bearer` header; refresh token in `HttpOnly Secure` cookie with `SameSite` policy; never `localStorage` |
| OD-6 | Email provider | SMTP abstraction via environment variables; Mailpit for dev; production provider TBD; no hardcoded provider |
| OD-7 | Google OAuth2 | In scope (Milestone 2.8), after normal auth is complete; safe account linking; no auto-link on unverified email claim alone |
| OD-8 | Account status model | States: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`; full transition rules defined |
| OD-9 | Unverified login | Not permitted; verification required before any authenticated access |
| OD-10 | Super-admin bootstrap | One-time bootstrap command from env vars; no public admin registration endpoint; password change required after provisioning |
| OD-11 | Rate limiting | Bucket4j (in-memory); login 5 attempts/15 min → 15-min lockout; generic failure messages; no permanent lockouts |

## Confirmed Technical Constraints

The following technical constraints are locked for Phase 2 and must be respected during implementation.

| Constraint | Detail |
|---|---|
| JWT access-token lifetime | Exactly 10 minutes (600 seconds). Configured via environment variable (never hardcoded). |
| Refresh-token lifetime | Exactly 7 days. Configured via environment variable. |
| Refresh-token rotation | Atomic: revoke old + issue new in one `@Transactional` service call. |
| Reuse detection | On second use of a replaced token: revoke all tokens in the same rotation family, return 401. |
| Cookie attributes | `HttpOnly`, `Secure` (production only), `SameSite=Strict` (or `Lax` — confirm during implementation), `Path=/api/v1/auth/refresh`. |
| Token storage | Hashes only (BCrypt or SHA-256). Raw values never written to the database. |
| Rate limiting implementation | Bucket4j `ConcurrentHashMap`-backed in-memory buckets. Single-instance only. |
| Email abstraction | `JavaMailSender`-backed `EmailService` interface. No provider hardcoded. |
| SMTP env vars | `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`. |
| Bootstrap env vars | `BOOTSTRAP_ADMIN_ENABLED`, `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD`. |
| JWT signing key | Loaded from environment variable. Never hardcoded. HS256 or RS256 — confirm algorithm during Milestone 2.3. |
| No Redis | Redis is not added in Phase 2. In-memory rate limiting and DB-persisted refresh tokens are sufficient. |
| No localStorage | Neither access nor refresh tokens are ever stored in `localStorage`. |

---

### User Registration
- A new user can register with an email address, password, and role selection.
- Roles available at registration: `APPLICANT`, `RECRUITER`. The `ADMIN` role is not self-assignable (see OD-10).
- The password is hashed with BCrypt before storage. The plain-text password is never persisted or logged.
- Duplicate email addresses are rejected with a clear error response.
- Registration creates a user with status `PENDING_VERIFICATION` and triggers the email verification flow.
- Registration is rate-limited per IP (OD-11).

### Email Verification
- After registration, the system sends a time-limited verification token to the registered email address.
- The user clicks the link (or submits the token) to activate their account, transitioning it to `ACTIVE`.
- Resend of the verification email is supported. Resending invalidates any existing unused token for that user before creating the new one.
- Token expiry and single-use enforcement are required.
- Email verification resend is rate-limited per account and per IP (OD-11).
- **OD-9 (DECIDED):** Users with status `PENDING_VERIFICATION` cannot log in. No access token is issued until the account is `ACTIVE`.

### Login and JWT
- A registered, `ACTIVE` user can log in with email and password.
- **OD-9 (DECIDED):** `PENDING_VERIFICATION` and `SUSPENDED` users are rejected at login.
- On successful login, the system issues:
  - A JWT access token valid for **10 minutes** (OD-1), returned in the response body.
  - A refresh token valid for **7 days** (OD-2), delivered via an `HttpOnly Secure` cookie with `SameSite` policy (OD-5).
- The access token is sent by the client via `Authorization: Bearer` header (OD-5). It is stored in frontend memory, never `localStorage`.
- Login is rate-limited: 5 failed attempts per account per 15 minutes triggers a 15-minute temporary lockout. Failed-attempt counter resets on successful authentication (OD-11).
- Generic failure messages at all times. Never reveal whether an email exists (OD-11).

### Spring Security and Role-Based Access Control
- Spring Security is added to the project in this phase.
- All existing endpoints (`/actuator/health`, `/swagger-ui.html`, `/v3/api-docs`) remain publicly accessible.
- All future business endpoints are secured by default.
- Role-based access control is enforced via `@PreAuthorize` or `SecurityConfig` rules.
- Three roles: `APPLICANT`, `RECRUITER`, `ADMIN`.

### Refresh-Token Management
- **OD-3 (DECIDED):** Refresh tokens rotate on every use. Each refresh operation:
  1. Validates the presented token.
  2. Revokes the old token (sets `revoked_at`).
  3. Issues a new refresh token and records `replaced_by_token_id` on the old token.
  4. Returns a new access token and sets the new refresh cookie.
- **Reuse detection:** If a token that has already been replaced is presented, the entire token family is revoked and the user must re-authenticate.
- **OD-4 (DECIDED):** Refresh tokens are stored in `app.refresh_tokens` as hashes. The raw token is never persisted.
- Logout revokes the current refresh token.
- Token refresh is rate-limited per session and per IP (OD-11).

### Password Reset
- A user can request a password reset by providing their email address.
- The system sends a time-limited reset token to that address. The response is always `200 OK` regardless of whether the email exists (prevents enumeration, per OD-11).
- The user submits the token and new password to complete the reset.
- Tokens are single-use and expire after a defined period. Any existing unused token for the same user is invalidated when a new request is made.
- After a successful password reset, all existing refresh tokens for that user are revoked.
- Password reset is rate-limited per account and per IP (OD-11).

### Email Provider
- **OD-6 (DECIDED):** The email service is backed by an SMTP abstraction configured entirely via environment variables. No provider is hardcoded.
- Development: Mailpit (local testing).
- Production: provider TBD, configured via environment variables.

### Account Status Lifecycle
- **OD-8 (DECIDED):** Three states: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`.
- Transitions:
  - Register → `PENDING_VERIFICATION`
  - Verify email → `ACTIVE`
  - Admin suspend → `SUSPENDED`
  - Admin restore → `ACTIVE` (only if email is already verified)
- Suspended users cannot authenticate.
- No permanent account deletion.

### Optional: Google OAuth2 Login (Milestone 2.8)
- **OD-7 (DECIDED):** Google OAuth2 is in scope, implemented after normal auth (registration, login, JWT, refresh) is complete.
- A user can authenticate via Google; this links to an existing or new Nakshatra user.
- Automatic account linking based solely on an unverified email claim from Google is not permitted.
- Google-authenticated users share the same internal user identity and RBAC as password-authenticated users.
- OAuth2 users may have `password_hash = null` in the database.
- Google client ID and secret are loaded from environment variables only.

### Super-Admin Bootstrap (Milestone 2.10)
- **OD-10 (DECIDED):** A one-time bootstrap command creates the first `ADMIN` account.
- Reads initial email and password from environment variables; BCrypt-hashes the password.
- Creates the admin account only if no admin currently exists.
- The bootstrap is a no-op after first use (disabled once an admin exists).
- No public admin registration endpoint at any time.
- The provisioned admin must change their password after initial login.

### Rate Limiting (Milestone 2.10)
- **OD-11 (DECIDED):** Implemented with Bucket4j (in-memory) for the initial single-instance deployment.
- Login: 5 failed attempts per account per 15 minutes → 15-minute temporary lockout.
- Password reset, email verification resend, registration: rate-limited per account and per IP.
- Token refresh: rate-limited per session and per IP.
- Failed-attempt counters reset on successful authentication.
- No permanent lockouts.
- Generic authentication failure messages at all times. Never reveal whether an email exists.
- Migrate to distributed rate limiting (e.g. Redis-backed Bucket4j) if multi-instance deployment is adopted.

---

## Explicit Exclusions

The following are **not part of Phase 2** and must not be implemented:

- Job listings, applications, interviews, offers, or any other business domain entity.
- Recruiter-specific or applicant-specific profile data beyond the `users` table (e.g. resume metadata, company profiles).
- File upload or MinIO integration (Phase 3).
- Admin panel UI or admin management endpoints beyond what Spring Security and the bootstrap require (Phase 12).
- Notifications or email beyond verification and password-reset emails (Phase 11).
- AI features of any kind (Phases 7–9).
- Frontend (React/Vite) implementation (Phases 13–14).
- pgvector, Spring AI, or Gemini dependencies.
- Multi-tenancy or organization management.
- Any schema change beyond `V2__auth_schema.sql`.
- `DEACTIVATED` account status (removed from scope by OD-8 decision).
- Other OAuth2 providers (GitHub, LinkedIn, etc.) in Phase 2.
