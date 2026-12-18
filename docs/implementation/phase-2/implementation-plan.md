# Phase 2 Implementation Plan

Each milestone must be completed and its tests passing before the next milestone begins.

---

## Milestone 2.1 — Auth Architecture and Database Schema

### Scope
Create the database schema, base entity classes, enums, and repositories for the auth module. No HTTP endpoints in this milestone.

### Expected Files / Packages

```
src/main/resources/db/migration/
└── V2__auth_schema.sql

src/main/java/com/nakshatra/auth/
├── entity/
│   ├── User.java
│   ├── RefreshToken.java
│   ├── EmailVerificationToken.java
│   └── PasswordResetToken.java
├── enums/
│   ├── Role.java           (APPLICANT, RECRUITER, ADMIN)
│   └── UserStatus.java     (PENDING_VERIFICATION, ACTIVE, SUSPENDED)
└── repository/
    ├── UserRepository.java
    ├── RefreshTokenRepository.java
    ├── EmailVerificationTokenRepository.java
    └── PasswordResetTokenRepository.java
```

### Schema Notes (from resolved decisions)

**All four tables are created by `V2__auth_schema.sql`.** Full table definitions are in `database-design.md`.

Key schema decisions confirmed for this milestone:

| Column / Table | Decision | Detail |
|---|---|---|
| Primary key type | Confirm during implementation | `bigserial` (default) or `uuid DEFAULT gen_random_uuid()` — both valid; must be consistent across all four tables |
| `refresh_tokens.revoked_at` | `timestamptz NULL` (not boolean) | NULL = active; set on revocation (OD-3) |
| `refresh_tokens.replaced_by_token_id` | Self-referencing FK, nullable | Records the successor token for rotation chain and reuse detection (OD-3) |
| `refresh_tokens.expires_at` | 7-day expiry from issuance | Configured in service, not enforced by DB constraint (OD-2) |
| `email_verification_tokens.used_at` | `timestamptz NULL` (not boolean) | NULL = not yet used (OD-9) |
| `email_verification_tokens.expires_at` | 24h from creation | OD-9 |
| `password_reset_tokens.used_at` | `timestamptz NULL` (not boolean) | NULL = not yet used |
| `password_reset_tokens.expires_at` | 1h from creation | |
| `users.status` | `varchar(30)` | Values: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`. No `DEACTIVATED`. (OD-8) |
| `users.password_hash` | `varchar(255) NULL` | Nullable for OAuth2-only accounts (OD-7) |

**Recommended indexes** (include in `V2__auth_schema.sql`):
```sql
CREATE INDEX idx_refresh_tokens_token_hash              ON app.refresh_tokens(token_hash);
CREATE INDEX idx_refresh_tokens_user_id                 ON app.refresh_tokens(user_id);
CREATE INDEX idx_email_verification_tokens_token_hash   ON app.email_verification_tokens(token_hash);
CREATE INDEX idx_email_verification_tokens_user_id      ON app.email_verification_tokens(user_id);
CREATE INDEX idx_password_reset_tokens_token_hash       ON app.password_reset_tokens(token_hash);
CREATE INDEX idx_password_reset_tokens_user_id          ON app.password_reset_tokens(user_id);
```

### Dependencies
- Phase 1 complete; `app` schema exists.
- OD-2, OD-3, OD-4, OD-7, OD-8, OD-9 resolved — all CONFIRMED (see README.md).

### Acceptance Criteria
- `V2__auth_schema.sql` applies cleanly via Flyway.
- Application context starts with `ddl-auto: validate` after migration.
- All four entities pass Hibernate validation against the new schema.
- Repositories load in context.

### Testing Requirements
- Integration test: Flyway applies `V2` migration; Hibernate validates all four entities.
- No unit tests needed for plain repository interfaces.

### Explicit Exclusions
- No HTTP endpoints, no service logic, no Spring Security.

---

## Milestone 2.2 — Registration Endpoint

### Scope
Implement user registration: validate input, hash password, persist user, trigger email verification token creation (token stored, email send deferred to Milestone 2.6).

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (POST /api/v1/auth/register)
├── service/
│   └── UserService.java              (register() method)
└── dto/
    ├── RegisterRequest.java          (email, password, role — with @Valid constraints)
    └── RegisterResponse.java         (userId, email, role, status)
```

