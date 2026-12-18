# Phase 2 Testing Checklist

All items in this checklist must pass before Phase 2 is considered complete. Tests must actually be run via `mvn test` — not assumed to pass.

---

## Unit Tests

### JwtService
- [ ] Generates a JWT with correct `sub`, `role`, and `exp` claims.
- [ ] A token validated before expiry returns the correct principal.
- [ ] A token validated after 10 minutes (600 seconds) is rejected as expired.
- [ ] A token with a tampered payload is rejected.
- [ ] A token with a tampered signature is rejected.
- [ ] A token signed with a different key is rejected.
- [ ] Claims can be extracted: subject (user ID), role, expiry timestamp.

### UserService
- [ ] `register()` with valid input creates a user with `PENDING_VERIFICATION` status.
- [ ] `register()` BCrypt-hashes the password (stored hash does not equal the plain-text input).
- [ ] `register()` with a duplicate email throws `InvalidRequestException` (or equivalent).
- [ ] `register()` with role `ADMIN` throws an exception.
- [ ] `register()` creates an `email_verification_tokens` row (email send is mocked).
- [ ] `login()` with correct credentials and `ACTIVE` status returns a login response containing an access token.
- [ ] `login()` with incorrect password returns a generic authentication error.
- [ ] `login()` with an unknown email returns the same generic authentication error (no enumeration).
- [ ] `login()` with a `PENDING_VERIFICATION` account returns a generic "Account not yet verified" error.
- [ ] `login()` with a `SUSPENDED` account returns a generic authentication error (same message as wrong password — no status disclosure).

### RefreshTokenService
- [ ] Issues a new refresh token: persists its hash (not the raw token value) in `app.refresh_tokens`.
- [ ] `rotate()` sets `revoked_at` on the old token and creates a new token with `replaced_by_token_id` pointing to the new token's ID.
- [ ] After rotation, the old token is rejected on the next use.
- [ ] An expired refresh token (`expires_at` < now) is rejected.
- [ ] A revoked refresh token (`revoked_at` IS NOT NULL) is rejected.
- [ ] Reuse detection: presenting a token that already has `replaced_by_token_id` set triggers revocation of the entire token family (all tokens in the rotation chain have `revoked_at` set).
- [ ] After family revocation, every token in the chain is rejected.
- [ ] `revokeAllForUser()` sets `revoked_at` on all active tokens for a user (invoked after password reset).

### EmailVerificationService
- [ ] Creates a token and stores its hash (not the raw value); raw token is returned for email delivery.
- [ ] `verify()` with a valid, unused, unexpired token sets the user status to `ACTIVE` and sets `used_at`.
- [ ] `verify()` with an expired token (`expires_at` < now, 24-hour window) returns an error.
- [ ] `verify()` with an already-used token (`used_at IS NOT NULL`) returns an error.
- [ ] `resend()` sets `used_at` on all existing unused tokens for the user before creating the new token.
- [ ] Only the most recently issued token is valid after a resend.

### PasswordResetService
- [ ] `createToken()` stores a hashed token and invalidates any existing unused token for the user.
- [ ] `resetPassword()` with a valid token updates the BCrypt hash, sets `used_at`, and revokes all active refresh tokens for the user.
- [ ] `resetPassword()` with an expired token (1-hour window) returns an error.
- [ ] `resetPassword()` with an already-used token returns an error.
- [ ] `forgotPassword()` for an unknown email does not reveal whether the email is registered (always returns the same response).

### RateLimitService (Milestone 2.10)
- [ ] A new bucket is created on first request for a key (email or IP).
- [ ] Bucket consumption decrements the available tokens.
- [ ] A bucket with zero tokens rejects the request.
- [ ] After the refill period, the bucket is replenished.
- [ ] Keys are tracked independently (bucket for email A does not affect bucket for email B).

### AdminBootstrapRunner (Milestone 2.10)
- [ ] When no admin exists in the database, `run()` creates one `ADMIN` account.
- [ ] The created account has BCrypt-hashed password (hash does not equal plain text).
- [ ] The created account has status `ACTIVE` and role `ADMIN`.
- [ ] A `WARN`-level log line is produced containing the email address.
- [ ] The plain-text password does not appear in any log line.
- [ ] When an admin already exists, `run()` is a no-op (no new account created, no exception).

---

## Integration Tests

### Registration (`AuthRegistrationIntegrationTest`)
- [ ] `POST /api/v1/auth/register` with valid body returns `201 Created` and a `RegisterResponse`.
- [ ] Response body includes `userId`, `email`, `role`, `status = PENDING_VERIFICATION`.
- [ ] A second registration with the same email returns `400 Bad Request`.
- [ ] Missing `email` field returns `400` with field-level error.
- [ ] Invalid email format returns `400` with field-level error.
- [ ] Missing `password` returns `400` with field-level error.
- [ ] `role = ADMIN` returns `400`.

