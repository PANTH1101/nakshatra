import { useEffect, useRef, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { Alert, Button, Spinner } from "../../components/index.js";
import { normalizeApiError } from "../../services/errorNormalizer.js";
import { verifyEmailRequest } from "./authApi.js";
import "./AuthPage.css";

const VERIFY_STATE = {
  VERIFYING: "VERIFYING",
  SUCCESS: "SUCCESS",
  ERROR: "ERROR",
};

export function VerifyEmailPage() {
  const [searchParams] = useSearchParams();
  const rawToken = (searchParams.get("token") || "").trim();

  const [state, setState] = useState(() =>
    rawToken ? VERIFY_STATE.VERIFYING : VERIFY_STATE.ERROR
  );
  const [message, setMessage] = useState(() =>
    rawToken ? "" : "Verification token is missing from the link."
  );

  const submittedTokenRef = useRef(null);
  const isMountedRef = useRef(true);

  useEffect(() => {
    isMountedRef.current = true;
    if (!rawToken) {
      return () => {
        isMountedRef.current = false;
      };
    }
    if (submittedTokenRef.current === rawToken) {
      return () => {
        isMountedRef.current = false;
      };
    }
    submittedTokenRef.current = rawToken;

    (async () => {
      try {
        const envelope = await verifyEmailRequest({ token: rawToken });
        if (!isMountedRef.current) return;
        setState(VERIFY_STATE.SUCCESS);
        setMessage(
          envelope?.message || "Email verified successfully. You can now log in."
        );
      } catch (error) {
        if (!isMountedRef.current) return;
        const normalized = normalizeApiError(error);
        setState(VERIFY_STATE.ERROR);
        setMessage(normalized.message);
      }
    })();

    return () => {
      isMountedRef.current = false;
    };
  }, [rawToken]);

  return (
    <div className="nk-auth-page">
      <div className="nk-auth-box">
        <header className="nk-auth-header">
          <p className="nk-eyebrow">Email Verification</p>
          <h1 className="nk-auth-title">
            {state === VERIFY_STATE.SUCCESS
              ? "Email verified"
              : state === VERIFY_STATE.ERROR
                ? "Verification failed"
                : "Verifying email"}
          </h1>
          <p className="nk-auth-subtitle">
            {state === VERIFY_STATE.VERIFYING
              ? "Confirming your verification link."
              : state === VERIFY_STATE.SUCCESS
                ? "Your Nakshatra account is now active."
                : "We could not complete your email verification."}
          </p>
        </header>

        {state === VERIFY_STATE.VERIFYING && (
          <div className="nk-row" style={{ paddingBlock: "var(--space-4)" }}>
            <Spinner size="md" label="Verifying email" />
            <span className="nk-text-muted">Verifying your email address...</span>
          </div>
        )}

        {state === VERIFY_STATE.SUCCESS && (
          <div className="nk-verify-notice">
            <Alert variant="success">{message}</Alert>
            <Link to="/login" style={{ textDecoration: "none" }}>
              <Button variant="primary" size="lg" fullWidth>
                Continue to Sign In
              </Button>
            </Link>
          </div>
        )}

        {state === VERIFY_STATE.ERROR && (
          <div className="nk-verify-notice">
            <Alert variant="danger">{message}</Alert>
            <Link to="/login" style={{ textDecoration: "none" }}>
              <Button variant="secondary" size="lg" fullWidth>
                Back to Sign In
              </Button>
            </Link>
          </div>
        )}
      </div>
    </div>
  );
}
