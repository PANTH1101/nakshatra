import { useEffect, useRef, useState } from "react";
import { Link, useLocation, useSearchParams } from "react-router-dom";
import { Alert, Button, Input, Spinner } from "../../components/index.js";
import { normalizeApiError } from "../../services/errorNormalizer.js";
import { resendVerificationRequest, verifyEmailRequest } from "./authApi.js";
import { validateEmail } from "./authValidation.js";
import "./AuthPage.css";

const VERIFY_STATE = {
  VERIFYING: "VERIFYING",
  SUCCESS: "SUCCESS",
  ERROR: "ERROR",
};

export function VerifyEmailPage() {
  const [searchParams] = useSearchParams();
  const rawToken = (searchParams.get("token") || "").trim();
  return rawToken ? <LinkVerification key={rawToken} rawToken={rawToken} /> : <CodeVerification />;
}

function CodeVerification() {
  const { state } = useLocation();
  const [email, setEmail] = useState(state?.email || "");
  const [code, setCode] = useState("");
  const [pending, setPending] = useState("");
  const [feedback, setFeedback] = useState(null);
  const [verified, setVerified] = useState(false);
  const lock = useRef(false);

  async function submit(event, resend = false) {
    event.preventDefault();
    if (lock.current) return;
    const normalizedEmail = email.trim();
    const error = validateEmail(normalizedEmail)
      || (!resend && !/^[0-9]{6}$/.test(code) ? "Enter the six-digit code from your email." : "");
    if (error) {
      setFeedback({ variant: "danger", message: error });
      return;
    }
    lock.current = true;
    setPending(resend ? "resend" : "verify");
    setFeedback(null);
    try {
      if (resend) {
        await resendVerificationRequest(normalizedEmail);
        setCode("");
        setFeedback({ variant: "info",
          message: "If your account is eligible, a code will be sent. If you just requested one, check your inbox or wait one minute before trying again." });
      } else {
        await verifyEmailRequest({ email: normalizedEmail, code });
        setCode("");
        setVerified(true);
      }
    } catch (failure) {
      setFeedback({ variant: "danger", message: normalizeApiError(failure).message });
    } finally {
      setPending("");
      lock.current = false;
    }
  }

  return <div className="nk-auth-page">
    <div className="nk-auth-box">
      <header className="nk-auth-header">
        <h1 className="nk-auth-title">{verified ? "Email verified" : "Verify your email"}</h1>
        <p className="nk-auth-subtitle">{verified ? "Your account is now active."
          : "Enter the six-digit code from your email. It expires in 10 minutes."}</p>
      </header>
      {verified ? <Link to="/login" className="nk-btn nk-btn--primary nk-btn--lg nk-btn--full">Continue to Sign In</Link>
        : <form className="nk-auth-form" onSubmit={submit} noValidate>
          {feedback && <Alert variant={feedback.variant}>{feedback.message}</Alert>}
          <Input label="Email" type="email" value={email} autoComplete="email" disabled={!!pending}
            onChange={event => setEmail(event.target.value)} required />
          <Input label="Verification code" value={code} inputMode="numeric" autoComplete="one-time-code"
            maxLength={6} disabled={!!pending} onChange={event => setCode(event.target.value.replace(/[^0-9]/g, ""))} required />
          <Button type="submit" fullWidth isLoading={pending === "verify"} disabled={!!pending}>Verify email</Button>
          <Button variant="secondary" fullWidth isLoading={pending === "resend"} disabled={!!pending}
            onClick={event => submit(event, true)}>Send a new code</Button>
          <Link to="/login">Back to Sign In</Link>
        </form>}
    </div>
  </div>;
}

function LinkVerification({ rawToken }) {

  const [state, setState] = useState(VERIFY_STATE.VERIFYING);
  const [message, setMessage] = useState("");

  const submittedTokenRef = useRef(null);
  const isMountedRef = useRef(true);

  useEffect(() => {
    isMountedRef.current = true;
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
            <Link to="/login" className="nk-btn nk-btn--primary nk-btn--lg nk-btn--full">Continue to Sign In</Link>
          </div>
        )}

        {state === VERIFY_STATE.ERROR && (
          <div className="nk-verify-notice">
            <Alert variant="danger">{message}</Alert>
            <Link to="/verify-email">Request a verification code</Link>
            <Link to="/login" className="nk-btn nk-btn--secondary nk-btn--lg nk-btn--full">Back to Sign In</Link>
          </div>
        )}
      </div>
    </div>
  );
}
