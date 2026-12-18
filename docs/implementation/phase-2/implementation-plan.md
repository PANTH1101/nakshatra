# Phase 2 Implementation Plan

Each milestone must be completed and its tests passing before the next milestone begins.

---

## Milestone 2.1 — Auth Architecture and Database Schema

### Scope
Create the database schema, base entity classes, enums, and repositories for the auth module. No HTTP endpoints in this milestone.

### Expected Files / Packages

```
src/main/resources/db/migration/
└── V2__auth_schema.sql

src/main/java/com/nakshatra/auth/
├── entity/
│   ├── User.java
│   ├── RefreshToken.java
│   ├── EmailVerificationToken.java
│   └── PasswordResetToken.java
├── enums/
│   ├── Role.java           (APPLICANT, RECRUITER, ADMIN)
│   └── UserStatus.java     (PENDING_VERIFICATION, ACTIVE, SUSPENDED, DEACTIVATED — confirm with OD-8)
└── repository/
    ├── UserRepository.java
    ├── RefreshTokenRepository.java
    ├── EmailVerificationTokenRepository.java
    └── PasswordResetTokenRepository.java
```

### Dependencies
- Phase 1 complete; `app` schema exists.
- OD-4 (refresh token storage), OD-8 (account status states) resolved before writing migration SQL.

### Acceptance Criteria
- `V2__auth_schema.sql` applies cleanly via Flyway.
- Application context starts with `ddl-auto: validate` after migration.
- All four entities pass Hibernate validation against the new schema.
- Repositories load in context.

### Testing Requirements
- Integration test: Flyway applies `V2` migration; Hibernate validates all four entities.
- No unit tests needed for plain repository interfaces.

### Explicit Exclusions
- No HTTP endpoints, no service logic, no Spring Security.

---

## Milestone 2.2 — Registration Endpoint

### Scope
Implement user registration: validate input, hash password, persist user, trigger email verification token creation (token stored, email send deferred to Milestone 2.6).

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (POST /api/v1/auth/register)
├── service/
│   └── UserService.java              (register() method)
└── dto/
    ├── RegisterRequest.java          (email, password, role — with @Valid constraints)
    └── RegisterResponse.java         (userId, email, role, status)
```

### Dependencies
- Milestone 2.1 complete (User entity and UserRepository exist).
- BCrypt available via Spring Security Crypto (add `spring-boot-starter-security` to `pom.xml` or `spring-security-crypto` standalone — resolve before this milestone).

### Acceptance Criteria
- `POST /api/v1/auth/register` with valid data returns `201 Created` with a `RegisterResponse`.
- Duplicate email returns `400 Bad Request` with an error message.
- Missing or invalid fields return `400` with field-level validation errors via the standard `ApiResponse` envelope.
- Password is BCrypt-hashed in the database; plain text is never stored.
- Newly registered user has status `PENDING_VERIFICATION`.

### Testing Requirements
- Unit test: `UserService.register()` — happy path, duplicate email, password encoding.
- Integration test: `POST /api/v1/auth/register` via `TestRestTemplate` — success, duplicate, validation failure.

### Explicit Exclusions
- No login, no JWT, no email sending yet.
- No Spring Security filter yet (endpoint is public in this milestone).

---

## Milestone 2.3 — Login and JWT

### Scope
Implement login: verify credentials, issue a JWT access token (and optionally a refresh token placeholder). Define the JWT signing key configuration.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add POST /api/v1/auth/login)
├── service/
│   ├── UserService.java              (add login() method)
│   └── JwtService.java               (generateToken, validateToken, extractClaims)
└── dto/
    ├── LoginRequest.java             (email, password)
    └── LoginResponse.java            (accessToken, tokenType, expiresIn)

src/main/resources/
└── application.yml                   (add jwt.secret and jwt.expiration placeholders)
```

### Dependencies
- Milestone 2.2 complete (User entity with BCrypt hash exists).
- JWT library selected and added to `pom.xml` (not yet decided — resolve before this milestone; common choice: `io.jsonwebtoken:jjwt`).
- OD-1 (access-token lifetime) resolved.
- OD-5 (JWT transport) resolved — affects `LoginResponse` shape and cookie vs. header logic.

