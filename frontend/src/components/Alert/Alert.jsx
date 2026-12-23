import { AlertCircle, CheckCircle2, Info, AlertTriangle, X } from "lucide-react";
import "./Alert.css";

const ICONS = {
  info: Info,
  success: CheckCircle2,
  warning: AlertTriangle,
  danger: AlertCircle,
};

export function Alert({
  variant = "info",
  title,
  children,
  onClose,
  className = "",
}) {
  const Icon = ICONS[variant] || Info;
  const role = variant === "danger" || variant === "warning" ? "alert" : "status";

  return (
    <div className={`nk-alert nk-alert--${variant} ${className}`.trim()} role={role}>
      <Icon size={18} strokeWidth={1.75} className="nk-alert__icon" aria-hidden="true" />
      <div className="nk-alert__content">
        {title && <div className="nk-alert__title">{title}</div>}
        <div>{children}</div>
      </div>
      {onClose && (
        <button
          type="button"
          className="nk-alert__close"
          onClick={onClose}
          aria-label="Dismiss alert"
        >
          <X size={16} strokeWidth={1.75} aria-hidden="true" />
        </button>
      )}
    </div>
  );
}