### Login (`AuthLoginIntegrationTest`)
- [ ] `POST /api/v1/auth/login` with correct credentials and `ACTIVE` account returns `200 OK`.
- [ ] Response body contains `accessToken`, `tokenType`, `expiresIn: 600`.
- [ ] Response sets an `HttpOnly` `refresh_token` cookie with `Path=/api/v1/auth/refresh`.
- [ ] Wrong password returns `401 Unauthorized` with a generic message.
- [ ] Unknown email returns `401 Unauthorized` with the same generic message (no enumeration).
- [ ] `PENDING_VERIFICATION` account returns `401 Unauthorized` with a generic message (not the same as "account not verified" disclosure — confirm message wording during Milestone 2.3).
- [ ] `SUSPENDED` account returns `401 Unauthorized` with the same generic message as wrong password.

### Token Refresh (`AuthRefreshIntegrationTest`)
- [ ] `POST /api/v1/auth/refresh` with a valid refresh cookie returns a new access token in the body.
- [ ] Response sets a new `refresh_token` cookie (new 7-day expiry).
- [ ] Old refresh token is revoked after a successful refresh (attempting to use it again returns `401`).
- [ ] New token's `replaced_by_token_id` is not set (it is a fresh token); old token's `replaced_by_token_id` points to the new token.
- [ ] Expired refresh token returns `401 Unauthorized`.
- [ ] Revoked refresh token returns `401 Unauthorized`.
- [ ] No refresh cookie present returns `401 Unauthorized`.
- [ ] Reuse detection: presenting the old (already-replaced) token after a successful rotation returns `401` and revokes the entire token family.

### Logout (`AuthLogoutIntegrationTest`)
- [ ] `POST /api/v1/auth/logout` with valid JWT and valid refresh cookie returns `200 OK`.
- [ ] Response clears the `refresh_token` cookie (Max-Age=0 or equivalent).
- [ ] After logout, the revoked refresh token cannot be used to get a new access token (`401`).
- [ ] Request without a valid JWT returns `401 Unauthorized`.
- [ ] Logout is idempotent: calling it twice (cookie absent on second call) still returns `200 OK`.

### Email Verification (`EmailVerificationIntegrationTest`)
- [ ] `GET /api/v1/auth/verify-email?token={validToken}` returns `200 OK` and sets user status to `ACTIVE`.
- [ ] `used_at` is set on the token after successful verification.
- [ ] Expired token (simulate by setting `expires_at` to the past) returns `400 Bad Request`.
- [ ] Already-used token returns `400 Bad Request`.
- [ ] Unknown token returns `400 Bad Request`.
- [ ] `POST /api/v1/auth/resend-verification` for a known unverified email returns `200 OK`.
- [ ] After resend, the previous unused token is invalidated (`used_at` set).
- [ ] `POST /api/v1/auth/resend-verification` for an unknown email returns `200 OK` (no enumeration).
- [ ] After resend, only the new token can be used to verify — the old one is rejected.

### Password Reset (`PasswordResetIntegrationTest`)
- [ ] `POST /api/v1/auth/forgot-password` always returns `200 OK`.
- [ ] `POST /api/v1/auth/reset-password` with a valid token and new password returns `200 OK`.
- [ ] After reset, login with the new password succeeds.
- [ ] After reset, login with the old password fails.
- [ ] After reset, all previously active refresh tokens for the user are revoked.
- [ ] Expired reset token returns `400 Bad Request`.
- [ ] Already-used reset token returns `400 Bad Request`.

### Rate Limiting (`RateLimitIntegrationTest`) (Milestone 2.10)
- [ ] 5 consecutive failed login attempts for the same account within 15 minutes triggers a lockout response (generic message, no account status disclosure).
- [ ] The 6th attempt during the lockout period also returns a lockout response.
- [ ] After the 15-minute lockout period, login with correct credentials succeeds and the counter resets.
- [ ] A successful login before reaching 5 failures resets the failed-attempt counter.
- [ ] Password-reset endpoint: 3 requests per account per hour → 4th request within the window returns `429`.
- [ ] Verification resend endpoint: 3 requests per account per hour → 4th request returns `429`.
- [ ] Token refresh endpoint: 20 requests per session per hour → 21st request returns `429`.
- [ ] Rate limit for account A does not affect account B.

