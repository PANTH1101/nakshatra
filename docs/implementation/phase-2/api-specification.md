# Phase 2 API Specification

All responses follow the standard `ApiResponse<T>` envelope:

```json
{
  "success": true | false,
  "message": "string",
  "data": { ... } | null,
  "timestamp": "2025-01-01T00:00:00Z",
  "errors": [ { "field": "string", "message": "string" } ]
}
```

`errors` is omitted when empty. `data` is omitted when null.

Base path: `/api/v1/auth`

---

## POST /api/v1/auth/register

**Description:** Register a new user account. Creates the user with status `PENDING_VERIFICATION` and sends a verification email.

**Auth required:** No

**Rate limit:** 10 registration attempts per IP per hour (OD-11)

**Request body:**
```json
{
  "email": "user@example.com",
  "password": "s3cur3P@ssw0rd",
  "role": "APPLICANT"
}
```

| Field | Type | Constraints |
|---|---|---|
| `email` | string | Required, valid email format. Normalized to lowercase before storage. |
| `password` | string | Required. Minimum length to be confirmed during Milestone 2.2 implementation. |
| `role` | string | Required. One of: `APPLICANT`, `RECRUITER`. `ADMIN` is not self-assignable. |

**Success response — 201 Created:**
```json
{
  "success": true,
  "message": "Registration successful. Please check your email to verify your account.",
  "data": {
    "userId": 42,
    "email": "user@example.com",
    "role": "APPLICANT",
    "status": "PENDING_VERIFICATION"
  },
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies set:** None

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Validation failure (missing field, invalid email format, password too short) |
| 400 | Email already registered |
| 400 | Role `ADMIN` supplied |
| 429 | Rate limit exceeded |

**Notes:**
- No access token or refresh cookie is returned. The account is not usable until email verification is complete (OD-9).
- A verification token is created and stored (hashed) in `app.email_verification_tokens`; the email is sent via the SMTP abstraction (OD-6).

---

## POST /api/v1/auth/login

**Description:** Authenticate with email and password. Issues a JWT access token (in response body) and a refresh token (HttpOnly cookie).

**Auth required:** No

**Rate limit:** Login failure tracking per account: 5 failed attempts within 15 minutes → 15-minute temporary lockout. Counter resets on success. (OD-11)

**Request body:**
```json
{
  "email": "user@example.com",
  "password": "s3cur3P@ssw0rd"
}
```

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Login successful.",
  "data": {
    "accessToken": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
    "tokenType": "Bearer",
    "expiresIn": 600
  },
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies set on success:**

| Cookie | Value | Attributes |
|---|---|---|
| `refresh_token` | Raw refresh token (7-day expiry) | `HttpOnly; Secure` (production); `SameSite=Strict` (or `Lax` — confirm during implementation); `Path=/api/v1/auth/refresh` |

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Validation failure (missing field) |
| 401 | Invalid credentials, unverified account, or suspended account — all return the same generic message to prevent enumeration |
| 429 | Account temporarily locked (5 failed attempts within 15 minutes) — message is generic; does not confirm whether the account exists |

**Notes (OD-1, OD-2, OD-5, OD-9 — CONFIRMED):**
- `expiresIn` is exactly 600 seconds (10 minutes).
- The refresh token is delivered as an `HttpOnly Secure` cookie only. It is never included in the response body.
- `PENDING_VERIFICATION` and `SUSPENDED` accounts are rejected with the same generic `401` message as an invalid password — no status disclosure.
- The access token contains claims: `sub` (user ID), `role`, `exp`. It is stateless and not stored server-side.

---

## POST /api/v1/auth/refresh

**Description:** Exchange a valid refresh token (from cookie) for a new access token. The old refresh token is revoked and a new one is issued (rotation). (OD-3)

**Auth required:** No. The `refresh_token` HttpOnly cookie is the credential.

**Rate limit:** 20 refresh attempts per session per hour (OD-11)

**Request body:** None. The refresh token is read exclusively from the `refresh_token` cookie.

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Token refreshed.",
  "data": {
    "accessToken": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
    "tokenType": "Bearer",
    "expiresIn": 600
  },
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies set on success:**

| Cookie | Value | Attributes |
|---|---|---|
| `refresh_token` | New raw refresh token (new 7-day expiry) | `HttpOnly; Secure` (production); `SameSite=Strict` (or `Lax`); `Path=/api/v1/auth/refresh` |

**Error responses:**

| Status | Condition |
|---|---|
| 401 | No refresh cookie present |
| 401 | Refresh token not found |
| 401 | Refresh token expired |
| 401 | Refresh token revoked |
| 401 | Reuse detection: token was already replaced — entire token family is revoked; user must re-authenticate |
| 429 | Rate limit exceeded |

**Notes (OD-3, OD-4, OD-5 — CONFIRMED):**
- Rotation is atomic: the old token is revoked and the new token is issued in a single `@Transactional` call.
- The old token's `replaced_by_token_id` is set to the new token's ID before the old token's `revoked_at` is set.
- Reuse detection: if the presented token already has `replaced_by_token_id` set (it has been rotated before), the entire token family is revoked and `401` is returned.
- The new refresh token is sent as a cookie only — never in the response body.
- CSRF is mitigated by the `SameSite` cookie attribute; no separate CSRF token is required.

---

## POST /api/v1/auth/logout

**Description:** Revoke the current refresh token and clear the refresh cookie.

**Auth required:** Yes (valid JWT access token via `Authorization: Bearer` header)

**Request body:** None. The refresh token is read from the `refresh_token` HttpOnly cookie.

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Logged out successfully.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies cleared on success:**

| Cookie | Action |
|---|---|
| `refresh_token` | Cleared (Max-Age=0, same path and domain attributes) |

**Error responses:**

| Status | Condition |
|---|---|
| 401 | Missing or invalid JWT access token |

**Notes:**
- If the refresh cookie is absent or the token is already revoked, the logout still returns `200 OK` and clears the cookie — idempotent behavior.
- The access token cannot be revoked server-side (stateless JWT); the client discards it from memory.

---

## POST /api/v1/auth/verify-email

**Description:** Verify a user's email address using the token sent during registration.

**Auth required:** No

**Request body:**
```json
{
  "token": "abc123xyz"
}
```

| Field | Type | Constraints |
|---|---|---|
| `token` | string | Required, non-blank raw verification token. |

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Email verified successfully. You can now log in.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies set:** None

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Token not found |
| 400 | Token already used (`used_at` is not null) |
| 400 | Token expired (`expires_at` < now) |

**Notes (OD-9 — CONFIRMED):**
- On success: user status transitions from `PENDING_VERIFICATION` to `ACTIVE`; token's `used_at` is set to current timestamp.
- Verification tokens expire 24 hours after creation.
- Error messages do not reveal whether the token was invalid vs. expired vs. already used (use a single generic message or distinct messages — confirm during implementation; distinct messages are acceptable here since the email is not at risk of enumeration from the token).

---

## POST /api/v1/auth/resend-verification

**Description:** Resend the email verification link to the given address.

**Auth required:** No

**Rate limit:** 3 resend attempts per account per hour (OD-11)

**Request body:**
```json
{
  "email": "user@example.com"
}
```

**Success response — 200 OK:**

> Always returns `200 OK` regardless of whether the email is registered, to prevent enumeration (OD-11).

```json
{
  "success": true,
  "message": "If this email is registered and not yet verified, a new verification email has been sent.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies set:** None

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Validation failure (missing or invalid email) |
| 429 | Rate limit exceeded |

**Notes (OD-9 — CONFIRMED):**
- If the email is registered and status is `PENDING_VERIFICATION`: all existing unused (`used_at IS NULL`) tokens for that user are marked used, a new token is created, and the verification email is sent.
- If the email is not registered or the account is already `ACTIVE`: no action taken, but response is still `200 OK`.

---

## POST /api/v1/auth/forgot-password

**Description:** Request a password-reset email.

**Auth required:** No

**Rate limit:** 3 password-reset requests per account per hour (OD-11)

**Request body:**
```json
{
  "email": "user@example.com"
}
```

**Success response — 200 OK:**

> Always returns `200 OK` to prevent enumeration (OD-11).

```json
{
  "success": true,
  "message": "If this email is registered, a password-reset link has been sent.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies set:** None

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Validation failure (missing or invalid email) |
| 429 | Rate limit exceeded |

**Notes:**
- If the email is registered and belongs to an `ACTIVE`, email-verified account: any existing unused password-reset token for that user is invalidated (`used_at` set), a new token is created (30-minute expiry), and the reset email is sent.
- If the email is not registered, unverified, or suspended: no action taken; response is still `200 OK`.

---

## POST /api/v1/auth/reset-password

**Description:** Complete a password reset using the token from the reset email.

**Auth required:** No

**Request body:**
```json
{
  "token": "rawResetTokenFromEmail",
  "newPassword": "n3wS3cur3P@ssw0rd"
}
```

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Password reset successfully. Please log in with your new password.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Cookies set:** None. Any existing refresh cookie from the user's browser is invalidated because all server-side refresh tokens are revoked.

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Token not found |
| 400 | Token already used |
| 400 | Token expired (30-minute window) |
| 400 | New password fails validation |

**Notes:**
- On success: the user's `password_hash` is updated with the new BCrypt hash; the token's `used_at` is set; all active `app.refresh_tokens` for that user are revoked (`revoked_at` set). Performed atomically in one `@Transactional` call.
- After reset, the user must log in again — no automatic session is established.

---

## GET /api/v1/auth/oauth2/google (Milestone 2.8)

**Description:** Initiate Google OAuth2 login flow. Implemented in Milestone 2.8 after Milestones 2.1–2.5 are complete.

**Auth required:** No

**Flow:**
1. Browser is redirected to Google's OAuth2 consent screen.
2. Google redirects to the configured callback URL.
3. On success, a Nakshatra JWT (10-min access token + 7-day refresh cookie) is issued using the same mechanisms as password login.

**Success (after OAuth2 callback):**
- New user: account is created with `ACTIVE` status (Google has verified the email), `password_hash = null`, and role `APPLICANT` (default for OAuth2 registration — confirm during implementation).
- Existing user with matching verified email: account is linked after confirming that Google's email claim is marked as verified by Google. Requires explicit user confirmation if linking to a password-based account.
- Existing user with matching **unverified** email claim: linking is refused. Never auto-link on an unverified email claim.

**Response after callback:**
- Access token returned in body (same `LoginResponse` structure as password login).
- Refresh token set as `HttpOnly Secure` cookie (same attributes as password login).

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Google email claim is unverified — linking refused |
| 401 | OAuth2 flow failed or was cancelled |

**Notes (OD-7 — CONFIRMED):**
- Google client ID and secret are loaded from environment variables only — never hardcoded.
- OAuth2-only accounts have `password_hash = null`; they cannot log in via the password endpoint.
- The same RBAC roles and account status model applies to OAuth2 users as to password-auth users.

---

## Common Error Response Format

All errors follow this structure:

```json
{
  "success": false,
  "message": "Human-readable error summary",
  "errors": [
    { "field": "email", "message": "must not be blank" }
  ],
  "timestamp": "2025-01-01T00:00:00Z"
}
```

`errors` is included for validation failures with field attribution. For authentication or business-rule errors (wrong credentials, rate limits, etc.), `errors` is omitted and only `message` is set. The message is always generic — it never reveals whether an email exists, an account is locked, or which specific credential was wrong (OD-11).
