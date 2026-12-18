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

**Description:** Register a new user account.

**Auth required:** No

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
| `email` | string | Required, valid email format |
| `password` | string | Required, minimum length TBD (resolve before implementation) |
| `role` | string | Required, one of: `APPLICANT`, `RECRUITER` |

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

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Validation failure (missing field, invalid email, weak password) |
| 400 | Email already registered |

**Notes:**
- Password minimum length and complexity rules are not finalized.
- `ADMIN` role cannot be self-assigned at registration.

---

## POST /api/v1/auth/login

**Description:** Authenticate with email and password; receive a JWT access token.

**Auth required:** No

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
    "refreshToken": "dGhpcyBpcyBhIHJlZnJlc2ggdG9rZW4...",
    "tokenType": "Bearer",
    "expiresIn": 3600
  },
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Notes:**
- `expiresIn` is in seconds. Actual value depends on OD-1.
- If OD-5 resolves to HttpOnly cookie, `accessToken` and `refreshToken` may be delivered as cookies instead of (or in addition to) the response body.
- `refreshToken` is included here but its exact delivery mechanism depends on OD-5.

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Validation failure (missing field) |
| 401 | Invalid email or password |
| 401 | Account not verified (if OD-9 resolves to: unverified users cannot log in) |
| 401 | Account suspended or deactivated |

---

## POST /api/v1/auth/refresh

**Description:** Exchange a valid refresh token for a new access token (and optionally a new refresh token).

**Auth required:** No (the refresh token itself is the credential)

**Request body:**
```json
{
  "refreshToken": "dGhpcyBpcyBhIHJlZnJlc2ggdG9rZW4..."
}
```

> If OD-5 resolves to HttpOnly cookie transport, the refresh token may be read from a cookie instead of the request body.

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Token refreshed.",
  "data": {
    "accessToken": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
    "refreshToken": "bmV3UmVmcmVzaFRva2Vu...",
    "tokenType": "Bearer",
    "expiresIn": 3600
  },
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Notes:**
- `refreshToken` in the response is a new token if rotation (OD-3) is enabled; it may be omitted if the same token is reused.

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Missing refresh token |
| 401 | Refresh token expired |
| 401 | Refresh token revoked |
| 401 | Refresh token not found |

---

## POST /api/v1/auth/logout

**Description:** Revoke the current refresh token, ending the session.

**Auth required:** Yes (valid JWT access token)

**Request body:**
```json
{
  "refreshToken": "dGhpcyBpcyBhIHJlZnJlc2ggdG9rZW4..."
}
```

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Logged out successfully.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Error responses:**

| Status | Condition |
|---|---|
| 401 | Missing or invalid access token |
| 400 | Refresh token not found or already revoked |

---

## GET /api/v1/auth/verify-email

**Description:** Verify a user's email address using the token sent during registration.

**Auth required:** No

**Query parameter:** `token` (string, required) — the raw verification token from the email link.

**Example:** `GET /api/v1/auth/verify-email?token=abc123xyz`

**Success response — 200 OK:**
```json
{
  "success": true,
  "message": "Email verified successfully. You can now log in.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Token not found |
| 400 | Token already used |
| 400 | Token expired |

---

## POST /api/v1/auth/resend-verification

**Description:** Resend the email verification email to the given address.

**Auth required:** No

**Request body:**
```json
{
  "email": "user@example.com"
}
```

**Success response — 200 OK:**

> Always returns 200 regardless of whether the email is registered, to prevent user enumeration.

```json
{
  "success": true,
  "message": "If this email is registered and not yet verified, a new verification email has been sent.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

**Notes:**
- Any existing unused verification token for the user is invalidated before the new one is issued.
- If the account is already `ACTIVE`, no email is sent.

---

## POST /api/v1/auth/forgot-password

**Description:** Request a password-reset email.

**Auth required:** No

**Request body:**
```json
{
  "email": "user@example.com"
}
```

**Success response — 200 OK:**

> Always returns 200 to prevent user enumeration.

```json
{
  "success": true,
  "message": "If this email is registered, a password-reset link has been sent.",
  "timestamp": "2025-01-01T00:00:00Z"
}
```

---

## POST /api/v1/auth/reset-password

**Description:** Complete a password reset using the token from the reset email.

**Auth required:** No

**Request body:**
```json
{
  "token": "resetTokenFromEmail",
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

**Error responses:**

| Status | Condition |
|---|---|
| 400 | Token not found |
| 400 | Token already used |
| 400 | Token expired |
| 400 | New password fails validation |

---

## GET /api/v1/auth/oauth2/google (Optional — Milestone 2.8)

**Description:** Initiate Google OAuth2 login flow. Depends on OD-7 being resolved.

**Auth required:** No

**Flow:** Redirects the browser to Google's OAuth2 consent screen. Google redirects back to a configured callback URL. On success, a Nakshatra JWT is issued.

**Success (after callback):** Redirect to frontend with JWT, or return `LoginResponse` JSON depending on OD-5.

**Notes:**
- The exact callback URL and response mechanism depend on OD-5 and frontend integration decisions.
- Specification will be detailed when OD-7 is resolved.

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

`errors` is included for validation failures; it is omitted for authentication or business-rule errors where field attribution is not applicable.
