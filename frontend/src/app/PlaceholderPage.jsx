import { Card } from "../components/index.js";

export function PlaceholderPage({ title, milestone, description, contained = false }) {
  return (
    <div
      className={`nk-stack ${contained ? "nk-container" : ""}`.trim()}
      style={contained ? { paddingBlock: "var(--space-12)" } : undefined}
    >
      <header
        style={{
          paddingBottom: "var(--space-5)",
          borderBottom: "1px solid var(--color-border)",
        }}
      >
        <p className="nk-eyebrow">{milestone}</p>
        <h1 className="nk-page-title" style={{ marginTop: "var(--space-2)" }}>
          {title}
        </h1>
        {description && <p className="nk-page-subtitle">{description}</p>}
      </header>

      <Card title="Module scheduled" subtitle={`Planned for ${milestone}`}>
        <p className="nk-text-muted">
          This view is a clean shell placeholder establishing navigation, spacing, and
          layout structure. Live data and interactions will be connected when{" "}
          {milestone} is implemented.
        </p>
      </Card>
    </div>
  );
}
