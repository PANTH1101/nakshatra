# Nakshatra

Nakshatra is a Java 21 Spring Boot modular monolith with a React frontend and PostgreSQL-backed authentication.

## Stack

- Java 21, Maven, Spring Boot
- Spring Web, Validation, Data JPA (Hibernate), Actuator
- PostgreSQL, Flyway, Springdoc OpenAPI
- Apache Tika and optional Gemini resume parsing through Spring AI
- Docker Compose with PostgreSQL and MinIO

## Prerequisites

Install Java 21, Maven 3.9+, Node.js 24 LTS (24.15 or later) with npm, and Docker Desktop. Copy the environment template and replace its placeholder values:

```bash
cp .env.example .env
docker compose up -d postgres
```

Compose starts PostgreSQL on localhost:5432. Start the optional MinIO service with `docker compose up -d --build minio`. Its S3 API listens on localhost:9000 and its console on localhost:9001. Both named volumes preserve data across restarts. Keep the Compose file and shared `.env` at the repository root. Use `RESUME_STORAGE_PROVIDER=local` for private local storage in the dev profile. To use MinIO, set `RESUME_STORAGE_PROVIDER=minio`, the API address in `MINIO_ENDPOINT`, application credentials in `MINIO_ACCESS_KEY` and `MINIO_SECRET_KEY`, and the private bucket name in `MINIO_BUCKET`. For disposable local development the application credentials can match `MINIO_ROOT_USER` and `MINIO_ROOT_PASSWORD`. The backend initializes the bucket by default and verifies that it remains private.

## Run locally

Configure the JDBC, mail and OAuth variables in a private, shell-compatible `.env`. Use the pooled JDBC URL for `DB_POOL_URL` and a direct connection for Flyway's `DB_DIRECT_URL`. For local Compose, use the same database name, username and password in both sets of variables. Keep your existing configured file when upgrading.

```bash
set -a
source .env
set +a
mvn -f backend/pom.xml spring-boot:run
```

Alternatively, from the backend directory:

```bash
cd backend
set -a
source ../.env
set +a
mvn spring-boot:run
```

In a second terminal at the repository root, run `(cd frontend && npm ci && npm run dev)`. Vite uses its own environment directory under `frontend/`. Open http://localhost:5173 and use the Vite proxy for /api. Keep the same hostname throughout.

### Email verification over local Wi-Fi

For a phone on the same trusted Wi-Fi, use the Mac's current IPv4 address. On a Mac where Wi-Fi is on `en0`, run `ipconfig getifaddr en0` to find it. The example below uses `192.168.1.215`.

Set these values in the backend's ignored `.env` for a LAN test.

```dotenv
APP_VERIFICATION_BASE_URL=http://192.168.1.215:5173/verify-email
APP_CSRF_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173,http://192.168.1.215:5173
```

Restart the backend using the export commands above so new verification emails use the updated origin. Vite listens on all interfaces and requires port 5173. Keep `VITE_API_BASE_URL` empty. The phone calls `/api` through the same Vite origin, and Vite forwards the requests to Spring Boot on the Mac's port 8080.

On the phone, open http://192.168.1.215:5173/register, register a fresh test account with an inbox you control, then open the new verification email on the phone. Compare the link's host to the Mac's current address without copying or logging its token. Sign in on the same LAN hostname after the verification succeeds. Use a newly issued email if an older link points to an obsolete address.

For localhost-only verification links, set `APP_VERIFICATION_BASE_URL=http://localhost:5173/verify-email` and keep the localhost and loopback entries in the CSRF allowlist. When DHCP assigns a new address, update the LAN value in both variables and restart the backend. Keep the dev ports on a trusted network and leave router port forwarding disabled. MinIO remains on loopback.

## Browser sessions

Deploy the backend and frontend together. Flyway V5 creates the Spring Session JDBC tables in the app schema and adds a per-user session version. Existing users must sign in once after the upgrade. Old bearer tokens and refresh cookies are ignored. The old refresh endpoint is retired.

- Password and Google login issue a fresh host-only `NAKSHATRA_SESSION` cookie with HttpOnly, SameSite=Lax, Path=/ and a seven-day maximum lifetime. Production requires HTTPS. The default dev profile allows local HTTP.
- React loads `GET /api/v1/auth/me` at startup. Each authenticated request checks current roles, account status and session version. Password resets invalidate all previous sessions. Logout invalidates only the current session.
- Serve UI and API under the same origin. Writes require `X-Requested-With: XMLHttpRequest`. Set `APP_CSRF_ALLOWED_ORIGINS` to trusted frontend origins when proxying. Preserve the Origin and Fetch Metadata headers.
- In a regular Safari window, sign in, reload a protected page, fully quit, reopen and visit the protected page. Expect one session cookie and a 200 from /me. Sign out, quit and reopen again. Expect a 401 from /me and the login screen. Never copy cookie values into logs.

## Database migrations

Flyway is enabled on startup and owns schema evolution. `V1__initial_schema.sql` creates only the `app` schema as an infrastructure baseline. Hibernate uses `ddl-auto=validate` and will never generate or update the schema. Add future changes as a new, versioned file in `backend/src/main/resources/db/migration`; do not edit a migration that has already been applied to shared environments.

## Gemini resume parsing

Resume parsing is disabled by default. The manual editor at **My Profile** works independently of Gemini. In an approved environment, set `RESUME_PARSING_PROVIDER=gemini`, `GEMINI_MODEL` and `GEMINI_API_KEY` in the private server environment. Applicants give explicit consent before extraction and confirm selected fields after review. Use fictional resumes for provider testing.

## Build and test

Run from the repository root.

```bash
mvn -f backend/pom.xml clean test
mvn -f backend/pom.xml -DskipTests package
npm --prefix frontend test -- --run
npm --prefix frontend run lint
npm --prefix frontend run build
```

Maven writes the executable JAR under `backend/target/`. The frontend build writes assets under `frontend/dist/`. If you have the separate local benchmark tooling, run its offline observer and scorer suite from the root:

```bash
node --test benchmarks/resume-parsing/observe.test.mjs benchmarks/resume-parsing/score.test.mjs
```

Local reference documentation and benchmark tooling are optional for application builds.

The integration tests use Testcontainers PostgreSQL and verify the application context, Flyway baseline, Hibernate startup validation, database connectivity, `/actuator/health`, global error responses, validation responses, and OpenAPI configuration. Docker must be available for the test container; when it is unavailable, Testcontainers marks these integration tests skipped rather than simulating a database.

## Local endpoints

- Health: `http://localhost:8080/actuator/health`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI document: `http://localhost:8080/v3/api-docs`

## Troubleshooting

- **Configuration placeholder error:** load `.env` in the backend shell and check both JDBC URLs and database credentials.
- **Database connection refused:** run `docker compose up -d`, then confirm `docker compose ps` reports PostgreSQL healthy.
- **Port already allocated:** change `POSTGRES_PORT`, `MINIO_API_PORT`, `MINIO_CONSOLE_PORT`, or `SERVER_PORT`.
- **Tests cannot start PostgreSQL:** start Docker Desktop and rerun `mvn -f backend/pom.xml test`.
