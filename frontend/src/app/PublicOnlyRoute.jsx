import { Navigate, Outlet, useLocation } from "react-router-dom";
import { Spinner } from "../components/index.js";
import { getPortalPathForRole } from "../utils/portal.js";
import { AUTH_STATUS } from "./authContextValue.js";
import { useAuth } from "./useAuth.js";

/**
 * Redirects already-authenticated users away from guest-only pages (/login, /register)
 * to their role-specific portal once session restoration completes.
 * Allows rendering guest routes if CHECK_FAILED occurs so manual sign-in remains accessible.
 */
export function PublicOnlyRoute() {
  const { state } = useLocation();
  const { status, user } = useAuth();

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
        <Spinner size="lg" label="Checking session" />
      </div>
    );
  }

  if (status === AUTH_STATUS.AUTHENTICATED && user?.role) {
    // Session restoration can win the race with the login form's navigation.
    const from = state?.from?.pathname;
    const applying = user.role === "APPLICANT" && typeof from === "string" &&
      /^\/applicant\/jobs\/[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}\/apply$/i.test(from);
    return <Navigate to={applying ? from : getPortalPathForRole(user.role)} replace />;
  }

  return <Outlet />;
}
