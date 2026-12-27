import { Link, Outlet, useLocation } from "react-router-dom";
import { AUTH_STATUS } from "../app/authContextValue.js";
import { useAuth } from "../app/useAuth.js";
import { Alert, Button } from "../components/index.js";
import { getPortalPathForRole } from "../utils/portal.js";
import { NavigationMenu, Wordmark } from "./Navigation.jsx";
import "./PublicLayout.css";

function Sections() {
  return (
    <>
      <Link to="/jobs">Browse jobs</Link>
      <Link to="/#applicants">For Applicants</Link>
      <Link to="/#recruiters">For Recruiters</Link>
      <Link to="/#about">About</Link>
    </>
  );
}

export function PublicLayout() {
  const { isAuthenticated, user, status, sessionError, retrySession } = useAuth();
  const portalPath = getPortalPathForRole(user?.role);
  const checking = status === AUTH_STATUS.INITIALIZING;
  const { pathname } = useLocation();
  const accountAction = isAuthenticated
    ? <Link className="nk-btn nk-btn--primary nk-btn--md" to={user?.role === "RECRUITER" ? "/recruiter/jobs" : portalPath}>{user?.role === "RECRUITER" ? "My Jobs" : "Open workspace"}</Link>
    : <Link className="nk-btn nk-btn--primary nk-btn--md" to="/register">Get started</Link>;

  return (
    <div className="public-shell">
      <a className="nk-skip" href="#main">Skip to content</a>
      <header className="site-header">
        <div className="public-width site-header-inner">
          <Wordmark />
          <nav className="site-links" aria-label="Public navigation"><Sections /></nav>
          <div className="site-actions">
            {!checking && !isAuthenticated &&
              <Link className="nk-btn nk-btn--secondary nk-btn--md" to="/login">Sign in</Link>}
            {!checking && <div className="wide-action">{accountAction}</div>}
            <NavigationMenu label="Navigation" breakpoint={1024}>
              <nav className="drawer-links" aria-label="Public navigation">
                <Sections />
                {!checking && accountAction}
              </nav>
            </NavigationMenu>
          </div>
        </div>
      </header>

      {status === AUTH_STATUS.CHECK_FAILED && (
        <div className="public-width session-notice">
          <Alert variant="warning">
            <div className="nk-row">
              <span>{sessionError?.message || "We couldn’t verify your session. You may still be signed in."}</span>
              <Button variant="secondary" size="sm" onClick={() => retrySession()}>Retry</Button>
            </div>
          </Alert>
        </div>
      )}
      <main className="public-content" id="main" tabIndex={-1}>
        <Outlet />
      </main>
      <footer className="site-footer">
        <div className="public-width footer-inner">
          <Wordmark />
          <nav aria-label="Footer navigation">
            {pathname !== "/" && <Link to="/">Home</Link>}
            <Link to="/applicant">Applicant</Link>
            <Link to="/recruiter">Recruiter</Link>
            <Link to="/admin">Admin</Link>
          </nav>
        </div>
      </footer>
    </div>
  );
}
