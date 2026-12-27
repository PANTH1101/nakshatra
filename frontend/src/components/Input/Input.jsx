import { useId } from "react";
import "./Input.css";

export function Input({
  id,
  label,
  hint,
  error,
  required = false,
  multiline = false,
  className = "",
  ...rest
}) {
  const generatedId = useId();
  const Control = multiline ? "textarea" : "input";
  const inputId = id || generatedId;
  const hintId = hint ? `${inputId}-hint` : undefined;
  const errorId = error ? `${inputId}-error` : undefined;
  const describedBy = [errorId, !error && hintId].filter(Boolean).join(" ") || undefined;

  return (
    <div className={`nk-field ${className}`.trim()}>
      {label && (
        <label className="nk-field__label" htmlFor={inputId}>
          {label}
          {required && (
            <span className="nk-field__required" aria-hidden="true">
              *
            </span>
          )}
        </label>
      )}
      <Control
        id={inputId}
        className={`nk-field__input ${error ? "nk-field__input--error" : ""}`.trim()}
        aria-invalid={error ? "true" : undefined}
        aria-describedby={describedBy}
        required={required}
        {...rest}
      />
      {error && (
        <p id={errorId} className="nk-field__error" role="alert">
          {error}
        </p>
      )}
      {hint && !error && (
        <p id={hintId} className="nk-field__hint">
          {hint}
        </p>
      )}
    </div>
  );
}
