import "./Spinner.css";

export function Spinner({ size = "md", label = "Loading", className = "" }) {
  return (
    <span
      className={`nk-spinner nk-spinner--${size} ${className}`.trim()}
      role="status"
      aria-label={label}
    />
  );
}
