const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const PASSWORD_COMPLEXITY_REGEX = /^(?=.*[a-z])(?=.*[A-Z])(?=.*\d)(?=.*[^A-Za-z0-9]).+$/;
const MIN_PASSWORD_BYTES = 8;
const MAX_PASSWORD_BYTES = 72;

export function validateEmail(email) {
  const trimmed = (email || "").trim();
  if (!trimmed) {
    return "Email is required.";
  }
  if (trimmed.length > 255) {
    return "Email must not exceed 255 characters.";
  }
  if (!EMAIL_REGEX.test(trimmed)) {
    return "Enter a valid email address.";
  }
  return "";
}

export function validateLoginPassword(password) {
  if (!password || !password.trim()) {
    return "Password is required.";
  }
  return "";
}

/**
 * Matches backend ValidPasswordValidator rules (8-72 UTF-8 bytes + complexity).
 */
export function validateRegistrationPassword(password) {
  if (!password || !password.trim()) {
    return "Password is required.";
  }
  const utf8Bytes = new TextEncoder().encode(password).length;
  if (utf8Bytes < MIN_PASSWORD_BYTES) {
    return "Password must be at least 8 bytes long.";
  }
  if (utf8Bytes > MAX_PASSWORD_BYTES) {
    return "Password must not exceed 72 UTF-8 bytes.";
  }
  if (!PASSWORD_COMPLEXITY_REGEX.test(password)) {
    return "Include uppercase, lowercase, a number, and a special character.";
  }
  return "";
}
