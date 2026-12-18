---
inclusion: always
---

# Technology Stack

## Implemented (Phase 1)

| Technology | Version | Notes |
|---|---|---|
| Java | 21 | Language level and JVM target |
| Spring Boot | 3.5.7 | Via `spring-boot-starter-parent` |
| Maven | 3.9+ | Build and dependency management |
| Spring Web (MVC) | (Boot-managed) | REST controllers |
| Spring Data JPA | (Boot-managed) | Repository abstraction |
| Hibernate | 6.x (Boot-managed) | ORM; `ddl-auto: validate` |
| Spring Boot Validation | (Boot-managed) | Bean Validation / Jakarta Validation |
| Spring Boot Actuator | (Boot-managed) | `/actuator/health` only exposed |
| PostgreSQL driver | (Boot-managed) | `org.postgresql:postgresql` runtime |
| PostgreSQL (Neon) | 16 | Hosted serverless PostgreSQL; connection via `DB_POOL_URL` (pooled) and `DB_DIRECT_URL` (Flyway direct) |
| Flyway | 11.8.2 | Schema migration; `flyway-core` + `flyway-database-postgresql` |
| HikariCP | (Boot-managed) | Connection pool |
| SpringDoc / Swagger UI | 2.8.13 | `springdoc-openapi-starter-webmvc-ui` |
| Testcontainers | (Boot-managed) | PostgreSQL container for integration tests |
| JUnit 5 | (Boot-managed) | Test framework |
| AssertJ | (Boot-managed) | Assertion library |
| Docker Compose | — | Local infrastructure: PostgreSQL + MinIO (compose.yml) |

## Planned – Phase 2

- Spring Security (not yet in `pom.xml`)
- JWT library (not yet selected or added)
- BCrypt (via Spring Security Crypto)

## Planned – Later Phases

- **pgvector** – PostgreSQL extension for vector embeddings (AI phases)
- **Spring AI / Gemini** – AI integration for resume parsing and job matching
- **MinIO** – Object storage for resumes and attachments (Phase 3; already in `compose.yml` for local dev)
- **React + Vite + JavaScript + Custom CSS** – Frontend (Phases 13–14); no Tailwind CSS

## Key Configuration Notes

- Two datasource URLs are required: `DB_POOL_URL` (application queries via HikariCP) and `DB_DIRECT_URL` (Flyway migrations, bypasses PgBouncer pooler on Neon).
- All secrets (`DB_PASSWORD`, `DB_USERNAME`, `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD`) are supplied via environment variables — never hardcoded.
- Active profile defaults to `dev`. Production sets `SPRING_PROFILES_ACTIVE=prod`.
- Hibernate `ddl-auto: validate` is enforced in all profiles. Flyway owns the schema.
