# Phase 2 — Authentication and User Management

## Overview

Phase 2 adds user identity, authentication, and role-based authorization to the Nakshatra platform. At the end of this phase, users can register, verify their email, log in with JWT tokens, have their session extended with refresh tokens, reset their password, and be authorized by role across all secured API endpoints.

No business features (jobs, applications, interviews, offers) are part of this phase.

## Prerequisites

- Phase 1 complete: Spring Boot application boots, Flyway `V1__initial_schema.sql` applied, `app` schema exists, global error handling and `ApiResponse<T>` envelope in place.
- All 11 open decisions listed below must be resolved before coding begins.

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

## How to Use These Documents

| Document | Purpose |
|---|---|
| `README.md` (this file) | Overview, milestone list, open decisions |
| `scope.md` | Full feature scope and explicit exclusions |
| `database-design.md` | Planned schema additions (design only — not yet implemented) |
| `implementation-plan.md` | Per-milestone scope, files, criteria, testing requirements |
| `api-specification.md` | REST API contract for all Phase 2 endpoints |
| `testing-checklist.md` | Testing requirements that must pass before Phase 2 is complete |

## Open Decisions — MUST Resolve Before Coding Begins

All 11 decisions below are **UNRESOLVED**. Do not make implementation assumptions about any of them.

---

### OD-1: JWT Access-Token Lifetime

**Question:** How long should a JWT access token remain valid before the client must use a refresh token?

**Common choices:** 15 minutes, 1 hour.

**Status: UNRESOLVED** — not decided for Nakshatra.

---

### OD-2: Refresh-Token Lifetime

**Question:** How long should a refresh token remain valid before the user must log in again?

**Common choices:** 7 days, 30 days.

**Status: UNRESOLVED** — not decided for Nakshatra.

---

### OD-3: Refresh-Token Rotation Policy

**Question:** Should refresh tokens rotate on every use (a new token is issued and the old one is immediately revoked), or should a fixed token be reused for its entire lifetime?

**Rotate-on-use** provides better security (token theft is detectable) at the cost of more complexity.

**Status: UNRESOLVED** — not decided for Nakshatra.

---

### OD-4: Refresh-Token Storage

**Question:** Where should refresh tokens be stored server-side?

**Options:**
- Database (PostgreSQL, hashed) — simple, durable, queryable.
- Redis — fast, supports TTL, requires an additional infrastructure dependency.
- Stateless (not stored server-side) — simplest, but cannot revoke individual tokens.

**Status: UNRESOLVED** — not decided for Nakshatra.

---

### OD-5: JWT Transport Mechanism

**Question:** How should the client send JWT tokens to the server?

**Options:**
- `Authorization: Bearer <token>` header — standard for SPAs and mobile clients.
- HttpOnly cookie — protects against XSS; requires CSRF protection.

**Affects:** `SecurityConfig`, frontend integration, CORS configuration.

**Status: UNRESOLVED** — not decided for Nakshatra.

---

### OD-6: Email Provider and SMTP Configuration

**Question:** Which email service will send verification and password-reset emails, and what are the SMTP credentials?

**Examples:** SendGrid, AWS SES, Mailgun, self-hosted SMTP.

**Status: UNRESOLVED** — no provider selected, no credentials available.

---

### OD-7: Google OAuth2 Credentials

**Question:** Is Google OAuth2 login in scope for Phase 2 (Milestone 2.8), and if so, what are the OAuth2 client ID and client secret?

**Status: UNRESOLVED** — feature is optional, credentials not configured.

---

### OD-8: Account Status Model

**Question:** What are the exact account status states and their transition rules?

**Proposed states:** `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`, `DEACTIVATED`.

**Open sub-questions:**
- Who can trigger each transition (system, admin, user)?
- Is deactivation reversible?
- What happens to active sessions on suspension or deactivation?

**Status: UNRESOLVED** — proposed states identified, transition rules not finalized.

---

### OD-9: Can Unverified Users Log In?

**Question:** Should a user with status `PENDING_VERIFICATION` be permitted to log in and receive a JWT?

**Common answer:** No — users must verify their email before receiving access. But the specific behavior for Nakshatra is not confirmed.

**Status: UNRESOLVED** — not confirmed for Nakshatra.

---

### OD-10: Initial Super-Admin Provisioning

**Question:** How is the first administrator account created when the platform is first deployed?

**Options:**
- Flyway seed migration with a known admin account (must not contain real passwords).
- First registered user is automatically promoted to `ADMIN`.
- Manual database insert by a human operator.
- Dedicated bootstrap endpoint that is disabled after first use.

**Status: UNRESOLVED** — not decided for Nakshatra.

---

### OD-11: Rate Limiting and Account Lockout

**Question:** Should login attempts, registration attempts, or token-refresh attempts be rate-limited? Should repeated failed login attempts lock an account?

**Considerations:** Thresholds (e.g. 5 failed attempts), lockout duration, implementation approach (in-process counter vs. Redis vs. Spring Security's built-in support).

**Status: UNRESOLVED** — not decided for Nakshatra.