### Acceptance Criteria
- `POST /api/v1/auth/login` with valid credentials returns `200 OK` with a JWT.
- Invalid credentials return `401 Unauthorized`.
- JWT contains `sub` (userId or email), `role`, and `exp` claims.
- JWT signing key is loaded from an environment variable — never hardcoded.
- `JwtService.validateToken()` correctly rejects expired and tampered tokens.

### Testing Requirements
- Unit test: `JwtService` — token generation, validation, expiry, tampering detection.
- Unit test: `UserService.login()` — correct credentials, wrong password, non-existent user.
- Integration test: `POST /api/v1/auth/login` — success, wrong password, unknown email.

### Explicit Exclusions
- No Spring Security filter yet.
- Full refresh-token management deferred to Milestone 2.5.

---

## Milestone 2.4 — Spring Security and RBAC

### Scope
Add the Spring Security filter chain: JWT authentication filter, public endpoint whitelist, and role-based access control. Secure existing and future endpoints by role.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
└── config/
    ├── SecurityConfig.java           (@Configuration, @EnableMethodSecurity)
    └── JwtAuthenticationFilter.java  (OncePerRequestFilter: validate JWT, set SecurityContext)
```

### Dependencies
- Milestone 2.3 complete (`JwtService` exists and validates tokens).

### Acceptance Criteria
- `/actuator/health`, `/swagger-ui.html`, `/v3/api-docs/**`, `/api/v1/auth/**` are publicly accessible without a token.
- Any other endpoint returns `401 Unauthorized` without a valid JWT.
- A valid JWT for an `APPLICANT` cannot access a `RECRUITER`-only endpoint (returns `403 Forbidden`).
- An `ADMIN` can access admin-scoped endpoints.
- Security context is correctly populated from the JWT for each request.

### Testing Requirements
- Integration tests: unauthenticated request to secured endpoint → 401; wrong role → 403; correct role → 200.
- Test that public endpoints remain accessible without a token.

### Explicit Exclusions
- No CSRF configuration decisions yet (depends on OD-5 / HttpOnly cookie choice).

---

## Milestone 2.5 — Refresh-Token Management

### Scope
Implement full refresh-token lifecycle: issuance at login, rotation (or reuse — per OD-3), revocation at logout, and the refresh endpoint.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add POST /api/v1/auth/refresh, POST /api/v1/auth/logout)
├── service/
│   └── RefreshTokenService.java      (issue, rotate, revoke, validate)
└── dto/
    ├── RefreshRequest.java           (refreshToken)
    └── RefreshResponse.java          (accessToken, refreshToken)
```

### Dependencies
- Milestone 2.4 complete (Spring Security in place).
- OD-2 (refresh-token lifetime), OD-3 (rotation policy), OD-4 (storage) resolved.
- If OD-4 → database: Milestone 2.1 `refresh_tokens` table exists.

### Acceptance Criteria
- `POST /api/v1/auth/refresh` with a valid refresh token returns a new access token.
- If rotation is enabled, the old refresh token is revoked and a new one is issued.
- A revoked or expired refresh token returns `401 Unauthorized`.
- `POST /api/v1/auth/logout` revokes the provided refresh token.
- Login issues both an access token and a refresh token.

### Testing Requirements
- Unit test: `RefreshTokenService` — issue, rotate, revoke, expired token rejection, reuse-after-revoke.
- Integration test: full login → refresh → logout flow.

### Explicit Exclusions
- Multi-device logout (revoke all tokens) deferred to Phase 12 admin panel unless decided otherwise.

---

## Milestone 2.6 — Email Verification

### Scope
Implement the email verification flow: generate and store a verification token at registration, verify endpoint, resend endpoint. Requires a working email provider (OD-6).

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add GET /api/v1/auth/verify-email, POST /api/v1/auth/resend-verification)
├── service/
│   ├── EmailVerificationService.java (createToken, verifyToken, resendToken)
│   └── EmailService.java             (sendVerificationEmail — wraps email provider)
└── dto/
    └── ResendVerificationRequest.java (email)
```

### Dependencies
- Milestone 2.2 complete (user registration creates a `PENDING_VERIFICATION` user).
- Milestone 2.1 `email_verification_tokens` table exists.
- OD-6 (email provider) resolved and credentials available as environment variables.
- OD-9 (can unverified users log in) resolved — affects Milestone 2.3 login logic retroactively.

### Acceptance Criteria
- Registration triggers creation of a verification token and sends a verification email.
- `GET /api/v1/auth/verify-email?token={token}` with a valid, unused, unexpired token sets the user status to `ACTIVE`.
- An expired or already-used token returns `400 Bad Request`.
- `POST /api/v1/auth/resend-verification` sends a new token (invalidating any existing unused token).
- Email content contains the verification link; no credentials are logged.

### Testing Requirements
- Unit test: `EmailVerificationService` — token creation, valid verify, expired token, reuse, resend.
- Integration test: register → verify flow; resend flow.
- Email sending must be mockable in tests (do not make real SMTP calls in the test suite).

### Explicit Exclusions
- No HTML email templates required in Phase 2 (plain text acceptable unless decided otherwise).

---

## Milestone 2.7 — Password Reset

### Scope
Implement the password-reset flow: request a reset token by email, submit the token with a new password to complete the reset.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── controller/
│   └── AuthController.java           (add POST /api/v1/auth/forgot-password, POST /api/v1/auth/reset-password)
├── service/
│   └── PasswordResetService.java     (createToken, resetPassword)
└── dto/
    ├── ForgotPasswordRequest.java    (email)
    └── ResetPasswordRequest.java     (token, newPassword)
```

### Dependencies
- Milestone 2.6 complete (email sending infrastructure exists).
- Milestone 2.1 `password_reset_tokens` table exists.

### Acceptance Criteria
- `POST /api/v1/auth/forgot-password` always returns `200 OK` regardless of whether the email exists (prevents user enumeration).
- When the email exists, a password-reset token is created, any existing unused token for that user is invalidated, and the reset email is sent.
- `POST /api/v1/auth/reset-password` with a valid token and valid new password updates the BCrypt hash and marks the token used.
- Expired or already-used tokens return `400 Bad Request`.
- After a successful reset, existing refresh tokens for that user should be revoked (prevents access with stolen session after password change — confirm this rule before implementing).

### Testing Requirements
- Unit test: `PasswordResetService` — create token, valid reset, expired token, reuse, non-existent email.
- Integration test: forgot-password → reset-password flow.

### Explicit Exclusions
- No ability for authenticated users to change password via a separate endpoint (deferred to a later milestone).

---

## Milestone 2.8 — Google OAuth2 Login (Optional)

### Scope
Add Google OAuth2 as an alternative login method. This milestone is **optional** and depends on OD-7 being resolved with OAuth2 in scope.

### Expected Files / Packages

```
src/main/java/com/nakshatra/auth/
├── config/
│   └── SecurityConfig.java           (add OAuth2 login configuration)
├── service/
│   └── OAuth2UserService.java        (handle Google principal, link or create user)
└── dto/
    └── OAuth2LoginResponse.java      (accessToken, refreshToken, isNewUser)
```

`pom.xml`: add `spring-boot-starter-oauth2-client`.

### Dependencies
- Milestone 2.4 complete (Spring Security configured).
- OD-7 resolved: OAuth2 in scope and Google client credentials available.

### Acceptance Criteria
- `GET /api/v1/auth/oauth2/google` initiates the Google OAuth2 flow.
- On successful Google authentication, a Nakshatra JWT is issued.
- If a user with the same email already exists (password-based account), the accounts are linked (or an error is returned — link policy is an open decision).
- OAuth2-only users have `password_hash = null` in the database.
- Google client ID and secret are loaded from environment variables.

### Testing Requirements
- Unit test: `OAuth2UserService` — new user creation, existing user lookup, account linking.
- Integration test: mock OAuth2 provider flow.

### Explicit Exclusions
- No other OAuth2 providers in Phase 2 (GitHub, LinkedIn, etc.).

---

## Milestone 2.9 — Final Security and Integration Testing

### Scope
End-to-end auth flow testing, security audit, and performance baseline. No new features.

### Expected Files / Packages

```
src/test/java/com/nakshatra/auth/
└── AuthFlowIntegrationTest.java      (full end-to-end auth scenarios)
```

### Dependencies
- Milestones 2.1–2.7 complete (and 2.8 if in scope).

### Acceptance Criteria
- Full registration → email verification → login → token refresh → logout flow passes.
- Full registration → forgot-password → reset-password flow passes.
- All security tests from `testing-checklist.md` pass.
- No secrets or credentials appear in logs during test execution.
- Application starts and responds to health check within an acceptable time.

### Testing Requirements
- See `testing-checklist.md` for the complete list.

### Explicit Exclusions
- No new features. Bug fixes only.
