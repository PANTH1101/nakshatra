---
inclusion: fileMatch
fileMatchPattern: "src/**"
---

# Architecture

## Pattern: Modular Monolith

Nakshatra is a single deployable Spring Boot application organised into domain modules under `com.nakshatra`. Each module owns its controllers, services, repositories, entities, and DTOs. There is no inter-module repository dependency — modules communicate through service interfaces only.

This approach keeps deployment simple (one JAR, one database) while maintaining code boundaries that could later support extraction into separate services if needed.

## Layer Responsibilities

```
HTTP Request
    │
    ▼
Controller (@RestController)
    │  Validates input (Bean Validation on @RequestBody).
    │  Translates HTTP concerns to service calls.
    │  Returns ApiResponse<T> envelope via ResponseEntity.
    │  No business logic here.
    ▼
Service (@Service)
    │  Owns all business logic and transaction boundaries.
    │  Annotated with @Transactional where needed.
    │  Calls one or more repositories.
    │  Throws domain exceptions (ResourceNotFoundException, InvalidRequestException).
    │  Maps entities ↔ DTOs.
    ▼
Repository (extends JpaRepository / CrudRepository)
    │  Spring Data JPA interface — no implementation needed for standard operations.
    │  Custom queries via @Query or derived method names.
    │  Never called directly from controllers.
    ▼
Entity (@Entity)
    │  Maps directly to a database table in the `app` schema.
    │  Annotated with @Table(schema = "app").
    │  No business logic.
    ▼
Database (PostgreSQL via Flyway-managed schema)
```

## DTO Pattern

- **Request DTOs**: plain Java records (or classes) annotated with Bean Validation constraints. Received by controllers as `@RequestBody`. Named `<Action>Request` (e.g. `RegisterRequest`).
- **Response DTOs**: plain Java records. Returned from service methods and wrapped in `ApiResponse<T>`. Named `<Action>Response` (e.g. `LoginResponse`).
- Entities are never serialised directly into HTTP responses.

## Standard Response Envelope

Every API response uses `ApiResponse<T>`:
```json
{
  "success": true,
  "message": "...",
  "data": { ... },
  "timestamp": "2025-01-01T00:00:00Z"
}
```
Failures include an `errors` array of `ApiError { field, message }`. The `GlobalExceptionHandler` (@RestControllerAdvice) handles all unhandled exceptions and maps them to appropriate HTTP status codes with this envelope.

## Transaction Boundaries

- Transactions are owned by the **service layer** using `@Transactional`.
- Controllers are never `@Transactional`.
- Repositories participate in the calling service's transaction.
- `spring.jpa.open-in-view` is `false` — no lazy loading outside a transaction.

## Database Schema Ownership

- **Flyway is the sole source of truth** for the database schema.
- Hibernate uses `ddl-auto: validate` and will only validate that the schema matches entities. It never creates, alters, or drops tables.
- All schema changes must be delivered as a new versioned Flyway migration file: `V{n}__{description}.sql`.
- Applied migration files must never be edited.
- The `app` schema (created in `V1__initial_schema.sql`) is the schema for all application tables. Entities must specify `@Table(schema = "app")`.

## Module Boundaries

| Module | Responsibility |
|---|---|
| `common` | Shared infrastructure: response envelope, exceptions, pagination, config |
| `auth` (Phase 2) | User identity, authentication, JWT, Spring Security |
| `job` (Phase 4) | Job listing CRUD, search |
| `application` (Phase 4) | Job application lifecycle |
| `interview` (Phase 5) | Interview scheduling and management |
| `offer` (Phase 6) | Offer creation and acceptance |
| `ai.*` (Phases 7–9) | AI features: parsing, matching, interview prep |

Cross-module rules:
- A module's service may call another module's service.
- A module must not inject another module's repository.
- `common` classes may be used by any module.

---

## Authentication Architecture (Phase 2)

### Stateless JWT for API Requests

The API uses stateless JWT access tokens. Each token is self-contained: it encodes `sub` (user ID), `role`, and `exp`. The server validates the token's signature and expiry on every request; no server-side session state is stored for access tokens.

- Access token lifetime: **10 minutes** (OD-1).
- Issued in the login/refresh response body. The frontend holds it in memory and sends it via `Authorization: Bearer` header.
- Never stored in `localStorage` or cookies.

### HttpOnly Cookie for Refresh Token

Refresh tokens are delivered to the client as an `HttpOnly Secure` cookie, making them inaccessible to JavaScript.

- Refresh token lifetime: **7 days** (OD-2).
- Cookie attributes: `HttpOnly; Secure` (production); `SameSite=Strict` (or `Lax` if cross-site refresh is required — confirm during implementation); `Path=/api/v1/auth/refresh` to scope it to the refresh endpoint only.
- Raw token value is never stored server-side. Only its hash is persisted in `app.refresh_tokens`.

### CSRF Mitigation

Because the refresh cookie is scoped with `SameSite=Strict` (or `Lax`), standard cross-site request forgery attacks against the refresh endpoint are mitigated. The browser will not attach a `SameSite=Strict` cookie on cross-origin requests. No separate CSRF token is required. Neither access nor refresh tokens are stored in `localStorage`, eliminating XSS-based token theft.

### Token Family and Reuse Detection

Refresh tokens use rotation-on-use (OD-3):

1. When a refresh token is used, it is immediately revoked (`revoked_at` set) and a new token is issued. The consumed token records the successor in its `replaced_by_token_id` column, forming a rotation chain (token family).
2. If a token that has already been replaced is presented again (reuse detection), the server traverses the family from that token to the root and revokes every token in the family. The user must re-authenticate.

This pattern detects token theft: if an attacker and a legitimate user both have a copy of the same token, the second use triggers family revocation.

Token rotation must be performed inside a single `@Transactional` service method to prevent partial state.

### Email Abstraction Layer

All email sending goes through a `EmailService` interface backed by Spring's `JavaMailSender`. SMTP host, port, username, password, and from-address are supplied via environment variables (`MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`). The local dev environment uses Mailpit. The production provider is selected via environment variables only — no provider is hardcoded.

### Rate Limiting Layer (Bucket4j, In-Memory)

Sensitive endpoints are rate-limited using Bucket4j with `ConcurrentHashMap`-backed in-memory buckets (OD-11). Each bucket is keyed by account email (login, password reset, verification resend) or by IP (registration, as a secondary key for login).

- Login: 5 failed attempts per account per 15 minutes → 15-minute temporary lockout.
- Registration: 10 per IP per hour.
- Password reset request: 3 per account per hour.
- Email verification resend: 3 per account per hour.
- Token refresh: 20 per session per hour.

This approach is compatible with single-instance deployment. For horizontal scale, buckets must migrate to a distributed store (Bucket4j+Redis or equivalent). Rate-limit state is not shared across JVM instances in Phase 2.

All auth failure responses use generic messages that do not reveal whether an email exists, whether an account is locked, or which specific credential was wrong (OD-11).
