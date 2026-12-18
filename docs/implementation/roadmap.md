# Implementation Roadmap

## Phase 1 — Backend Foundation

**Status: COMPLETED**

**Scope:** Establish the Spring Boot application skeleton with all shared infrastructure needed for future phases. No business features, authentication, or AI.

**Key Deliverables:**
- `com.nakshatra.common` package: `ApiResponse<T>` envelope, `ApiError`, `GlobalExceptionHandler`, `ResourceNotFoundException`, `InvalidRequestException`, `PaginationParameters`, `OpenApiConfig`
- Flyway migration baseline: `V1__initial_schema.sql` creates the `app` schema
- Spring Boot Actuator: `/actuator/health` endpoint
- SpringDoc / Swagger UI: `/swagger-ui.html` and `/v3/api-docs`
- Application profiles: `dev`, `prod`, `test`
- Testcontainers integration test suite: context load, Flyway migration, health endpoint, validation responses, OpenAPI configuration
- Docker Compose: local PostgreSQL 16 and MinIO infrastructure
- `README.md` with local setup and troubleshooting instructions

**Dependencies:** None.

---

## Phase 2 — Authentication and User Management

**Status: PLANNED**

**Scope:** Add user identity, authentication, and role-based authorization to the platform.

**Key Deliverables:**
- `app.users`, `app.refresh_tokens`, `app.email_verification_tokens`, `app.password_reset_tokens` tables (Flyway `V2__auth_schema.sql`)
- `User` entity, `Role` enum (`APPLICANT`, `RECRUITER`, `ADMIN`), `UserStatus` enum
- Registration endpoint with BCrypt password hashing
- Login endpoint with JWT access-token issuance
- Spring Security configuration with JWT filter and role-based access control
- Refresh-token rotation and revocation
- Email verification flow
- Password reset flow
- Optional: Google OAuth2 login (Milestone 2.8)

**Dependencies:** Phase 1 complete.

**Open Decisions to Resolve First:** See `docs/implementation/phase-2/README.md`.

---

## Phase 3 — File Storage and Resume Management

**Status: PLANNED**

**Scope:** Allow applicants to upload, store, and manage resume files.

**Key Deliverables:**
- MinIO client integration (Spring Boot auto-configuration or MinIO Java SDK)
- Resume upload and download endpoints
- File metadata table in `app` schema
- File size and type validation
- Secure pre-signed URL generation for downloads

**Dependencies:** Phase 2 (authenticated user required for file ownership).

---

## Phase 4 — Job Listings and Applications

**Status: PLANNED**

**Scope:** Recruiters can post job listings; applicants can browse and apply.

**Key Deliverables:**
- `app.jobs` table and `Job` entity; recruiter CRUD endpoints
- `app.job_applications` table and `JobApplication` entity
- Application submission endpoint (applicant)
- Application status lifecycle (states and transitions — OPEN DECISION)
- Paginated job search and listing endpoints

**Dependencies:** Phase 2 (role-based access), Phase 3 (resume attachment to application).

---

## Phase 5 — Interview Management

**Status: PLANNED**

**Scope:** Recruiters can schedule interviews against active applications.

**Key Deliverables:**
- `app.interviews` table and `Interview` entity
- Interview scheduling endpoints (recruiter)
- Interview status management
- Applicant view of scheduled interviews

**Dependencies:** Phase 4 (application must exist before interview can be scheduled).

---

## Phase 6 — Offer Management

**Status: PLANNED**

**Scope:** Recruiters can extend offers; applicants can accept or reject.

**Key Deliverables:**
- `app.offers` table and `Offer` entity
- Offer creation endpoint (recruiter)
- Offer acceptance and rejection endpoints (applicant)
- Offer expiry handling (OPEN DECISION)

**Dependencies:** Phase 5 (offer typically follows successful interview).

---

## Phase 7 — AI Resume Parsing

**Status: PLANNED**

