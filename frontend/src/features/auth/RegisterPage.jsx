import { useState } from "react";
import { Link } from "react-router-dom";
import { Alert, Button, Input } from "../../components/index.js";
import { normalizeApiError } from "../../services/errorNormalizer.js";
import { registerRequest } from "./authApi.js";
import { PasswordField } from "./PasswordField.jsx";
import { validateEmail, validateRegistrationPassword } from "./authValidation.js";
import "./AuthPage.css";

const ALLOWED_ROLES = [
  { value: "APPLICANT", label: "Applicant" },
  { value: "RECRUITER", label: "Recruiter" },
];

export function RegisterPage() {
  const [role, setRole] = useState("APPLICANT");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [fieldErrors, setFieldErrors] = useState({});
  const [formError, setFormError] = useState("");
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [registeredData, setRegisteredData] = useState(null);

  function validateForm() {
    const errors = {};
    const emailErr = validateEmail(email);
    const passwordErr = validateRegistrationPassword(password);
    if (emailErr) errors.email = emailErr;
    if (passwordErr) errors.password = passwordErr;
    if (!confirmPassword) {
      errors.confirmPassword = "Please confirm your password.";
    } else if (password !== confirmPassword) {
      errors.confirmPassword = "Passwords do not match.";
    }
    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  }

  async function handleSubmit(event) {
    event.preventDefault();
    setFormError("");
    if (!validateForm()) {
      return;
    }

    setIsSubmitting(true);
    try {
      const envelope = await registerRequest({
        email: email.trim(),
        password,
        role,
      });
      setRegisteredData(
        envelope?.data || {
          email: email.trim().toLowerCase(),
          role,
          status: "PENDING_VERIFICATION",
        }
      );
    } catch (error) {
      const normalized = normalizeApiError(error);
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors(normalized.fieldErrors);
      }
      setFormError(normalized.message);
    } finally {
      setIsSubmitting(false);
    }
  }

  if (registeredData) {
    return (
      <div className="nk-auth-page">
        <div className="nk-auth-box">
          <header className="nk-auth-header">
            <p className="nk-eyebrow">Verification Required</p>
            <h1 className="nk-auth-title">Check your email</h1>
            <p className="nk-auth-subtitle">
              Your {registeredData.role === "RECRUITER" ? "recruiter" : "applicant"} account
              has been created and is awaiting email verification.
            </p>
          </header>

          <div className="nk-verify-notice">
            <div className="nk-verify-notice__email">{registeredData.email}</div>

            <Alert variant="info">
              We sent a one-time verification link to your inbox. Verify your email address
              before signing in.
            </Alert>

            <Link to="/login" style={{ textDecoration: "none" }}>
              <Button variant="primary" size="lg" fullWidth>
                Continue to Sign In
              </Button>
            </Link>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="nk-auth-page">
      <div className="nk-auth-box">
        <header className="nk-auth-header">
          <p className="nk-eyebrow">Create Account</p>
          <h1 className="nk-auth-title">Join Nakshatra</h1>
          <p className="nk-auth-subtitle">
            Choose your workspace role and register with your email address.
          </p>
        </header>

        <form className="nk-auth-form" onSubmit={handleSubmit} noValidate>
          {formError && (
            <Alert variant="danger" onClose={() => setFormError("")}>
              {formError}
            </Alert>
          )}

          <div className="nk-role-group">
            <span className="nk-role-group__label" id="register-role-label">
              Account type
            </span>
            <div
              className="nk-role-toggle"
              role="radiogroup"
              aria-labelledby="register-role-label"
            >
              {ALLOWED_ROLES.map((option) => {
                const active = role === option.value;
                return (
                  <button
                    key={option.value}
                    type="button"
                    role="radio"
                    aria-checked={active}
                    className={`nk-role-toggle__btn ${active ? "nk-role-toggle__btn--active" : ""}`.trim()}
                    onClick={() => setRole(option.value)}
                    disabled={isSubmitting}
                  >
                    {option.label}
                  </button>
                );
              })}
            </div>
          </div>

          <Input
            type="email"
            label="Email"
            value={email}
            onChange={(e) => {
              setEmail(e.target.value);
              if (fieldErrors.email) {
                setFieldErrors((prev) => ({ ...prev, email: "" }));
              }
            }}
            onBlur={() => {
              const err = validateEmail(email);
              if (err) setFieldErrors((prev) => ({ ...prev, email: err }));
            }}
            error={fieldErrors.email}
            autoComplete="email"
            placeholder="name@company.com"
            disabled={isSubmitting}
            required
          />

          <PasswordField
            label="Password"
            value={password}
            onChange={(e) => {
              setPassword(e.target.value);
              if (fieldErrors.password) {
                setFieldErrors((prev) => ({ ...prev, password: "" }));
              }
            }}
            onBlur={() => {
              const err = validateRegistrationPassword(password);
              if (err) setFieldErrors((prev) => ({ ...prev, password: err }));
            }}
            error={fieldErrors.password}
            hint="8–72 bytes with uppercase, lowercase, number, and symbol."
            autoComplete="new-password"
            disabled={isSubmitting}
            required
          />

          <PasswordField
            label="Confirm password"
            value={confirmPassword}
            onChange={(e) => {
              setConfirmPassword(e.target.value);
              if (fieldErrors.confirmPassword) {
                setFieldErrors((prev) => ({ ...prev, confirmPassword: "" }));
              }
            }}
            onBlur={() => {
              if (confirmPassword && password !== confirmPassword) {
                setFieldErrors((prev) => ({
                  ...prev,
                  confirmPassword: "Passwords do not match.",
                }));
              }
            }}
            error={fieldErrors.confirmPassword}
            autoComplete="new-password"
            disabled={isSubmitting}
            required
          />

          <Button type="submit" variant="primary" size="lg" fullWidth isLoading={isSubmitting}>
            Create Account
          </Button>
        </form>

        <footer className="nk-auth-footer">
          <span>Already have an account?</span>
          <Link to="/login">Sign in</Link>
        </footer>
      </div>
    </div>
  );
}
