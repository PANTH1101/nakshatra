import { useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { Alert, Button, Input } from "../../components/index.js";
import { useAuth } from "../../app/useAuth.js";
import { normalizeApiError } from "../../services/errorNormalizer.js";
import { getPortalPathForRole } from "../../utils/portal.js";
import { PasswordField } from "./PasswordField.jsx";
import { validateEmail, validateLoginPassword } from "./authValidation.js";
import "./AuthPage.css";

export function LoginPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const { login } = useAuth();

  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [fieldErrors, setFieldErrors] = useState({});
  const [formError, setFormError] = useState("");
  const [logoutWarning, setLogoutWarning] = useState(
    () => location.state?.logoutWarning || ""
  );
  const [isSubmitting, setIsSubmitting] = useState(false);

  function validateForm() {
    const errors = {};
    const emailErr = validateEmail(email);
    const passwordErr = validateLoginPassword(password);
    if (emailErr) errors.email = emailErr;
    if (passwordErr) errors.password = passwordErr;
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
      const signedInUser = await login({
        email: email.trim(),
        password,
      });

      const defaultDestination = getPortalPathForRole(signedInUser.role);
      const requestedFrom = location.state?.from?.pathname;
      const canUseFrom =
        requestedFrom && requestedFrom.startsWith(defaultDestination);
      navigate(canUseFrom ? requestedFrom : defaultDestination, { replace: true });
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

  return (
    <div className="nk-auth-page">
      <div className="nk-auth-box">
        <header className="nk-auth-header">
          <p className="nk-eyebrow">Account Access</p>
          <h1 className="nk-auth-title">Sign in</h1>
          <p className="nk-auth-subtitle">
            Enter your credentials to access your Nakshatra workspace.
          </p>
        </header>

        <form className="nk-auth-form" onSubmit={handleSubmit} noValidate>
          {logoutWarning && !formError && (
            <Alert variant="warning" onClose={() => setLogoutWarning("")}>
              {logoutWarning}
            </Alert>
          )}

          {formError && (
            <Alert variant="danger" onClose={() => setFormError("")}>
              {formError}
            </Alert>
          )}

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
            error={fieldErrors.password}
            autoComplete="current-password"
            disabled={isSubmitting}
            required
          />

          <div className="nk-auth-row-between">
            <span className="nk-text-caption">
              Session secured with an HttpOnly cookie
            </span>
            <Link to="/forgot-password">Forgot password?</Link>
          </div>

          <Button type="submit" variant="primary" size="lg" fullWidth isLoading={isSubmitting}>
            Sign In
          </Button>
        </form>

        <footer className="nk-auth-footer">
          <span>New to Nakshatra?</span>
          <Link to="/register">Create an account</Link>
        </footer>
      </div>
    </div>
  );
}
