import { useState } from "react";
import { Link, NavLink, Outlet, useLocation, useNavigate } from "react-router-dom";
import { CalendarDays, ArrowUpRight, BriefcaseBusiness, ClipboardList, FileCheck2, Files, House, LogOut, User } from "lucide-react";
import { useAuth } from "../app/useAuth.js";
import { Button } from "../components/index.js";
import { NavigationMenu, Wordmark } from "./Navigation.jsx";
import "./PortalLayout.css";

function WorkspaceLinks({ variant }) {
  const root = "/" + variant;
  return (
    <nav className="workspace-nav" aria-label="Workspace navigation">
      {variant === "recruiter" ? (
        <NavLink to="/recruiter/jobs"><BriefcaseBusiness size={18} aria-hidden="true" />My Jobs</NavLink>
      ) : (
        <NavLink to={root} end><House aria-hidden="true" size={18} />Overview</NavLink>
      )}
      {variant === "applicant" && <>
        <NavLink to="/applicant/profile"><User aria-hidden="true" size={18} />My Profile</NavLink>
        <NavLink to="/applicant/resumes"><Files aria-hidden="true" size={18} />My Resumes</NavLink>
      </>}
      {variant === "applicant" && <NavLink to="/applicant/jobs"><BriefcaseBusiness size={18} aria-hidden="true" />Find Jobs</NavLink>}
      {variant === "applicant" && <NavLink to="/applicant/applications"><ClipboardList size={18} aria-hidden="true" />My Applications</NavLink>}
      <NavLink to={root + "/interviews"}><CalendarDays size={18} aria-hidden="true" />Interviews</NavLink>
      {variant === "recruiter" && <NavLink to={root + "/offers"}><FileCheck2 size={18} aria-hidden="true" />Offers</NavLink>}
      {variant === "recruiter" && <Link to="/jobs">Browse jobs <ArrowUpRight size={16} aria-hidden="true" /></Link>}
      <Link className="workspace-home" to="/">Public home <ArrowUpRight size={16} aria-hidden="true" /></Link>
    </nav>
  );
}

export function PortalLayout({ portalLabel, variant }) {
  const [isLoggingOut, setIsLoggingOut] = useState(false);
  const navigate = useNavigate();
  const { state, pathname } = useLocation();
  const returnJob = state?.applyJob;
  const returnToJob = variant === "applicant" && ["/applicant/profile", "/applicant/resumes"].includes(pathname)
    && /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(returnJob);
  const { logout } = useAuth();

  async function handleSignOut() {
    if (isLoggingOut) {
      return;
    }
    setIsLoggingOut(true);
    const result = await logout();
    navigate("/login", {
      replace: true,
      state: result.serverRevoked ? undefined : { logoutWarning: result.message },
    });
  }

  return (
    <div className="workspace">
      <a className="nk-skip" href="#main">Skip to content</a>
      <aside className="workspace-sidebar" aria-label={portalLabel}>
        <Wordmark />
        <WorkspaceLinks variant={variant} />
      </aside>
      <div className="workspace-body">
        <header className="workspace-head">
          <NavigationMenu label={portalLabel + " navigation"} breakpoint={1024}>
            <WorkspaceLinks variant={variant} />
          </NavigationMenu>
          <strong>{portalLabel}</strong>
          <Button variant="ghost" size="sm" disabled={isLoggingOut} onClick={handleSignOut} isLoading={isLoggingOut}>
            <LogOut size={16} aria-hidden="true" /> Sign out
          </Button>
        </header>
        <main id="main" className="workspace-content" tabIndex={-1}>
          {returnToJob && <Link className="nk-btn nk-btn--secondary nk-btn--sm" style={{ marginBottom: 18 }}
            to={`/applicant/jobs/${returnJob}/apply`}>Return to application</Link>}
          <Outlet />
        </main>
      </div>
    </div>
  );
}
