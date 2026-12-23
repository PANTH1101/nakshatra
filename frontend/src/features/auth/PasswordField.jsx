import { useState } from "react";
import { Eye, EyeOff } from "lucide-react";
import { Input } from "../../components/index.js";

export function PasswordField({
  label = "Password",
  value,
  onChange,
  onBlur,
  error,
  hint,
  autoComplete = "current-password",
  disabled = false,
  required = true,
  placeholder = "",
}) {
  const [visible, setVisible] = useState(false);

  return (
    <div className="nk-password-wrap">
      <Input
        type={visible ? "text" : "password"}
        label={label}
        value={value}
        onChange={onChange}
        onBlur={onBlur}
        error={error}
        hint={hint}
        autoComplete={autoComplete}
        disabled={disabled}
        required={required}
        placeholder={placeholder}
      />
      <button
        type="button"
        className="nk-password-toggle"
        onClick={() => setVisible((prev) => !prev)}
        aria-label={visible ? `Hide ${label.toLowerCase()}` : `Show ${label.toLowerCase()}`}
        aria-pressed={visible}
        disabled={disabled}
      >
        {visible ? (
          <EyeOff size={16} strokeWidth={1.75} aria-hidden="true" />
        ) : (
          <Eye size={16} strokeWidth={1.75} aria-hidden="true" />
        )}
      </button>
    </div>
  );
}
