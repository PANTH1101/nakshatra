import { Link, Navigate, Outlet, useLocation } from "react-router-dom";
import { Alert, Button, Card, Spinner } from "../components/index.js";
import { getPortalPathForRole } from "../utils/portal.js";
import { AUTH_STATUS } from "./authContextValue.js";
import { useAuth } from "./useAuth.js";

/**
 * Role-aware route guard.
 * Waits for boot session restoration (INITIALIZING) before redirecting,
 * and shows a recoverable retry view on temporary CHECK_FAILED errors.
 */
export function ProtectedRoute({ allowedRoles }) {
  const { user, status, sessionError, retrySession } = useAuth();
  const location = useLocation();

  if (status === AUTH_STATUS.INITIALIZING) {
    return (
      <div
        className="nk-container"
        style={{
          minHeight: "60vh",
          display: "flex",
          alignItems: "center",
          justifyContent: "center",
        }}
      >
        <Spinner size="lg" label="Restoring session" />
      </div>
    );
  }

  if (status === AUTH_STATUS.CHECK_FAILED) {
    return (
      <div className="nk-container" style={{ paddingBlock: "var(--space-12)" }}>
        <Card
          title="Unable to verify session"
          subtitle="Session restoration encountered a temporary issue."
        >
          <div className="nk-stack-sm">
            <Alert variant="warning">
              {sessionError?.message ||
                "We couldn't verify your session. Your login may still be active."}
            </Alert>
            <div className="nk-row">
              <Button variant="primary" size="sm" onClick={() => retrySession()}>
                Retry
              </Button>
              <Link to="/login" style={{ textDecoration: "none" }}>
                <Button variant="secondary" size="sm">
                  Sign in manually
                </Button>
              </Link>
            </div>
          </div>
        </Card>
      </div>
    );
  }

  if (status !== AUTH_STATUS.AUTHENTICATED || !user) {
    return <Navigate to="/login" state={{ from: location }} replace />;
  }

  if (allowedRoles && !allowedRoles.includes(user.role)) {
    return (
      <div className="nk-container" style={{ paddingBlock: "var(--space-12)" }}>
        <Card title="Access denied" subtitle="You do not have permission to view this portal.">
          <div className="nk-stack-sm">
            <Alert variant="danger">
              Signed in as {user.role}. Required role: {allowedRoles.join(", ")}.
            </Alert>
            <div>
              <Link to={getPortalPathForRole(user.role)} style={{ textDecoration: "none" }}>
                <Button variant="primary" size="sm">
                  Go to your portal
                </Button>
              </Link>
            </div>
          </div>
        </Card>
      </div>
    );
  }

  return <Outlet />;
}
