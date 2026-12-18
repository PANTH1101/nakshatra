# Nakshatra Backend

Phase 1 foundation for Nakshatra, an AI-powered job recruitment platform. It is a Java 21 Spring Boot modular monolith; no recruitment business features, authentication, or AI integrations are included yet.

## Stack

- Java 21, Maven, Spring Boot
- Spring Web, Validation, Data JPA (Hibernate), Actuator
- PostgreSQL, Flyway, Springdoc OpenAPI
- Docker Compose with PostgreSQL and MinIO

## Prerequisites

Install Java 21, Maven 3.9+, and Docker Desktop. Copy the environment template and replace its placeholder values:

```bash
cp .env.example .env
docker compose up -d
```

The Compose stack provides PostgreSQL at `localhost:5432`, MinIO's S3 API at `localhost:9000`, and its console at `http://localhost:9001`. Its named volumes (`postgres_data` and `minio_data`) preserve data through normal container restarts. Do not run `docker compose down -v` unless you intentionally want to erase local infrastructure data.

## Run locally

Export the same secret values used in `.env`, then run Spring Boot on the host:

```bash
export DB_PASSWORD='your-local-postgres-password'
export MINIO_ROOT_USER='your-minio-user'
export MINIO_ROOT_PASSWORD='your-minio-password'
mvn spring-boot:run
```

The default profile is `dev`. It connects to `jdbc:postgresql://localhost:5432/nakshatra` as user `nakshatra`. Override connection details with `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD`. For production, set `SPRING_PROFILES_ACTIVE=prod` and supply every `DB_*` and `MINIO_*` value; production has no secret defaults.

An application container is deliberately not included in this phase: local Spring Boot with Docker infrastructure keeps the development loop simple. A future deployment phase can add a production image after application deployment requirements are agreed.

## Database migrations

Flyway is enabled on startup and owns schema evolution. `V1__initial_schema.sql` creates only the `app` schema as an infrastructure baseline. Hibernate uses `ddl-auto=validate` and will never generate or update the schema. Add future changes as a new, versioned file in `src/main/resources/db/migration`; do not edit a migration that has already been applied to shared environments.

## Build and test

```bash
mvn compile
mvn test
```

The integration tests use Testcontainers PostgreSQL and verify the application context, Flyway baseline, Hibernate startup validation, database connectivity, `/actuator/health`, global error responses, validation responses, and OpenAPI configuration. Docker must be available for the test container; when it is unavailable, Testcontainers marks these integration tests skipped rather than simulating a database.

## Local endpoints

- Health: `http://localhost:8080/actuator/health`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI document: `http://localhost:8080/v3/api-docs`

## Troubleshooting

- **Configuration placeholder error:** export `DB_PASSWORD`, `MINIO_ROOT_USER`, and `MINIO_ROOT_PASSWORD` before starting locally.
- **Database connection refused:** run `docker compose up -d`, then confirm `docker compose ps` reports PostgreSQL healthy.
- **Port already allocated:** change `POSTGRES_PORT`, `MINIO_API_PORT`, `MINIO_CONSOLE_PORT`, or `SERVER_PORT`.
- **Tests cannot start PostgreSQL:** start Docker Desktop and rerun `mvn test`.