### Dependencies
- Milestone 2.1 complete (User entity and UserRepository exist).
- BCrypt available via Spring Security Crypto (add `spring-boot-starter-security` to `pom.xml` or `spring-security-crypto` standalone — resolve before this milestone).

### Acceptance Criteria
- `POST /api/v1/auth/register` with valid data returns `201 Created` with a `RegisterResponse`.
- Duplicate email returns `400 Bad Request` with an error message.
- Missing or invalid fields return `400` with field-level validation errors via the standard `ApiResponse` envelope.
- Password is BCrypt-hashed in the database; plain text is never stored.
- Newly registered user has status `PENDING_VERIFICATION`.
- Registration creates an `email_verification_tokens` row (email send deferred to Milestone 2.6).
- `ADMIN` role cannot be self-assigned at registration; attempting it returns `400`.

### Testing Requirements
- Unit test: `UserService.register()` — happy path, duplicate email, password encoding, ADMIN role rejection.
- Integration test: `POST /api/v1/auth/register` via `TestRestTemplate` — success, duplicate, validation failure.

### Explicit Exclusions
- No login, no JWT, no email sending yet.
- No Spring Security filter yet (endpoint is public in this milestone).

### Milestone Dependencies
- Requires: Milestone 2.1

---

## Milestone 2.3 — Login and JWT

### Scope
Implement login: verify credentials, issue a JWT access token. Define the JWT signing key configuration.

**Resolved decisions that govern this milestone:**
- **OD-1 (DECIDED):** Access token lifetime is **10 minutes**.
- **OD-5 (DECIDED):** Access token returned in the response body; client sends it via `Authorization: Bearer` header. Refresh token transport is handled in Milestone 2.5.
- **OD-9 (DECIDED):** Only `ACTIVE` users may log in. `PENDING_VERIFICATION` and `SUSPENDED` users are rejected.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add POST /api/v1/auth/login)
├── service/
│   ├── UserService.java              (add login() method)
│   └── JwtService.java               (generateToken, validateToken, extractClaims)
└── dto/
    ├── LoginRequest.java             (email, password)
    └── LoginResponse.java            (accessToken, tokenType, expiresIn)

src/main/resources/
└── application.yml                   (add jwt.secret and jwt.expiration — 10 minutes)
```

### Dependencies
- Milestone 2.2 complete (User entity with BCrypt hash exists).
- JWT library selected and added to `pom.xml` (not yet decided — resolve before this milestone; common choice: `io.jsonwebtoken:jjwt`).

### Acceptance Criteria
- `POST /api/v1/auth/login` with valid credentials returns `200 OK` with a JWT access token (`expiresIn: 600` seconds).
- Invalid credentials return `401 Unauthorized` with a generic message (never reveals whether the email exists).
- `PENDING_VERIFICATION` and `SUSPENDED` users are rejected at login.
- JWT contains `sub` (userId or email), `role`, and `exp` claims.
- JWT signing key is loaded from an environment variable — never hardcoded.
- `JwtService.validateToken()` correctly rejects expired and tampered tokens.

### Testing Requirements
- Unit test: `JwtService` — token generation, validation, expiry (10-min), tampering detection.
- Unit test: `UserService.login()` — correct credentials, wrong password, non-existent user, unverified user, suspended user.
- Integration test: `POST /api/v1/auth/login` — success, wrong password, unknown email, unverified user.

### Explicit Exclusions
- No Spring Security filter yet.
- Full refresh-token management deferred to Milestone 2.5.

### Milestone Dependencies
- Requires: Milestone 2.2

---

## Milestone 2.4 — Spring Security and RBAC

### Scope
Add the Spring Security filter chain: JWT authentication filter, public endpoint whitelist, and role-based access control. Secure existing and future endpoints by role.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
└── config/
    ├── SecurityConfig.java           (@Configuration, @EnableMethodSecurity)
    └── JwtAuthenticationFilter.java  (OncePerRequestFilter: validate JWT, set SecurityContext)
```

### Dependencies
- Milestone 2.3 complete (`JwtService` exists and validates tokens).

