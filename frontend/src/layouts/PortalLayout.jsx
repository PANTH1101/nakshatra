import { useEffect, useId, useState } from "react";
import { Link, NavLink, Outlet, useNavigate } from "react-router-dom";
import { Asterisk, LogOut, Menu, X } from "lucide-react";
import { useAuth } from "../app/useAuth.js";
import { Button } from "../components/index.js";
import "./PortalLayout.css";

export function PortalLayout({ portalLabel, portalTag, variant = "applicant", navGroups }) {
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [isLoggingOut, setIsLoggingOut] = useState(false);
  const sidebarId = useId();
  const navigate = useNavigate();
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

  useEffect(() => {
    if (!drawerOpen) return;
    function handleKeyDown(event) {
      if (event.key === "Escape") {
        setDrawerOpen(false);
      }
    }
    document.addEventListener("keydown", handleKeyDown);
    return () => document.removeEventListener("keydown", handleKeyDown);
  }, [drawerOpen]);

  return (
    <div className={`nk-portal nk-portal--${variant}`}>
      {drawerOpen && (
        <div
          className="nk-portal__backdrop"
          onClick={() => setDrawerOpen(false)}
          aria-hidden="true"
        />
      )}

      <aside
        id={sidebarId}
        className={`nk-portal__sidebar ${drawerOpen ? "nk-portal__sidebar--open" : ""}`.trim()}
        aria-label={`${portalLabel} navigation`}
      >
        <div className="nk-portal__sidebar-header">
          <Link to="/" className="nk-brand" onClick={() => setDrawerOpen(false)}>
            <span className="nk-brand__mark" aria-hidden="true">
              <Asterisk size={14} strokeWidth={2.2} />
            </span>
            <span>Nakshatra</span>
          </Link>
          <button
            type="button"
            className="nk-portal__close-btn"
            onClick={() => setDrawerOpen(false)}
            aria-label="Close navigation menu"
          >
            <X size={18} strokeWidth={1.75} aria-hidden="true" />
          </button>
        </div>

        <nav className="nk-portal__nav">
          {navGroups.map((group) => (
            <div key={group.heading || "main"} className="nk-portal__nav-group">
              {group.heading && (
                <div className="nk-portal__nav-heading">{group.heading}</div>
              )}
              {group.items.map((item) => {
                const Icon = item.icon;
                return (
                  <NavLink
                    key={item.to}
                    to={item.to}
                    end={item.end}
                    onClick={() => setDrawerOpen(false)}
                    className={({ isActive }) =>
                      `nk-portal__nav-link ${isActive ? "nk-portal__nav-link--active" : ""}`.trim()
                    }
                  >
                    <Icon size={16} strokeWidth={1.75} aria-hidden="true" />
                    <span>{item.label}</span>
                  </NavLink>
                );
              })}
            </div>
          ))}
        </nav>

        <div className="nk-portal__sidebar-footer">
          <Link to="/" onClick={() => setDrawerOpen(false)}>
            <Button variant="secondary" size="sm" fullWidth>
              Public Home
            </Button>
          </Link>
        </div>
      </aside>

      <div className="nk-portal__main-wrap">
        <header className="nk-portal__topbar">
          <div className="nk-portal__topbar-left">
            <button
              type="button"
              className="nk-portal__menu-btn"
              onClick={() => setDrawerOpen((prev) => !prev)}
              aria-expanded={drawerOpen}
              aria-controls={sidebarId}
              aria-label="Open navigation menu"
            >
              <Menu size={18} strokeWidth={1.75} aria-hidden="true" />
            </button>
            <span className="nk-portal__title">{portalLabel}</span>
          </div>

          <div className="nk-row">
            <span className="nk-portal__portal-tag">{portalTag}</span>
            <Button
              variant="ghost"
              size="sm"
              onClick={handleSignOut}
              isLoading={isLoggingOut}
              disabled={isLoggingOut}
            >
              {!isLoggingOut && <LogOut size={14} strokeWidth={1.75} aria-hidden="true" />} Sign out
            </Button>
          </div>
        </header>

        <main className="nk-portal__content">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
