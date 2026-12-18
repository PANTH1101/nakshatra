---
inclusion: manual
---

# Business Rules

This file records finalized and open business rules for Nakshatra. Each rule is marked **CONFIRMED** (agreed and locked) or **OPEN DECISION** (not yet resolved — do not implement assumptions).

---

## Authentication and Authorization

| # | Rule | Status |
|---|---|---|
| A1 | Three roles exist: `APPLICANT`, `RECRUITER`, `ADMIN`. | CONFIRMED |
| A2 | Every user account has exactly one role assigned at registration. | CONFIRMED |
| A3 | Role changes after registration require admin action. | CONFIRMED |
| A4 | Passwords are hashed with BCrypt before storage. Plain-text passwords are never persisted or logged. | CONFIRMED |
| A5 | Authentication uses JWT access tokens. | CONFIRMED |
| A6 | A refresh-token mechanism will be implemented to extend sessions without re-login. | CONFIRMED |
| A7 | Email verification is required as part of registration flow. | CONFIRMED |
| A8 | Password reset is delivered via a time-limited token sent to the registered email address. | CONFIRMED |
| A9 | Google OAuth2 login is in scope, implemented as Milestone 2.8 after normal auth (registration, login, JWT, refresh) is complete. | CONFIRMED |
| A10 | JWT access-token lifetime is **10 minutes**. | CONFIRMED |
| A11 | Refresh-token lifetime is **7 days**. Users must re-authenticate after expiry. | CONFIRMED |
| A12 | Refresh tokens rotate on every use. Each successful refresh revokes the old token and issues a new one. The old token records `replaced_by_token_id` pointing to the new token. | CONFIRMED |
| A13 | Reuse detection is enabled. If a token that has already been replaced is presented, the entire token family (session) is revoked immediately and the user must re-authenticate. | CONFIRMED |
| A14 | Refresh tokens are stored in PostgreSQL (`app.refresh_tokens`) as hashes. The raw token is never persisted. Columns: `id`, `user_id`, `token_hash`, `expires_at`, `revoked_at`, `created_at`, `replaced_by_token_id`. | CONFIRMED |
| A15 | JWT transport: access token is returned in the response body, stored in frontend memory, and sent via `Authorization: Bearer` header. Refresh token is delivered via an `HttpOnly Secure` cookie with `SameSite` policy. Neither token is ever stored in `localStorage`. | CONFIRMED |
| A16 | Unverified users (`PENDING_VERIFICATION`) cannot log in. No access token is issued before email verification is complete. | CONFIRMED |
| A17 | Rate limiting uses Bucket4j (in-memory) for the initial single-instance deployment. Login: 5 failed attempts per account per 15 minutes triggers a 15-minute temporary lockout. Password reset, email verification resend, and registration are rate-limited per account and per IP. Token refresh is rate-limited per session and per IP. Failed-attempt counters reset on successful authentication. No permanent lockouts. Generic failure messages at all times — never reveal whether an email exists. | CONFIRMED |
| A18 | Super-admin provisioning uses a one-time bootstrap command. The command reads initial email and password from environment variables, BCrypt-hashes the password, and creates the first `ADMIN` account only if no admin exists. The bootstrap is a no-op after first use. No public admin registration endpoint. The provisioned admin must change their password after initial login. | CONFIRMED |
| A19 | Google OAuth2 account linking requires that the Google-provided email claim is confirmed as verified by Google. Automatic linking based solely on an unverified email claim is not permitted. Google-authenticated users share the same internal user identity and RBAC as password-authenticated users. | CONFIRMED |
| A20 | Email provider is an SMTP abstraction configured via environment variables. No provider is hardcoded. Development uses Mailpit. Production provider is TBD and selected via environment variables. | CONFIRMED |

---

## Account Status Model

| # | Rule | Status |
|---|---|---|
| S1 | User accounts have three status states: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`. `DEACTIVATED` is not in scope for Phase 2. | CONFIRMED |
| S2 | Status transitions: Register → `PENDING_VERIFICATION`; verify email → `ACTIVE`; admin suspend → `SUSPENDED`; admin restore → `ACTIVE` (only if email is already verified). | CONFIRMED |
| S3 | Suspended users cannot authenticate under any circumstances. | CONFIRMED |
| S4 | No permanent account deletion. | CONFIRMED |
| S5 | Account status is separate from user role. | CONFIRMED |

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

## Admin Rules

| # | Rule | Status |
|---|---|---|
| AD1 | Admins can view and manage all user accounts. | CONFIRMED |
| AD2 | Admins can suspend or deactivate accounts. | CONFIRMED |
| AD3 | Exact admin capabilities beyond user management (platform configuration, audit logs, etc.) — not finalized. | OPEN DECISION |

---

## Non-Functional Rules

| # | Rule | Status |
|---|---|---|
| NF1 | No secrets or credentials in source code or committed configuration files. All secrets via environment variables. | CONFIRMED |
| NF2 | Flyway migration files that have been applied to shared environments must never be modified. | CONFIRMED |
| NF3 | Hibernate `ddl-auto: validate` must remain in all profiles. Hibernate must never own the schema. | CONFIRMED |
| NF4 | The `app` PostgreSQL schema is the target schema for all application tables. | CONFIRMED |
