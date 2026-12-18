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
| A9 | Google OAuth2 login is optional and may be added as Milestone 2.8. | CONFIRMED |
| A10 | JWT access-token lifetime — not decided. | OPEN DECISION |
| A11 | Refresh-token lifetime — not decided. | OPEN DECISION |
| A12 | Refresh-token rotation policy (rotate-on-use vs. fixed) — not decided. | OPEN DECISION |
| A13 | Refresh-token storage strategy (DB-persisted hash vs. in-memory vs. Redis) — not decided. | OPEN DECISION |
| A14 | JWT transport mechanism (HttpOnly cookie vs. `Authorization: Bearer` header) — not decided. | OPEN DECISION |
| A15 | Whether unverified users can log in — not decided. | OPEN DECISION |
| A16 | Rate limiting and account lockout policy (thresholds, implementation) — not decided. | OPEN DECISION |
| A17 | Initial super-admin provisioning strategy (seed migration, first-user promotion, or manual DB insert) — not decided. | OPEN DECISION |

---

## Account Status Model

| # | Rule | Status |
|---|---|---|
| S1 | User accounts have a status field. Likely states: `PENDING_VERIFICATION`, `ACTIVE`, `SUSPENDED`, `DEACTIVATED`. | OPEN DECISION |
| S2 | Exact state transition rules (who can suspend, what triggers deactivation, whether deactivation is reversible) — not finalized. | OPEN DECISION |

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
