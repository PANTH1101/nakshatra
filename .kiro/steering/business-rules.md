---
inclusion: manual
---

# Business Rules

This file records finalized and open business rules for Nakshatra. Each rule is marked **CONFIRMED** (agreed and locked) or **OPEN DECISION** (not yet resolved — do not implement assumptions).

---

## Authentication Rules

| # | Rule | Status |
|---|---|---|
| A1 | Three roles exist: `APPLICANT`, `RECRUITER`, `ADMIN`. | CONFIRMED |
| A2 | Every user account has exactly one role assigned at registration. | CONFIRMED |
| A3 | Role changes after registration require admin action. | CONFIRMED |
| A4 | Passwords are hashed with BCrypt before storage. Plain-text passwords are never persisted or logged. | CONFIRMED |
| A5 | Authentication uses JWT access tokens. | CONFIRMED |
| A6 | A refresh-token mechanism is implemented to extend sessions without re-login. | CONFIRMED |
| A7 | Email verification is required as part of registration flow. | CONFIRMED |
| A8 | Password reset is delivered via a time-limited token sent to the registered email address. | CONFIRMED |
| A9 | Google OAuth2 login is optional and is implemented as Milestone 2.8, after Milestones 2.1–2.5 are complete. | CONFIRMED |
| A10 | JWT access-token lifetime is **10 minutes**. The frontend must use the refresh token to obtain a new access token before or after expiry. | CONFIRMED (OD-1) |
| A11 | Refresh-token lifetime is **7 days**. Users must re-authenticate after expiry. | CONFIRMED (OD-2) |
| A12 | Refresh tokens rotate on every successful use. Each refresh operation revokes the old token and issues a new one. | CONFIRMED (OD-3) |
| A13 | Reuse detection: if a previously rotated (already-replaced) refresh token is presented, the entire token family (all tokens sharing the same rotation chain) is revoked and the user must re-authenticate. | CONFIRMED (OD-3) |
| A14 | Refresh tokens are stored in PostgreSQL (`app.refresh_tokens`) as hashes. The raw token value is never persisted. Redis is not required. | CONFIRMED (OD-4) |
| A15 | Access token transport: returned in the login/refresh response body; held in frontend memory only; sent via `Authorization: Bearer` header on each authenticated request. Never stored in `localStorage`. | CONFIRMED (OD-5) |
| A16 | Refresh token transport: delivered as an `HttpOnly Secure` cookie with `SameSite=Strict` (or `Lax` if cross-site refresh is needed — to be confirmed during implementation). Cookie path scoped to `/api/v1/auth/refresh`. Never accessible via JavaScript. | CONFIRMED (OD-5) |
| A17 | CSRF protection: the refresh cookie uses `SameSite=Strict` (or `Lax`), which mitigates standard CSRF attacks without a separate CSRF token. Neither access nor refresh tokens are ever stored in `localStorage`. | CONFIRMED (OD-5) |

---

## Account Lifecycle Rules

