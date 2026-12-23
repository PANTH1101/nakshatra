import { Spinner } from "../Spinner/Spinner.jsx";
import "./Button.css";

export function Button({
  children,
  variant = "primary",
  size = "md",
  fullWidth = false,
  isLoading = false,
  disabled = false,
  type = "button",
  className = "",
  ...rest
}) {
  const classes = [
    "nk-btn",
    `nk-btn--${variant}`,
    `nk-btn--${size}`,
    fullWidth ? "nk-btn--full" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");

  return (
    <button
      type={type}
      className={classes}
      disabled={disabled || isLoading}
      aria-busy={isLoading || undefined}
      {...rest}
    >
      {isLoading && <Spinner size="sm" label="Submitting" />}
      <span>{children}</span>
    </button>
  );
}
