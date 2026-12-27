import { Link, useLocation } from "react-router-dom";

const unavailable = {
  "/jobs": "Public job listings aren’t available yet.",
  "/forgot-password": "Password recovery isn’t available yet. If you remember your password, you can still sign in.",
  "/reset-password": "Password reset isn’t available yet. You can return to sign in.",
  "/admin": "You’re signed in as an administrator. Platform management tools aren’t available yet.",
};

export function PlaceholderPage({ title }) {
  const { pathname } = useLocation();
  const route = pathname.replace(/\/$/, "");
  const overview = route === "/admin";
  const recovery = route.endsWith("-password");
  const destination = recovery ? "/login" : overview || route === "/jobs" ? "/" : "/" + route.split("/")[1];

  return (
    <section className="workspace-overview nk-container">
      <h1>{title}</h1>
      <p>{unavailable[route] || "This part of your workspace isn’t available yet."}</p>
      <Link className="nk-btn nk-btn--secondary nk-btn--md" to={destination}>
        {recovery ? "Back to sign in" : destination === "/" ? "Return home" : "Back to overview"}
      </Link>
    </section>
  );
}
