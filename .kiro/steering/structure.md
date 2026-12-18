---
inclusion: fileMatch
fileMatchPattern: "src/**"
---

# Project Structure and Naming Conventions

## Root Package

`com.nakshatra` — all application code lives under this root.

## Existing Package Structure (Phase 1)

```
com.nakshatra/
├── NakshatraApplication.java          # @SpringBootApplication entry point
└── common/                            # Shared infrastructure, no business logic
    ├── config/
    │   └── OpenApiConfig.java         # SpringDoc/OpenAPI bean configuration
    ├── exception/
    │   ├── GlobalExceptionHandler.java  # @RestControllerAdvice — unified error responses
    │   ├── InvalidRequestException.java # 400 Bad Request signal
    │   └── ResourceNotFoundException.java # 404 Not Found signal
    ├── pagination/
    │   └── PaginationParameters.java   # Record: converts raw page/size/sort to Pageable
    └── response/
        ├── ApiResponse.java            # Generic response envelope: success/failure factories
        └── ApiError.java              # Field-level validation error record
```

## Modular Monolith Organization

As business features are added, place each domain module under `com.nakshatra.<module>`:

```
com.nakshatra/
├── common/            # Shared infrastructure (exists)
├── auth/              # Phase 2: authentication and user management
│   ├── controller/
│   ├── service/
│   ├── repository/
│   ├── entity/
│   └── dto/
├── job/               # Phase 4: job listings
├── application/       # Phase 4: job applications
├── interview/         # Phase 5: interview management
├── offer/             # Phase 6: offer management
└── ...
```

Each module is self-contained: its controller, service, repository, entity, and DTO classes live within the module package. Cross-module dependencies go through service interfaces, not repositories.

## Naming Conventions (derived from existing code)

| Artifact | Convention | Example |
|---|---|---|
| Packages | lowercase, singular noun | `com.nakshatra.common.exception` |
| Classes | PascalCase | `GlobalExceptionHandler` |
| Records | PascalCase | `ApiResponse`, `ApiError`, `PaginationParameters` |
| Methods | camelCase, verb or verb-noun | `toPageable()`, `notFound()` |
| Constants | SCREAMING_SNAKE_CASE | `DEFAULT_PAGE`, `MAX_SIZE` |
| Test classes | `<Subject>Test` | `PaginationParametersTest` |
| Integration tests | `<Subject>IntegrationTest` | `InfrastructureIntegrationTest` |
| Controller classes | `<Module>Controller` | `UserController` |
| Service classes | `<Module>Service` | `UserService` |
| Repository interfaces | `<Entity>Repository` | `UserRepository` |
| Entity classes | noun, PascalCase | `User`, `RefreshToken` |
| DTO records | `<Action>Request` / `<Action>Response` | `RegisterRequest`, `LoginResponse` |
| Exception classes | descriptive + `Exception` | `ResourceNotFoundException` |
| Config classes | descriptive + `Config` | `OpenApiConfig`, `SecurityConfig` |

## File Placement Rules

- Do not place business logic in `common/`. That package is for reusable infrastructure only.
- Do not restructure or rename existing packages.
- New Flyway migrations go in `src/main/resources/db/migration/` following the `V{n}__{description}.sql` naming scheme.
- Test classes mirror the main source tree under `src/test/java/`.
