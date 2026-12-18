# Phase 2 Scope — Authentication and User Management

## In Scope

### User Registration
- A new user can register with an email address, password, and role selection.
- Roles available at registration: `APPLICANT`, `RECRUITER`. (The `ADMIN` role is not self-assignable — see OD-10 for provisioning.)
- The password is hashed with BCrypt before storage. The plain-text password is never persisted or logged.
- Duplicate email addresses are rejected with a clear error response.
- Registration creates a user with status `PENDING_VERIFICATION` and triggers the email verification flow.

### Email Verification
- After registration, the system sends a time-limited verification token to the registered email address.
- The user clicks the link (or submits the token) to activate their account.
- Resend of the verification email is supported.
- Token expiry and single-use enforcement are required.

### Login and JWT
- A registered user can log in with email and password.
- On successful login, the system issues a JWT access token (and a refresh token).
- The access-token lifetime, transport mechanism, and refresh-token details are governed by OD-1 through OD-5.

### Spring Security and Role-Based Access Control
- Spring Security is added to the project in this phase.
- All existing endpoints (`/actuator/health`, `/swagger-ui.html`, `/v3/api-docs`) remain publicly accessible.
- All future business endpoints are secured by default.
- Role-based access control is enforced via `@PreAuthorize` or `SecurityConfig` rules.
- Three roles: `APPLICANT`, `RECRUITER`, `ADMIN`.

### Refresh-Token Management
- Refresh tokens allow clients to obtain a new access token without re-authenticating.
- Refresh tokens can be revoked (logout).
- Rotation policy and storage are governed by OD-3 and OD-4.

### Password Reset
- A user can request a password reset by providing their email address.
- The system sends a time-limited reset token to that address.
- The user submits the token and new password to complete the reset.
- Tokens are single-use and expire after a defined period.

### Optional: Google OAuth2 Login (Milestone 2.8)
- If OD-7 is resolved with OAuth2 in scope, a user can authenticate via Google.
- OAuth2 users may have a null `password_hash` in the database.
- Account linking (same email already registered via password) must be handled.
- This milestone is explicitly optional and may be deferred beyond Phase 2.

## Explicit Exclusions

The following are **not part of Phase 2** and must not be implemented:

- Job listings, applications, interviews, offers, or any other business domain entity.
- Recruiter-specific or applicant-specific profile data beyond the `users` table (e.g. resume metadata, company profiles).
- File upload or MinIO integration (Phase 3).
- Admin panel UI or admin management endpoints beyond what Spring Security requires (Phase 12).
- Notifications or email beyond verification and password-reset emails (Phase 11).
- AI features of any kind (Phases 7–9).
- Frontend (React/Vite) implementation (Phases 13–14).
- pgvector, Spring AI, or Gemini dependencies.
- Multi-tenancy or organization management.
- Any schema change beyond `V2__auth_schema.sql`.
