# Phase 2 — Authentication and User Management

## Overview

Phase 2 adds user identity, authentication, and role-based authorization to the Nakshatra platform. At the end of this phase, users can register, verify their email, log in with JWT tokens, have their session extended with refresh tokens, reset their password, and be authorized by role across all secured API endpoints.

No business features (jobs, applications, interviews, offers) are part of this phase.

## Prerequisites

- Phase 1 complete: Spring Boot application boots, Flyway `V1__initial_schema.sql` applied, `app` schema exists, global error handling and `ApiResponse<T>` envelope in place.
- All 11 open decisions listed below are now resolved (see status below).

## Milestone List

| Milestone | Description |
|---|---|
| 2.1 | Auth architecture and database schema |
| 2.2 | User registration endpoint |
| 2.3 | Login and JWT access-token issuance |
| 2.4 | Spring Security configuration and RBAC |
| 2.5 | Refresh-token management |
| 2.6 | Email verification flow |
| 2.7 | Password reset flow |
| 2.8 | Google OAuth2 login (optional) |
| 2.9 | Final security and integration testing |
| 2.10 | Super-admin bootstrap and rate limiting |

## How to Use These Documents

| Document | Purpose |
|---|---|
| `README.md` (this file) | Overview, milestone list, open decisions |
| `scope.md` | Full feature scope and explicit exclusions |
| `database-design.md` | Planned schema additions (design only — not yet implemented) |
| `implementation-plan.md` | Per-milestone scope, files, criteria, testing requirements |
| `api-specification.md` | REST API contract for all Phase 2 endpoints |
| `testing-checklist.md` | Testing requirements that must pass before Phase 2 is complete |

## Decisions — All Resolved

> **Decisions finalized: 2025-07-25.** All 11 decisions below are **DECIDED**. Do not deviate from these decisions during implementation.

---

### OD-1: JWT Access-Token Lifetime

**Question:** How long should a JWT access token remain valid before the client must use a refresh token?

**Decision: 10 minutes.**

The access token expires 10 minutes after issuance. The frontend must use the refresh token to obtain a new access token before or immediately after expiry.

**Status: DECIDED**

---

### OD-2: Refresh-Token Lifetime

**Question:** How long should a refresh token remain valid before the user must log in again?

**Decision: 7 days.**

Refresh tokens expire 7 days after issuance. Users must re-authenticate after expiry.

**Status: DECIDED**

---

### OD-3: Refresh-Token Rotation Policy

**Question:** Should refresh tokens rotate on every use?

**Decision: Rotate on every use, with reuse detection.**

Every successful refresh operation issues a new refresh token and immediately revokes the old one. If a previously rotated (already-replaced) token is presented again, the entire token family for that session is revoked and the user is forced to re-authenticate. This detects token theft.

**Status: DECIDED**

---

### OD-4: Refresh-Token Storage

**Question:** Where should refresh tokens be stored server-side?

**Decision: PostgreSQL, using the `app.refresh_tokens` table, hashed.**

The raw token is never stored. Only a hash is persisted. The table columns are: `id`, `user_id`, `token_hash`, `expires_at`, `revoked_at`, `created_at`, `replaced_by_token_id`. Redis is not required for this phase.

**Status: DECIDED**

---

### OD-5: JWT Transport Mechanism

**Question:** How should the client send JWT tokens to the server?

**Decision:**
- Access token: returned in the login response body, stored in frontend memory, sent via `Authorization: Bearer` header on each request.
- Refresh token: stored in an `HttpOnly Secure` cookie with an appropriate `SameSite` policy. Never accessible via JavaScript. Never in `localStorage`.

**Status: DECIDED**

---

### OD-6: Email Provider and SMTP Configuration

**Question:** Which email service will send verification and password-reset emails?

**Decision: SMTP abstraction via environment variables. No provider is hardcoded.**

Development environment uses Mailpit. The production provider is TBD and selected via environment variables. The application code depends only on the SMTP abstraction, not on any specific provider.

**Status: DECIDED**

---

### OD-7: Google OAuth2

**Question:** Is Google OAuth2 login in scope for Phase 2?

**Decision: Yes, implement after normal auth (registration/login/JWT/refresh) is complete (Milestone 2.8).**

Google OAuth2 must link to an existing or new Nakshatra user safely. Automatic account linking based solely on an unverified email claim is not permitted. Google-authenticated users share the same internal user identity and RBAC as password-authenticated users.

**Status: DECIDED**

---

### OD-8: Account Status Model

**Question:** What are the exact account status states and their transition rules?

**Decision:**

States: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`.

Transitions:
- Register → `PENDING_VERIFICATION`
- Verify email → `ACTIVE`
- Admin suspend → `SUSPENDED`
- Admin restore → `ACTIVE` (only if email is verified)

Suspended users cannot authenticate. No permanent account deletion. `DEACTIVATED` is removed from scope.

**Status: DECIDED**

---

### OD-9: Can Unverified Users Log In?

**Question:** Should a user with status `PENDING_VERIFICATION` be permitted to log in and receive a JWT?

**Decision: No.**

Registration sends a verification email. Before verification is complete, no access token is issued and no authenticated API access is permitted. Users can request a verification email resend; resending invalidates or supersedes any previous active verification token. Verification links expire after a defined period.

**Status: DECIDED**

---

### OD-10: Initial Super-Admin Provisioning

**Question:** How is the first administrator account created when the platform is first deployed?

**Decision: One-time bootstrap command.**

A bootstrap command reads the initial email and password from environment variables, BCrypt-hashes the password, and creates the first `ADMIN` account only if no admin already exists. There is no public admin registration endpoint. The provisioned admin must change their password after initial login. The bootstrap is disabled (no-op) once an admin account exists.

**Status: DECIDED**

---

### OD-11: Rate Limiting and Account Lockout

**Question:** Should login attempts and other sensitive operations be rate-limited?

**Decision: Yes, using Bucket4j (in-memory) for the initial single-instance deployment.**

Policy:
- Login: 5 failed attempts per account per 15 minutes → 15-minute temporary lockout.
- Password reset, email verification resend, registration: rate-limited per account and per IP.
- Token refresh: rate-limited per session and per IP.
- Failed-attempt counters reset on successful authentication.
- No permanent lockouts.
- Generic authentication failure messages at all times. Never reveal whether an email exists.
- Migrate to distributed rate limiting if multi-instance deployment is adopted.

**Status: DECIDED**
