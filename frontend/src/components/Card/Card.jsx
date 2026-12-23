import "./Card.css";

export function Card({
  title,
  subtitle,
  actions,
  interactive = false,
  className = "",
  children,
}) {
  const classes = ["nk-card", interactive ? "nk-card--interactive" : "", className]
    .filter(Boolean)
    .join(" ");

  return (
    <section className={classes}>
      {(title || subtitle || actions) && (
        <header className="nk-card__header">
          <div>
            {title && <h2 className="nk-card__title">{title}</h2>}
            {subtitle && <p className="nk-card__subtitle">{subtitle}</p>}
          </div>
          {actions && <div>{actions}</div>}
        </header>
      )}
      <div>{children}</div>
    </section>
  );
}
