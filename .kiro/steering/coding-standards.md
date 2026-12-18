---
inclusion: fileMatch
fileMatchPattern: "src/**"
---

# Coding Standards

## Java Conventions

- Java 21. Use records for immutable data carriers (DTOs, value objects). Use `var` for local variables where the type is obvious from the right-hand side.
- Prefer `switch` expressions over `switch` statements. Use text blocks for multi-line strings.
- Keep classes focused: one primary responsibility per class.
- No `public` fields. No mutable static state.
- Use `final` on fields that are set once (constructor injection, constants).
- Format SQL in log output uses Hibernate `format_sql: true` in `dev` profile only.

## REST API Conventions

Derived from existing `GlobalExceptionHandler` and `OpenApiConfig`:

- Base path: `/api/v1/<module>` (e.g. `/api/v1/auth`, `/api/v1/jobs`).
- HTTP methods: `GET` to read, `POST` to create, `PUT`/`PATCH` to update, `DELETE` to remove.
- All responses use the `ApiResponse<T>` envelope:
  ```json
  { "success": true, "message": "...", "data": {...}, "timestamp": "..." }
  { "success": false, "message": "...", "errors": [...], "timestamp": "..." }
  ```
- HTTP status codes: `200 OK`, `201 Created`, `400 Bad Request`, `401 Unauthorized`, `403 Forbidden`, `404 Not Found`, `405 Method Not Allowed`, `500 Internal Server Error`.
- Validation errors return `400` with an `errors` array of `{ field, message }` objects.
- Never expose stack traces or internal details in error responses.
- Path variables use `camelCase` in Java and `kebab-case` in URL segments.
- Query parameters use `camelCase`.

## DTO and Validation Standards

- Request DTOs are records or final classes annotated with Jakarta Validation constraints (`@NotBlank`, `@NotNull`, `@Email`, `@Size`, etc.).
- Controllers declare `@Valid` on `@RequestBody` parameters.
- Response DTOs are records with no validation annotations.
- Entities are never returned directly from controllers — always map to a response DTO.
- Use `@JsonInclude(JsonInclude.Include.NON_EMPTY)` on response types where null/empty fields should be omitted (see `ApiResponse`).

## Exception Handling

Derived from existing `GlobalExceptionHandler`:

- Throw `ResourceNotFoundException` (extends `RuntimeException`) for missing resources → `404`.
- Throw `InvalidRequestException` (extends `RuntimeException`) for business-rule violations → `400`.
- Add new domain-specific exception classes in `common/exception/` only if they map to a distinct HTTP status. Otherwise use `InvalidRequestException`.
- `GlobalExceptionHandler` catches all unhandled `Exception` and logs at `ERROR` with `log.error("Unhandled request failure", exception)` before returning `500`.
- Never let exception messages include passwords, tokens, or personal data.

## Logging Standards

- Use SLF4J: `private static final Logger log = LoggerFactory.getLogger(<ClassName>.class);`
- Log levels: `DEBUG` for detailed flow in dev, `INFO` for significant events (startup, completed operations), `WARN` for recoverable anomalies, `ERROR` for unhandled failures.
- Do not log sensitive data: passwords, tokens, full PII.
- Production (`prod` profile) sets root to `WARN`, `com.nakshatra` to `INFO`.
- Dev profile sets `com.nakshatra` to `DEBUG`.

## Dependency Injection

- **Constructor injection** is preferred. Declare fields `private final` and provide a single constructor. Spring autowires it without `@Autowired` on the constructor when there is only one.
- Avoid field injection (`@Autowired` on fields) — it complicates testing.
- Use `@RequiredArgsConstructor` (Lombok) only if the project adopts Lombok; otherwise write constructors explicitly. Currently the project does not use Lombok.

## Transaction Management

- `@Transactional` belongs on **service methods**, not controllers or repositories.
- Read-only queries should use `@Transactional(readOnly = true)` for performance.
- Keep transactions as short as possible — do not hold a transaction open across external HTTP calls or file I/O.
- `spring.jpa.open-in-view=false` is set; never rely on lazy loading outside a transaction boundary.

## Testing Conventions

Derived from `PaginationParametersTest` (unit) and `InfrastructureIntegrationTest` (integration):

- **Unit tests**: plain JUnit 5 + AssertJ. No Spring context. File name: `<Subject>Test.java`. Test method names are descriptive sentences in camelCase (e.g. `appliesSensibleDefaults`, `constrainsUnsafePageValues`).
- **Integration tests**: `@SpringBootTest` + `@Testcontainers` + `@ActiveProfiles("test")`. File name: `<Subject>IntegrationTest.java`. Use `@DynamicPropertySource` to wire Testcontainers into Spring's datasource.
- Tests must not depend on external services or real credentials. Use Testcontainers for database tests.
- Never skip or comment out failing tests to make a build pass — fix the underlying problem.
- Assert behaviour, not implementation details.
- Each test method tests one logical behaviour.

## Security Practices

- No secrets or credentials in source code or committed configuration files.
- All secrets supplied via environment variables (see `application.yml` placeholders).
- Do not log tokens, passwords, or sensitive request fields.
- Validate all inputs at the controller boundary using Bean Validation before passing to service layer.
- Apply least-privilege principle: expose only the Actuator endpoints needed (`health` only in Phase 1).
- Flyway migration files must not contain hardcoded passwords or seed data with real credentials.
- When Spring Security is added (Phase 2), all endpoints must be explicitly listed as permitted or secured — no implicit allow-all.

## Security Coding Standards (Phase 2 and beyond)

The following rules apply to all authentication and security-related code.

**Token and password handling:**
- Never log a raw password, password hash, JWT access token, or refresh token at any log level. If you must log context for a token operation, log only a non-sensitive identifier (user ID, token ID) — never the token value.
- Always use BCrypt to hash passwords before persisting. Never compare plain-text passwords directly against stored values; always use `BCryptPasswordEncoder.matches()`.
- Always hash refresh tokens, verification tokens, and password-reset tokens (BCrypt or SHA-256) before writing them to the database. The raw token is returned to the client once and never stored.
- Use constant-time comparison when validating token hashes to prevent timing-based side-channel attacks. Use `MessageDigest.isEqual()` or `BCryptPasswordEncoder.matches()` — never `String.equals()` for token comparison.

**Injection and transaction:**
- Use constructor injection for all security components (`JwtService`, `RefreshTokenService`, `PasswordEncoder`, etc.). Declare fields `private final`. Do not use field injection for security beans.
- Annotate refresh-token rotation service methods with `@Transactional`. Token rotation (revoke old + issue new) must be atomic. A partial rotation (new token issued but old not revoked, or vice versa) is a security defect.

**Error handling:**
- Authentication failure responses must use generic messages. Never reveal whether an email address exists, whether an account is locked, or which specific field was wrong. This applies to login, password reset, and verification resend endpoints.
- Do not include token values, stack traces, or database identifiers in error response bodies.

**Cookie security:**
- Set the refresh-token cookie with `HttpOnly`, `Secure` (production), `SameSite=Strict` (or `Lax` — confirm during implementation), and `Path=/api/v1/auth/refresh`. Never set `SameSite=None` without `Secure`.
- Never return a refresh token in a JSON response body. It is a cookie-only value.

**Bootstrap:**
- The admin bootstrap runner logs at `WARN` level, including the email address, when it creates an account. It never logs the password (plain or hashed) at any level.
- Bootstrap must check for existing admins before creating one. If an admin exists, do nothing — no exception, no log beyond a `DEBUG`-level no-op note.