### Acceptance Criteria
- `/actuator/health`, `/swagger-ui.html`, `/v3/api-docs/**`, `/api/v1/auth/**` are publicly accessible without a token.
- Any other endpoint returns `401 Unauthorized` without a valid JWT.
- A valid JWT for an `APPLICANT` cannot access a `RECRUITER`-only endpoint (returns `403 Forbidden`).
- An `ADMIN` can access admin-scoped endpoints.
- Security context is correctly populated from the JWT for each request.

### Testing Requirements
- Integration tests: unauthenticated request to secured endpoint → 401; wrong role → 403; correct role → 200.
- Test that public endpoints remain accessible without a token.

### Explicit Exclusions
- CSRF configuration for the refresh cookie (HttpOnly cookie) is handled in Milestone 2.5 when the refresh cookie is introduced.

### Milestone Dependencies
- Requires: Milestone 2.3

---

## Milestone 2.5 — Refresh-Token Management

### Scope
Implement full refresh-token lifecycle: issuance at login, rotation on use, reuse detection, revocation at logout, and the refresh endpoint.

**Resolved decisions that govern this milestone:**
- **OD-2 (DECIDED):** Refresh-token lifetime is **7 days**.
- **OD-3 (DECIDED):** Rotate on every use. Record `replaced_by_token_id` on the consumed token. If a replaced token is presented again (reuse detection), revoke the entire token family and require re-authentication.
- **OD-4 (DECIDED):** Store hashed token in `app.refresh_tokens`. Never store the raw token.
- **OD-5 (DECIDED):** Deliver refresh token via `HttpOnly Secure` cookie with appropriate `SameSite` policy. Never in `localStorage`. The refresh endpoint must be protected against CSRF.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add POST /api/v1/auth/refresh, POST /api/v1/auth/logout)
├── service/
│   └── RefreshTokenService.java      (issue, rotate, revoke, validate, revokeFamily)
└── dto/
    ├── RefreshResponse.java          (accessToken, tokenType, expiresIn)
```

No request DTO for refresh — the token is read from the `HttpOnly` cookie.

### Dependencies
- Milestone 2.4 complete (Spring Security in place).
- Milestone 2.1 `refresh_tokens` table with `replaced_by_token_id` and `revoked_at` columns exists.

### Acceptance Criteria
- Login issues a refresh token delivered via `HttpOnly Secure` cookie (7-day expiry).
- `POST /api/v1/auth/refresh` with a valid refresh cookie returns a new access token (10-min) and sets a new refresh cookie.
- The old refresh token's `revoked_at` is set and `replaced_by_token_id` points to the new token.
- Presenting an already-replaced refresh token triggers revocation of the entire token family and returns `401 Unauthorized`.
- An expired or revoked refresh token returns `401 Unauthorized`.
- `POST /api/v1/auth/logout` sets `revoked_at` on the current refresh token and clears the cookie.

### Testing Requirements
- Unit test: `RefreshTokenService` — issue, rotate (verify `replaced_by_token_id` set), revoke, expired token rejection, reuse-after-rotation triggers family revocation.
- Integration test: full login → refresh → logout flow; reuse detection flow.

### Explicit Exclusions
- Multi-device logout (revoke all tokens) deferred to Phase 12 admin panel unless decided otherwise.

### Milestone Dependencies
- Requires: Milestone 2.4

---

## Milestone 2.6 — Email Verification

### Scope
Implement the email verification flow: generate and store a verification token at registration, verify endpoint, resend endpoint. Requires a working email provider.

**Resolved decisions that govern this milestone:**
- **OD-6 (DECIDED):** Use SMTP abstraction via environment variables. Dev: Mailpit. No hardcoded provider.
- **OD-9 (DECIDED):** Verification is mandatory before login is permitted. Resending invalidates any prior unused token.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add GET /api/v1/auth/verify-email, POST /api/v1/auth/resend-verification)
├── service/
│   ├── EmailVerificationService.java (createToken, verifyToken, resendToken)
│   └── EmailService.java             (sendVerificationEmail — SMTP abstraction)
└── dto/
    └── ResendVerificationRequest.java (email)
```

### Dependencies
- Milestone 2.2 complete (user registration creates a `PENDING_VERIFICATION` user).
- Milestone 2.1 `email_verification_tokens` table exists.
- SMTP environment variables configured.