### Super-Admin Bootstrap (`AdminBootstrapIntegrationTest`) (Milestone 2.10)
- [ ] First run (no admin in DB): bootstrap creates one `ADMIN` account; it can log in and access admin-scoped endpoints.
- [ ] Second run (admin already exists): bootstrap is a no-op; no duplicate admin is created; no error is thrown.
- [ ] Bootstrap does not create an admin when `BOOTSTRAP_ADMIN_ENABLED` is false or absent.

---

## Security Tests

### Token Rotation and Reuse Detection
- [ ] After a successful refresh, the old refresh token is rejected with `401` on reuse.
- [ ] Presenting a rotated (already-replaced) token causes the entire token family to be revoked.
- [ ] After family revocation, every token in the chain is rejected.
- [ ] The raw refresh token value is not present in any database column (`token_hash` is a hash, not the raw value).

### Account Status Enforcement
- [ ] `PENDING_VERIFICATION` user cannot log in (OD-9).
- [ ] `SUSPENDED` user cannot log in. All existing refresh tokens for a suspended user are revoked.
- [ ] `ACTIVE` user can log in normally.
- [ ] Admin restore of a `SUSPENDED` user transitions to `ACTIVE` only if email is already verified.

### Cookie Attributes
- [ ] `refresh_token` cookie is `HttpOnly` (not accessible via JavaScript).
- [ ] In production profile: `refresh_token` cookie is `Secure`.
- [ ] `refresh_token` cookie has `Path=/api/v1/auth/refresh` (cookie is not sent to other endpoints).
- [ ] `refresh_token` cookie has `SameSite=Strict` (or `Lax` — confirm during Milestone 2.5 implementation).
- [ ] The refresh token does not appear in any JSON response body.

### Unauthorized Access
- [ ] Any endpoint not in the public whitelist returns `401 Unauthorized` when called without a JWT.
- [ ] A request with an expired JWT returns `401 Unauthorized`.
- [ ] A request with a tampered JWT payload returns `401 Unauthorized`.
- [ ] A request with a JWT signed by a different key returns `401 Unauthorized`.

### Role Enforcement
- [ ] An `APPLICANT` token cannot access a `RECRUITER`-only endpoint (returns `403 Forbidden`).
- [ ] A `RECRUITER` token cannot access an `ADMIN`-only endpoint (returns `403 Forbidden`).
- [ ] An `ADMIN` token can access admin-scoped endpoints.

### Public Endpoints Remain Accessible
- [ ] `GET /actuator/health` returns `200 OK` without a token.
- [ ] `GET /swagger-ui.html` returns `200 OK` without a token.
- [ ] `GET /v3/api-docs` returns `200 OK` without a token.
- [ ] All `POST /api/v1/auth/*` endpoints are accessible without an access token.

### Generic Messages — No Enumeration
- [ ] Wrong password and unknown email return the same `401` response body (message and structure identical).
- [ ] Unverified account and suspended account login responses are indistinguishable from wrong-password responses to an external caller.
- [ ] `POST /api/v1/auth/forgot-password` with a registered email and with an unregistered email return the same `200` response body.
- [ ] `POST /api/v1/auth/resend-verification` with a registered and unregistered email return the same `200` response body.

### Token Expiry Enforcement
- [ ] Access token with 10-minute lifetime is rejected after 600 seconds.
- [ ] Refresh token with 7-day lifetime is rejected after 604800 seconds.
- [ ] Email verification token is rejected after 86400 seconds (24 hours).
- [ ] Password-reset token is rejected after 3600 seconds (1 hour).

### Sensitive Data
- [ ] No password (plain text or hash) appears in any log line during test execution.
- [ ] No JWT or refresh token raw value appears in any log line during test execution.
- [ ] Error responses for authentication failures do not reveal whether the email is registered.

---

## Edge Cases

- [ ] Registering with a mixed-case email (e.g. `User@Example.COM`) normalizes to lowercase before storage. A second registration with the same email in any case is rejected.
- [ ] Verifying an email after the token has been resent: only the most recent token is valid; the old token returns `400`.
- [ ] Requesting a password reset twice in quick succession: only the most recent token is valid.
- [ ] A refresh token used exactly at its expiry boundary (`expires_at = now()`) is rejected.
- [ ] A token refresh issued during an ongoing request is not disrupted by a concurrent rotation of the same token (transaction isolation).

---

## Test Naming Convention

Follow the existing project convention:
- Unit test files: `<Subject>Test.java` (e.g. `JwtServiceTest.java`)
- Integration test files: `<Subject>IntegrationTest.java` (e.g. `AuthLoginIntegrationTest.java`)
- Test method names: descriptive camelCase sentences (e.g. `rejectsLoginWithWrongPassword`, `returnsUnauthorizedForExpiredToken`, `revokesEntireTokenFamilyOnReuse`)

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
