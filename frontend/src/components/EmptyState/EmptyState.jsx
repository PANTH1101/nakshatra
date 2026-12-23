import { Inbox } from "lucide-react";
import "./EmptyState.css";

export function EmptyState({
  icon = Inbox,
  title,
  description,
  action,
}) {
  const Icon = icon;
  return (
    <div className="nk-empty">
      <div className="nk-empty__icon" aria-hidden="true">
        <Icon size={22} strokeWidth={1.75} />
      </div>
      <h3 className="nk-empty__title">{title}</h3>
      {description && <p className="nk-empty__description">{description}</p>}
      {action && <div className="nk-empty__action">{action}</div>}
    </div>
  );
}