### Acceptance Criteria
- Registration triggers creation of a verification token and sends a verification email via the SMTP abstraction.
- `GET /api/v1/auth/verify-email?token={token}` with a valid, unused, unexpired token sets the user status to `ACTIVE`.
- An expired or already-used token returns `400 Bad Request`.
- `POST /api/v1/auth/resend-verification` invalidates any existing unused token for that user, creates a new one, and sends the email.
- Login of an unverified user is rejected (links back to Milestone 2.3 logic).
- Email content contains the verification link; no credentials are logged.

### Testing Requirements
- Unit test: `EmailVerificationService` — token creation, valid verify, expired token, reuse, resend (prior token invalidated).
- Integration test: register → verify flow; resend flow.
- Email sending must be mockable in tests (no real SMTP calls in the test suite).

### Explicit Exclusions
- No HTML email templates required in Phase 2 (plain text acceptable unless decided otherwise).

### Milestone Dependencies
- Requires: Milestone 2.2 (registration), Milestone 2.1 (token tables)

---

## Milestone 2.7 — Password Reset

### Scope
Implement the password-reset flow: request a reset token by email, submit the token with a new password to complete the reset.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add POST /api/v1/auth/forgot-password, POST /api/v1/auth/reset-password)
├── service/
│   └── PasswordResetService.java     (createToken, resetPassword)
└── dto/
    ├── ForgotPasswordRequest.java    (email)
    └── ResetPasswordRequest.java     (token, newPassword)
```

### Dependencies
- Milestone 2.6 complete (email sending infrastructure exists).
- Milestone 2.1 `password_reset_tokens` table exists.

### Acceptance Criteria
- `POST /api/v1/auth/forgot-password` always returns `200 OK` regardless of whether the email exists (prevents user enumeration, per OD-11).
- When the email exists, a password-reset token is created, any existing unused token for that user is invalidated, and the reset email is sent.
- `POST /api/v1/auth/reset-password` with a valid token and valid new password updates the BCrypt hash and marks the token used.
- Expired or already-used tokens return `400 Bad Request`.
- After a successful reset, all existing refresh tokens for that user are revoked.

### Testing Requirements
- Unit test: `PasswordResetService` — create token, valid reset, expired token, reuse, non-existent email (always 200).
- Integration test: forgot-password → reset-password flow.

### Explicit Exclusions
- No ability for authenticated users to change password via a separate endpoint (deferred to a later milestone).

### Milestone Dependencies
- Requires: Milestone 2.6 (email infrastructure), Milestone 2.1 (token table)

---

## Milestone 2.8 — Google OAuth2 Login (Optional)

### Scope
Add Google OAuth2 as an alternative login method.

**Resolved decisions that govern this milestone:**
- **OD-7 (DECIDED):** Implement after Milestones 2.1–2.5 are complete. Safe account linking required. No automatic linking on unverified email claim alone. Same internal user identity and RBAC as password auth.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── config/
│   └── SecurityConfig.java           (add OAuth2 login configuration)
├── service/
│   └── OAuth2UserService.java        (handle Google principal, link or create user)
└── dto/
    └── OAuth2LoginResponse.java      (accessToken, refreshToken, isNewUser)
```

`pom.xml`: add `spring-boot-starter-oauth2-client`.

### Dependencies
- Milestones 2.1–2.5 complete (normal auth, JWT, and refresh token management all working).
- Google OAuth2 client credentials available as environment variables.

### Acceptance Criteria
- `GET /api/v1/auth/oauth2/google` initiates the Google OAuth2 flow.
- On successful Google authentication, a Nakshatra JWT (10-min access + 7-day refresh cookie) is issued.
- If a user with the same email already exists (password-based account), the accounts are linked only after verifying that the Google-provided email claim is confirmed as verified by Google.
- Automatic account linking on an unverified email claim alone is not permitted.
- OAuth2-only users have `password_hash = null` in the database.
- Google client ID and secret are loaded from environment variables only.

### Testing Requirements
- Unit test: `OAuth2UserService` — new user creation, existing user lookup, safe account linking, unverified email rejection.
- Integration test: mock OAuth2 provider flow.

### Explicit Exclusions
- No other OAuth2 providers in Phase 2 (GitHub, LinkedIn, etc.).

### Milestone Dependencies
- Requires: Milestones 2.1–2.5

---

