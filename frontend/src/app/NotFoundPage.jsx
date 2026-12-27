import { Link } from "react-router-dom";

export function NotFoundPage() {
  return (
    <main id="main" className="nk-container nk-stack" style={{ paddingBlock: "12vh" }}>
      <h1>Page not found</h1>
      <p>Check the address or return to Nakshatra.</p>
      <div><Link to="/" className="nk-btn nk-btn--primary nk-btn--md">Return home</Link></div>
    </main>
  );
}
