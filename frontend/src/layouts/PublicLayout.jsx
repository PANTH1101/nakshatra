import { Link, NavLink, Outlet } from "react-router-dom";
import { Asterisk } from "lucide-react";
import { AUTH_STATUS } from "../app/authContextValue.js";
import { useAuth } from "../app/useAuth.js";
import { Alert, Button } from "../components/index.js";
import { getPortalPathForRole } from "../utils/portal.js";
import "./PublicLayout.css";

export function PublicLayout() {
  const { isAuthenticated, user, status, sessionError, retrySession } = useAuth();
  const portalPath = getPortalPathForRole(user?.role);

  return (
    <div className="nk-public-shell">
      <header className="nk-public-header">
        <div className="nk-container nk-public-header__inner">
          <div className="nk-row" style={{ gap: "var(--space-8)" }}>
            <Link to="/" className="nk-brand">
              <span className="nk-brand__mark" aria-hidden="true">
                <Asterisk size={14} strokeWidth={2.2} />
              </span>
              <span>Nakshatra</span>
            </Link>

            <nav className="nk-public-nav" aria-label="Public navigation">
              <NavLink
                to="/jobs"
                className={({ isActive }) =>
                  `nk-public-nav__link ${isActive ? "nk-public-nav__link--active" : ""}`.trim()
                }
              >
                Open Roles
              </NavLink>
              <NavLink
                to="/applicant"
                className={({ isActive }) =>
                  `nk-public-nav__link ${isActive ? "nk-public-nav__link--active" : ""}`.trim()
                }
              >
                For Applicants
              </NavLink>
              <NavLink
                to="/recruiter"
                className={({ isActive }) =>
                  `nk-public-nav__link ${isActive ? "nk-public-nav__link--active" : ""}`.trim()
                }
              >
                For Recruiters
              </NavLink>
            </nav>
          </div>

          <div className="nk-public-actions">
            {isAuthenticated ? (
              <Link to={portalPath}>
                <Button variant="primary" size="sm">
                  Go to Portal
                </Button>
              </Link>
            ) : (
              <>
                <Link to="/login">
                  <Button variant="ghost" size="sm">
                    Sign In
                  </Button>
                </Link>
                <Link to="/register">
                  <Button variant="primary" size="sm">
                    Get Started
                  </Button>
                </Link>
              </>
            )}
          </div>
        </div>
      </header>

      {status === AUTH_STATUS.CHECK_FAILED && (
        <div className="nk-container" style={{ paddingTop: "var(--space-4)" }}>
          <Alert variant="warning">
            <div className="nk-row" style={{ justifyContent: "space-between", width: "100%" }}>
              <span>
                {sessionError?.message ||
                  "We couldn't verify your session. Your login may still be active."}
              </span>
              <Button variant="secondary" size="sm" onClick={() => retrySession()}>
                Retry
              </Button>
            </div>
          </Alert>
        </div>
      )}

      <main className="nk-public-main">
        <Outlet />
      </main>

      <footer className="nk-public-footer">
        <div className="nk-container nk-public-footer__inner">
          <span>Nakshatra — Editorial Recruitment Platform</span>
          <nav className="nk-public-footer__links" aria-label="Footer navigation">
            <Link to="/applicant">Applicant</Link>
            <Link to="/recruiter">Recruiter</Link>
            <Link to="/admin">Admin</Link>
          </nav>
        </div>
      </footer>
    </div>
  );
}
