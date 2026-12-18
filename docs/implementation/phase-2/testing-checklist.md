# Phase 2 Testing Checklist

All items in this checklist must pass before Phase 2 is considered complete. Tests must actually be run via `mvn test` — not assumed to pass.

---

## Unit Tests

### JwtService
- [ ] Generates a JWT with correct `sub`, `role`, and `exp` claims.
- [ ] A token validated before expiry returns the correct principal.
- [ ] A token validated after expiry is rejected.
- [ ] A token with a tampered signature is rejected.
- [ ] A token signed with a different key is rejected.
- [ ] Claims can be extracted: subject, role, expiry.

### UserService
- [ ] `register()` with valid input creates a user with `PENDING_VERIFICATION` status.
- [ ] `register()` BCrypt-hashes the password (stored hash does not equal the plain-text input).
- [ ] `register()` with a duplicate email throws `InvalidRequestException` (or equivalent).
- [ ] `login()` with correct credentials returns a login response containing a token.
- [ ] `login()` with incorrect password throws an authentication exception.
- [ ] `login()` with an unknown email throws an authentication exception.
- [ ] `login()` with an unverified account behaves per the resolution of OD-9.
- [ ] `login()` with a suspended account returns an appropriate error.

### RefreshTokenService
- [ ] Issues a new refresh token and persists its hash (not the raw token).
- [ ] `rotate()` revokes the old token and issues a new one.
- [ ] A revoked token is rejected on the next use.
- [ ] An expired token is rejected.
- [ ] `revokeAllForUser()` marks all user tokens as revoked (if implemented).

### EmailVerificationService
- [ ] Creates a token and stores its hash.
- [ ] `verify()` with a valid, unused, unexpired token sets the user status to `ACTIVE`.
- [ ] `verify()` with an expired token returns an error.
- [ ] `verify()` with an already-used token returns an error.
- [ ] `resend()` invalidates any existing unused token before creating a new one.

### PasswordResetService
- [ ] `createToken()` stores a hashed token and invalidates any existing unused token for the user.
- [ ] `resetPassword()` with a valid token updates the BCrypt hash and marks the token used.
- [ ] `resetPassword()` with an expired token returns an error.
- [ ] `resetPassword()` with an already-used token returns an error.
- [ ] `forgotPassword()` for an unknown email does not reveal whether the email is registered.

---

## Integration Tests

### Registration (`AuthRegistrationIntegrationTest`)
- [ ] `POST /api/v1/auth/register` with valid body returns `201 Created` and a `RegisterResponse`.
- [ ] Response body includes `userId`, `email`, `role`, `status = PENDING_VERIFICATION`.
- [ ] A second registration with the same email returns `400 Bad Request`.
- [ ] Missing `email` field returns `400` with field-level error.
- [ ] Invalid email format returns `400` with field-level error.
- [ ] Missing `password` returns `400` with field-level error.
- [ ] `role = ADMIN` returns `400` (not self-assignable).

### Login (`AuthLoginIntegrationTest`)
- [ ] `POST /api/v1/auth/login` with correct credentials returns `200 OK` and a JWT.
- [ ] Response contains `accessToken`, `tokenType`, `expiresIn`.
- [ ] Wrong password returns `401 Unauthorized`.
- [ ] Unknown email returns `401 Unauthorized` (same message as wrong password — no enumeration).
- [ ] Unverified account behavior per OD-9.

### Token Refresh (`AuthRefreshIntegrationTest`)
- [ ] `POST /api/v1/auth/refresh` with a valid refresh token returns a new access token.
- [ ] Expired refresh token returns `401 Unauthorized`.
- [ ] Revoked refresh token returns `401 Unauthorized`.
- [ ] Invalid / garbage token returns `401 Unauthorized`.

### Logout (`AuthLogoutIntegrationTest`)
- [ ] `POST /api/v1/auth/logout` with a valid token and valid refresh token revokes the refresh token.
- [ ] After logout, the revoked refresh token cannot be used to get a new access token.
- [ ] Request without a valid JWT returns `401 Unauthorized`.

### Email Verification (`EmailVerificationIntegrationTest`)
- [ ] `GET /api/v1/auth/verify-email?token={validToken}` returns `200 OK` and sets user status to `ACTIVE`.
- [ ] Expired token returns `400 Bad Request`.
- [ ] Already-used token returns `400 Bad Request`.
- [ ] Unknown token returns `400 Bad Request`.
- [ ] `POST /api/v1/auth/resend-verification` for a known unverified email returns `200 OK`.
- [ ] `POST /api/v1/auth/resend-verification` for an unknown email returns `200 OK` (no enumeration).

### Password Reset (`PasswordResetIntegrationTest`)
- [ ] `POST /api/v1/auth/forgot-password` always returns `200 OK`.
- [ ] `POST /api/v1/auth/reset-password` with valid token and new password returns `200 OK`.
- [ ] After reset, login with the new password succeeds.
- [ ] After reset, login with the old password fails.
- [ ] Expired reset token returns `400 Bad Request`.
- [ ] Already-used reset token returns `400 Bad Request`.

---

## Security Tests

### Unauthorized Access
- [ ] Any endpoint not in the public whitelist returns `401 Unauthorized` when called without a JWT.
- [ ] A request with an expired JWT returns `401 Unauthorized`.
- [ ] A request with a tampered JWT returns `401 Unauthorized`.
- [ ] A request with a JWT signed by a different key returns `401 Unauthorized`.

### Role Enforcement
- [ ] An `APPLICANT` token cannot access a `RECRUITER`-only endpoint (returns `403 Forbidden`).
- [ ] A `RECRUITER` token cannot access an `ADMIN`-only endpoint (returns `403 Forbidden`).
- [ ] An `ADMIN` token can access admin-scoped endpoints.

### Public Endpoints Remain Accessible
- [ ] `GET /actuator/health` returns `200 OK` without a token.
- [ ] `GET /swagger-ui.html` returns `200 OK` without a token.
- [ ] `GET /v3/api-docs` returns `200 OK` without a token.
- [ ] All `POST /api/v1/auth/*` endpoints are accessible without a token.

### Sensitive Data
- [ ] No password (plain text or hash) appears in any log line during test execution.
- [ ] No JWT or refresh token appears in any log line during test execution.
- [ ] Error responses for authentication failures do not reveal whether the email is registered.

---

## Edge Cases

- [ ] Registering with an email that has mixed case (e.g. `User@Example.COM`) is handled consistently (normalize to lowercase — confirm before implementing).
- [ ] Verifying an email after the token has been resent: only the most recent token is valid.
- [ ] Requesting a password reset twice in quick succession: only the most recent token is valid.
- [ ] A refresh token used exactly at its expiry boundary is rejected (not accepted).

---

## Test Naming Convention

Follow the existing project convention:
- Unit test files: `<Subject>Test.java` (e.g. `JwtServiceTest.java`)
- Integration test files: `<Subject>IntegrationTest.java` (e.g. `AuthLoginIntegrationTest.java`)
- Test method names: descriptive camelCase sentences (e.g. `rejectsLoginWithWrongPassword`, `returnsUnauthorizedForExpiredToken`)

---

## Phase 2 Completion Criteria

Phase 2 is complete when:
1. All unit and integration tests above pass via `mvn test`.
2. All security tests pass.
3. `mvn compile` produces no errors or warnings.
4. No secrets appear in test output or logs.
5. All Flyway migrations apply cleanly to a fresh database.
6. Hibernate validates all Phase 2 entities against the schema without errors.
7. The Phase 1 tests (`InfrastructureIntegrationTest`, `PaginationParametersTest`) still pass — no regressions.
