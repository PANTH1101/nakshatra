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