| # | Rule | Status |
|---|---|---|
| S1 | User accounts have three status values: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`. `DEACTIVATED` is not in scope. | CONFIRMED (OD-8) |
| S2 | Account status is separate from role. A user has both a status and a role independently. | CONFIRMED (OD-8) |
| S3 | Status transitions: Register → `PENDING_VERIFICATION`; verify email → `ACTIVE`; admin suspend → `SUSPENDED`; admin restore → `ACTIVE` (only if email is already verified). | CONFIRMED (OD-8) |
| S4 | Suspended users cannot authenticate. All existing sessions and refresh tokens are revoked immediately when an account is suspended. | CONFIRMED (OD-8) |
| S5 | No permanent account deletion. Soft-delete consideration is deferred beyond Phase 2. | CONFIRMED (OD-8) |
| S6 | Unverified users (`PENDING_VERIFICATION`) cannot log in. No access token is issued until the account reaches `ACTIVE` status. Login attempts by unverified users return a generic "Account not yet verified" message. | CONFIRMED (OD-9) |
| S7 | Verification tokens expire 24 hours after issuance. | CONFIRMED (OD-9) |
| S8 | Resending a verification email invalidates all previous active (unused, unexpired) verification tokens for that user before the new token is created. Only one active token per user at a time. | CONFIRMED (OD-9) |

---

## Token Rules

| # | Rule | Status |
|---|---|---|
| T1 | Raw token values (refresh tokens, verification tokens, password-reset tokens) are never stored in the database. Only their hashes (BCrypt or SHA-256) are persisted. | CONFIRMED |
| T2 | Access tokens (JWTs) are never stored server-side. They are stateless and validated by signature and expiry only. | CONFIRMED |
| T3 | Refresh-token rotation is atomic: issuing the new token and revoking the old token occur within a single `@Transactional` service method. | CONFIRMED (OD-3) |
| T4 | Logout revokes the current refresh token and clears the refresh cookie. | CONFIRMED |
| T5 | A successful password reset revokes all active refresh tokens for that user. | CONFIRMED |
| T6 | Password-reset tokens expire 1 hour after issuance. | CONFIRMED |
| T7 | A new password-reset request invalidates any existing unused token for that user before creating the new one. | CONFIRMED |

---

## Rate Limiting Rules

| # | Rule | Status |
|---|---|---|
| RL1 | Rate limiting is implemented with Bucket4j (in-memory, `ConcurrentHashMap`-backed) for the initial single-instance deployment. | CONFIRMED (OD-11) |
| RL2 | Login: 5 failed attempts per account (tracked by email) per 15 minutes → 15-minute temporary lockout. Failed-attempt counter resets on successful authentication. | CONFIRMED (OD-11) |
| RL3 | Registration: 10 attempts per IP per hour. | CONFIRMED (OD-11) |
| RL4 | Password reset request: 3 per account per hour. | CONFIRMED (OD-11) |
| RL5 | Email verification resend: 3 per account per hour. | CONFIRMED (OD-11) |
| RL6 | Token refresh: 20 per session per hour. | CONFIRMED (OD-11) |
| RL7 | No permanent lockouts. All lockouts are temporary. | CONFIRMED (OD-11) |
| RL8 | All authentication failure responses use generic messages. Never reveal whether an email address is registered, whether an account is locked, or whether credentials are wrong. | CONFIRMED (OD-11) |
| RL9 | Rate-limit state is stored in-memory (single-instance compatible). Migration to Bucket4j+Redis or equivalent is required before horizontal multi-instance deployment. | CONFIRMED (OD-11) |

---

## Admin Rules

| # | Rule | Status |
|---|---|---|
| AD1 | Admins can view and manage all user accounts. | CONFIRMED |
| AD2 | Admins can suspend or restore user accounts. | CONFIRMED |
| AD3 | Exact admin capabilities beyond user management (platform configuration, audit logs, etc.) — not finalized. | OPEN DECISION |
| AD4 | The initial `ADMIN` account is created by a one-time bootstrap command (Spring `ApplicationRunner` or `CommandLineRunner`) controlled by `BOOTSTRAP_ADMIN_ENABLED=true` environment variable (or a dedicated Spring profile such as "bootstrap"). | CONFIRMED (OD-10) |
| AD5 | The bootstrap reads `BOOTSTRAP_ADMIN_EMAIL` and `BOOTSTRAP_ADMIN_PASSWORD` from environment variables. The password is BCrypt-hashed before storage. | CONFIRMED (OD-10) |
| AD6 | The bootstrap creates the `ADMIN` account only if zero admins exist in the database. If an admin already exists, the bootstrap is a strict no-op — no error, no duplicate creation. | CONFIRMED (OD-10) |
| AD7 | The bootstrap logs a `WARN`-level message (never `DEBUG` or `INFO`) that it ran, including the admin email address. The password is never logged at any level. | CONFIRMED (OD-10) |
| AD8 | There is no public HTTP endpoint for admin account creation at any time. | CONFIRMED (OD-10) |
| AD9 | `BOOTSTRAP_ADMIN_ENABLED` must be `false` or absent in normal production startup. Bootstrap is a one-time provisioning action. | CONFIRMED (OD-10) |

---

## Email Rules

| # | Rule | Status |
|---|---|---|
| E1 | The email service is backed by a `JavaMailSender`-based `EmailService` interface abstraction. No provider is hardcoded. | CONFIRMED (OD-6) |
| E2 | SMTP configuration is supplied entirely via environment variables: `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`. | CONFIRMED (OD-6) |
| E3 | The development environment uses Mailpit as the local SMTP trap. The production provider is TBD and selected via environment variables. | CONFIRMED (OD-6) |

---

## Job Application Lifecycle

| # | Rule | Status |
|---|---|---|
| J1 | Applicants can apply to job listings. | CONFIRMED |
| J2 | An application has a lifecycle with multiple states (e.g. SUBMITTED → UNDER_REVIEW → INTERVIEW → OFFER → HIRED / REJECTED). Exact states and transition rules — not finalized. | OPEN DECISION |
| J3 | An applicant may not apply to the same job listing more than once while an active application exists. | CONFIRMED |
| J4 | Recruiter can move an application through states. | CONFIRMED |
| J5 | Whether applicants can withdraw an application and what that does to the state machine — not decided. | OPEN DECISION |

---

## Interview Rules

| # | Rule | Status |
|---|---|---|
| I1 | Interviews are scheduled by recruiters against an application. | CONFIRMED |
| I2 | Exact interview types (phone screen, technical, panel, etc.) and their constraints — not finalized. | OPEN DECISION |
| I3 | Whether an applicant can reschedule or cancel an interview — not decided. | OPEN DECISION |

---

## Offer Rules

| # | Rule | Status |
|---|---|---|
| O1 | An offer is created by a recruiter for a specific applicant and job. | CONFIRMED |
| O2 | An applicant can accept or reject an offer. | CONFIRMED |
| O3 | Offer expiry policy and what happens to the application state on expiry — not decided. | OPEN DECISION |
| O4 | Whether more than one offer can be extended to the same applicant for the same job — not decided. | OPEN DECISION |

---

## Recruiter Rules

| # | Rule | Status |
|---|---|---|
| R1 | Recruiters can create, edit, and close job listings. | CONFIRMED |
| R2 | Whether a recruiter can only manage their own listings or any listing within their organization — not decided. | OPEN DECISION |
| R3 | Multi-tenancy / organization model — not planned for Phase 2; scope not finalized. | OPEN DECISION |

---

## Non-Functional Rules

| # | Rule | Status |
|---|---|---|
| NF1 | No secrets or credentials in source code or committed configuration files. All secrets via environment variables. | CONFIRMED |
| NF2 | Flyway migration files that have been applied to shared environments must never be modified. | CONFIRMED |
| NF3 | Hibernate `ddl-auto: validate` must remain in all profiles. Hibernate must never own the schema. | CONFIRMED |
| NF4 | The `app` PostgreSQL schema is the target schema for all application tables. | CONFIRMED |
