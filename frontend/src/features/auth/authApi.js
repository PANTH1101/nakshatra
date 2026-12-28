import { apiClient } from "../../services/apiClient.js";

/**
 * POST /api/v1/auth/login
 * Starts a persistent session and returns the signed-in user.
 */
export async function loginRequest({ email, password }) {
  const response = await apiClient.post("/api/v1/auth/login", {
    email,
    password,
  });
  return response.data;
}

/**
 * POST /api/v1/auth/register
 * Returns RegisterResponse ({ userId, email, role, status }).
 */
export async function registerRequest({ email, password, role }) {
  const response = await apiClient.post("/api/v1/auth/register", {
    email,
    password,
    role,
  });
  return response.data;
}

/**
 * POST /api/v1/auth/logout
 * Invalidates the current session.
 */
export async function logoutRequest() {
  const response = await apiClient.post("/api/v1/auth/logout");
  return response.data;
}

export async function currentUserRequest() {
  const response = await apiClient.get("/api/v1/auth/me");
  return response.data;
}

/**
 * POST /api/v1/auth/verify-email
 * Validates a one-time email verification token and activates the user account.
 */
export async function verifyEmailRequest(verification) {
  const response = await apiClient.post("/api/v1/auth/verify-email", verification);
  return response.data;
}

export async function resendVerificationRequest(email) {
  const response = await apiClient.post("/api/v1/auth/resend-verification", { email });
  return response.data;
}
