# Business Requirements

## Platform Purpose and Goals

Nakshatra is an AI-powered job recruitment platform that streamlines the full hiring lifecycle — from job posting through application, interview, offer, and hire — for three user roles: applicants, recruiters, and administrators.

Primary goals:
- Give applicants a single place to discover jobs, apply, track progress, and prepare for interviews.
- Give recruiters efficient tools to post jobs, manage application pipelines, schedule interviews, and extend offers.
- Give administrators oversight of users, roles, and platform health.
- Augment recruiter and applicant workflows with AI features (resume parsing, job matching, interview preparation) in later phases.

## User Roles and Responsibilities

### Applicant
- Register and manage a personal account.
- Upload and manage a resume.
- Browse and search job listings.
- Submit job applications and track their status.
- Receive interview invitations and respond.
- Receive and respond to job offers.
- Use AI-assisted interview preparation (Phase 9).

### Recruiter
- Register and manage a recruiter account.
- Create, edit, and close job listings.
- Review incoming applications.
- Move applications through the hiring pipeline.
- Schedule interviews.
- Create and send job offers.
- Access analytics on their recruitment activity (Phase 10).

### Administrator
- View and manage all user accounts (applicants and recruiters).
- Assign or change user roles.
- Suspend or deactivate accounts.
- Access platform-wide reporting and audit information (Phase 12).
- Configure platform-level settings (scope not yet finalized).

## Core Functional Requirements by Phase

| Phase | Scope | Status |
|---|---|---|
| 1 | Backend foundation: app skeleton, DB schema baseline, global error handling, pagination, Actuator, Swagger | Completed |
| 2 | Authentication and user management: registration, login, JWT, Spring Security, RBAC, email verification, password reset, optional OAuth2 | Planned |
| 3 | File storage: resume upload and management via MinIO | Planned |
| 4 | Job listings and applications: CRUD for jobs, application submission and lifecycle | Planned |
| 5 | Interview management: scheduling, types, status | Planned |
| 6 | Offer management: creation, acceptance, rejection | Planned |
| 7 | AI resume parsing (Gemini / Spring AI) | Planned |
| 8 | AI job matching and scoring (pgvector embeddings) | Planned |
| 9 | AI interview preparation assistant (RAG) | Planned |
| 10 | Recruiter analytics and reporting | Planned |
| 11 | Notifications and messaging | Planned |
| 12 | Admin panel | Planned |
| 13 | Frontend — core UI (React + Vite + JS + Custom CSS) | Planned |
| 14 | Frontend — AI features UI | Planned |
| 15 | Production hardening and deployment | Planned |

## Non-Functional Requirements

### Security
- All secrets (database credentials, API keys, JWT signing keys) must be supplied via environment variables — never hardcoded.
- Passwords are hashed with BCrypt before persistence.
- Tokens (JWT, refresh, verification, reset) are stored as hashes — raw values are never persisted.
- All API endpoints must be explicitly secured or permitted when Spring Security is added.
- Input validation at every controller boundary.

### Performance
- Pagination is enforced on all list endpoints (default 20 items, maximum 100).
- Read-only transactions are used for query-only service methods.
- HikariCP manages the database connection pool; Flyway uses a direct (non-pooled) connection for migrations on Neon.

### Scalability
- The modular monolith architecture supports future extraction of high-load modules into separate services.
- pgvector and Spring AI are planned for AI phases to support embedding-based similarity search at scale.

### Observability
- Spring Boot Actuator exposes `/actuator/health` (Phase 1). Additional endpoints may be added in later phases.
- Structured logging with SLF4J; log level `DEBUG` in dev, `INFO`/`WARN` in production.

### Data Integrity
- Flyway is the sole owner of the database schema.
- Hibernate `ddl-auto: validate` guarantees that entity mappings match the Flyway-managed schema on every startup.
- Applied Flyway migrations are immutable.

## Confirmed Business Rules

See `.kiro/steering/business-rules.md` for the full list of CONFIRMED and OPEN DECISION rules.

Summary of confirmed rules:
- Three roles: `APPLICANT`, `RECRUITER`, `ADMIN`.
- Passwords hashed with BCrypt; plain text never stored or logged.
- JWT access tokens for authentication; refresh-token mechanism for session extension.
- Email verification required as part of registration.
- Password reset via time-limited emailed token.
- An applicant may not hold more than one active application per job listing.
- Recruiters can create, edit, and close job listings.
- Admins can view, suspend, and deactivate user accounts.

## Open Decisions

The following decisions are not yet finalized and must be resolved before the relevant implementation milestone begins:

1. JWT access-token lifetime.
2. Refresh-token lifetime.
3. Refresh-token rotation policy.
4. Refresh-token storage mechanism (DB, Redis, in-memory).
5. JWT transport (HttpOnly cookie vs. `Authorization: Bearer` header).
6. Email provider and SMTP configuration.
7. Google OAuth2 client credentials and whether the feature is in scope for Phase 2.
8. Account status model — exact states and transition rules.
9. Whether unverified users can log in.
10. Initial super-admin provisioning strategy.
11. Rate limiting and account lockout policy.
12. Exact job application state machine (states and transitions).
13. Interview types and rescheduling rules.
14. Offer expiry and multiple-offer rules.
15. Recruiter scope — single listing ownership vs. organization-level access.