## Milestone 2.9 — Final Security and Integration Testing

### Scope
End-to-end auth flow testing, security audit, and performance baseline. No new features.

**Includes (OD-11 — DECIDED):**
- Bucket4j rate limiting verification: login lockout after 5 failed attempts, lockout released after 15 minutes.
- Verify generic error messages throughout — no email existence disclosure.
- Verify super-admin bootstrap: account created when invoked with no existing admin; no-op when admin already exists.

### Expected Files / Packages

```
src/test/java/com/nakshatra/auth/
└── AuthFlowIntegrationTest.java      (full end-to-end auth scenarios)
```

### Dependencies
- Milestones 2.1–2.7 complete (and 2.8 if in scope).
- Milestone 2.10 (bootstrap and rate limiting) complete.

### Acceptance Criteria
- Full registration → email verification → login → token refresh (rotation, reuse detection) → logout flow passes.
- Full registration → forgot-password → reset-password flow passes.
- Login of unverified user is rejected.
- Login of suspended user is rejected.
- Reuse of a rotated refresh token revokes the token family.
- Rate limiting triggers correctly after 5 failed login attempts.
- All security tests from `testing-checklist.md` pass.
- No secrets or credentials appear in logs during test execution.
- Application starts and responds to health check within an acceptable time.

### Testing Requirements
- See `testing-checklist.md` for the complete list.

### Explicit Exclusions
- No new features. Bug fixes only.

### Milestone Dependencies
- Requires: Milestones 2.1–2.8 (or 2.7 if Milestone 2.8 is deferred), and Milestone 2.10

---

## Milestone 2.10 — Super-Admin Bootstrap and Rate Limiting

### Scope
Implement the super-admin bootstrap command and Bucket4j rate limiting across all sensitive endpoints.

**Resolved decisions that govern this milestone:**
- **OD-10 (DECIDED):** One-time bootstrap command reads initial email and password from environment variables, BCrypt-hashes the password, creates the first `ADMIN` account only if no admin exists, and is a no-op after first use. No public admin registration endpoint. Requires password change after provisioning.
- **OD-11 (DECIDED):** Use Bucket4j (in-memory) for the initial single-instance deployment. Apply rate limits per account and per IP as described in scope.md.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── bootstrap/
│   └── AdminBootstrapRunner.java     (ApplicationRunner; creates first ADMIN if none exists; reads email+password from env vars; no-op after first use)
└── ratelimit/
    ├── RateLimitService.java         (Bucket4j bucket management per key)
    └── RateLimitFilter.java          (or interceptor; applies limits to login, register, reset, resend, refresh endpoints)
```

`pom.xml`: add `com.bucket4j:bucket4j-core`.

### Dependencies
- Milestone 2.3 complete (login endpoint and BCrypt in place).
- Milestone 2.6 complete (email verification resend endpoint in place).
- Milestone 2.7 complete (password reset endpoint in place).

### Acceptance Criteria
- Running the application for the first time (no admin exists): bootstrap creates the `ADMIN` account with BCrypt-hashed password from env vars.
- Running with an admin already present: bootstrap is a no-op (no duplicate admin created, no error thrown).
- Provisioned admin can log in and accesses admin-scoped endpoints.
- Login returns `429 Too Many Requests` (or appropriate lockout response) after 5 consecutive failed attempts within 15 minutes for the same account.
- Lockout is lifted after 15 minutes; successful authentication resets the counter.
- Password reset, email verification resend, and registration endpoints enforce their respective rate limits.
- Token refresh endpoint enforces its rate limit per session and per IP.
- Generic failure messages throughout — never reveal email existence.
- No permanent lockouts.

### Testing Requirements
- Unit test: `RateLimitService` — bucket creation, consumption, exhaustion, refill.
- Integration test: 5 failed logins → lockout; 6th attempt returns lockout response; successful login after lockout period resets counter.
- Integration test: `AdminBootstrapRunner` — first run creates admin; second run is no-op.

### Explicit Exclusions
- No distributed rate limiting (Redis-backed Bucket4j) in this milestone. Add if multi-instance deployment is adopted.
- No public admin registration endpoint at any time.

### Milestone Dependencies
- Requires: Milestones 2.3, 2.6, 2.7 (login, verification resend, and password reset endpoints all exist)
