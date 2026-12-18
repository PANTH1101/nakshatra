# System Architecture

## Overview

Nakshatra is a **modular monolith** — a single deployable Spring Boot application whose codebase is organised into well-bounded domain modules. The monolith approach keeps infrastructure simple (one process, one database, straightforward local development) while the module boundaries enforce enough separation to support extraction into independent services in the future if needed.

## Technology Stack (Phase 1 — Actual Versions)

| Layer | Technology | Version |
|---|---|---|
| Language | Java | 21 |
| Framework | Spring Boot | 3.5.7 |
| Build | Maven | 3.9+ |
| Web | Spring Web MVC | Boot-managed |
| Persistence | Spring Data JPA + Hibernate 6 | Boot-managed |
| Validation | Spring Boot Validation (Jakarta) | Boot-managed |
| Connection pool | HikariCP | Boot-managed |
| Database | PostgreSQL 16 (Neon hosted) | 16 |
| Migrations | Flyway | 11.8.2 |
| API docs | SpringDoc OpenAPI / Swagger UI | 2.8.13 |
| Observability | Spring Boot Actuator | Boot-managed |
| Testing | JUnit 5 + AssertJ + Testcontainers | Boot-managed |
| Local infra | Docker Compose | — |

## Module / Package Structure

```
com.nakshatra/
├── NakshatraApplication.java       # Application entry point
└── common/                         # Shared infrastructure (Phase 1 — implemented)
    ├── config/OpenApiConfig.java
    ├── exception/
    │   ├── GlobalExceptionHandler.java
    │   ├── InvalidRequestException.java
    │   └── ResourceNotFoundException.java
    ├── pagination/PaginationParameters.java
    └── response/
        ├── ApiResponse.java
        └── ApiError.java
```

Planned modules (not yet implemented):

```
com.nakshatra/
├── auth/           # Phase 2 — authentication, JWT, Spring Security
├── job/            # Phase 4 — job listings
├── application/    # Phase 4 — job applications
├── interview/      # Phase 5 — interviews
├── offer/          # Phase 6 — offers
└── ai/             # Phases 7–9 — AI features
```

## Key Design Decisions

### Standard response envelope
All API responses are wrapped in `ApiResponse<T>` with `success`, `message`, `data`, `timestamp`, and an optional `errors` array. This is enforced globally by `GlobalExceptionHandler` and used consistently across all controllers.

### Flyway as schema owner
Hibernate's `ddl-auto` is set to `validate` in every profile. Flyway owns all schema changes. This prevents schema drift and makes migrations explicit and reviewable.

### Two database connection URLs
Neon PostgreSQL requires a direct (non-pooled) connection for DDL operations. `DB_DIRECT_URL` is used by Flyway; `DB_POOL_URL` (via PgBouncer) is used by HikariCP for application queries. This split avoids prepared-statement conflicts on the pooler.

### No application container in Phase 1
Local development runs Spring Boot on the host against Docker Compose infrastructure. A production container image is deferred to Phase 15 when deployment requirements are agreed.

### open-in-view disabled
`spring.jpa.open-in-view=false` prevents the LazyInitializationException footgun and forces all data access into proper transaction boundaries in the service layer.

## Deployment Model

**Development:** Spring Boot on host JVM + Docker Compose (PostgreSQL 16, MinIO).

**Production (current):** Spring Boot JAR deployed to a host/cloud runtime, connecting to Neon PostgreSQL (serverless hosted). No application container yet.

**Production (planned Phase 15):** Containerised application image, production MinIO or S3-compatible object storage, hardened secrets management.

## Planned Future Architectural Additions

| Phase | Addition |
|---|---|
| 2 | Spring Security, JWT, BCrypt — authentication layer added to the monolith |
| 3 | MinIO client integration — file storage for resumes and attachments |
| 7–9 | Spring AI + Gemini, pgvector PostgreSQL extension — AI embedding and inference |
| 13–14 | React + Vite + JavaScript + Custom CSS frontend (separate deployable) |
| 15 | Docker image, production hardening, environment-specific deployment configuration |