**Scope:** Use Gemini / Spring AI to extract structured data from uploaded resumes.

**Key Deliverables:**
- Spring AI dependency and Gemini API integration
- Resume parsing service: extract skills, experience, education
- Storage of parsed resume data
- API endpoint to trigger or retrieve parsed resume data

**Dependencies:** Phase 3 (resume files must be in storage), Phase 2 (authenticated applicant).

---

## Phase 8 — AI Job Matching and Scoring

**Status: PLANNED**

**Scope:** Generate embeddings for resumes and job descriptions; score applicant-job fit using pgvector similarity search.

**Key Deliverables:**
- pgvector PostgreSQL extension enabled
- Embedding generation for resumes and job descriptions
- Vector similarity search for job matching
- Match score storage and retrieval endpoints

**Dependencies:** Phase 7 (parsed resume data), Phase 4 (job listings exist).

---

## Phase 9 — AI Interview Preparation

**Status: PLANNED**

**Scope:** Provide applicants with AI-generated interview preparation guidance using RAG over job description and resume data.

**Key Deliverables:**
- RAG pipeline: retrieve relevant context (job description, resume), generate preparation advice via Gemini
- Interview preparation endpoint for applicants
- Suggested questions and tips based on job and candidate profile

**Dependencies:** Phase 7 (parsed resume), Phase 8 (job matching context), Phase 5 (interview scheduled).

---

## Phase 10 — Recruiter Analytics and Reporting

**Status: PLANNED**

**Scope:** Provide recruiters with actionable analytics on their job listings and application pipelines.

**Key Deliverables:**
- Application funnel metrics per job listing
- Time-to-hire reporting
- Recruiter dashboard data endpoints

**Dependencies:** Phases 4–6 (application, interview, offer data).

---

## Phase 11 — Notifications and Messaging

**Status: PLANNED**

**Scope:** Notify applicants and recruiters of key events (application received, interview scheduled, offer extended, etc.).

**Key Deliverables:**
- Notification model and delivery mechanism (email and/or in-app)
- Event-driven notification triggers for key lifecycle events
- Notification history endpoint

**Dependencies:** Phase 2 (email infrastructure), Phases 4–6 (events to notify about).

---

## Phase 12 — Admin Panel

**Status: PLANNED**

**Scope:** Give administrators operational visibility and control over the platform.

**Key Deliverables:**
- User management endpoints (list, view, suspend, deactivate, role change)
- Platform-wide metrics and audit log
- Admin-only secured endpoints via Spring Security RBAC

**Dependencies:** Phase 2 (ADMIN role and Spring Security).

---

## Phase 13 — Frontend — Core UI

**Status: PLANNED**

**Scope:** Build the primary user interface for applicants, recruiters, and administrators.

**Key Deliverables:**
- React + Vite + JavaScript project (no TypeScript, no Tailwind CSS — custom CSS only)
- Authentication flows: register, login, email verification, password reset
- Applicant views: job search, application submission, application tracking
- Recruiter views: job listing management, application pipeline, interview scheduling
- Admin views: user management

**Dependencies:** Phases 2–6 (all backend APIs for core features).

---

## Phase 14 — Frontend — AI Features UI

**Status: PLANNED**

**Scope:** Expose AI-powered features in the frontend.

**Key Deliverables:**
- Resume upload with parsing status display
- Job match score display
- AI interview preparation interface

**Dependencies:** Phase 13 (core frontend), Phases 7–9 (AI backend APIs).

---

## Phase 15 — Production Hardening and Deployment

**Status: PLANNED**

**Scope:** Prepare the platform for production use.

**Key Deliverables:**
- Docker image for the Spring Boot application
- Production environment configuration (secrets management, logging, monitoring)
- Database backup and migration runbook
- Performance baseline and load testing
- Security audit and penetration testing checklist
- CI/CD pipeline configuration
- Final README and operations documentation

**Dependencies:** All previous phases complete (or MVP subset agreed).
