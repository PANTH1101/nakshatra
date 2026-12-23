import { useEffect, useId, useRef } from "react";
import { X } from "lucide-react";
import "./Modal.css";

export function Modal({
  isOpen,
  onClose,
  title,
  children,
  footer,
  wide = false,
  busy = false,
}) {
  const titleId = useId();
  const dialogRef = useRef(null);
  const closeRef = useRef(onClose);
  useEffect(() => {
    closeRef.current = onClose;
  }, [onClose]);

  useEffect(() => {
    if (!isOpen) return;

    const previouslyFocused = document.activeElement;
    const dialog = dialogRef.current;
    dialog.focus();

    function handleKeyDown(event) {
      if (event.key === "Escape") {
        closeRef.current?.();
      }
      if (event.key === "Tab") {
        const controls = [...dialog.querySelectorAll(
          'button:not(:disabled), a[href], input:not(:disabled), select:not(:disabled), textarea:not(:disabled)',
        )].filter((control) => control.getClientRects().length > 0);
        const first = controls[0];
        const last = controls.at(-1);
        const focused = document.activeElement;
        if (!first || !controls.includes(focused) ||
            (event.shiftKey ? focused === first : focused === last)) {
          event.preventDefault();
          ((event.shiftKey ? last : first) ?? dialog).focus();
        }
      }
    }

    document.addEventListener("keydown", handleKeyDown);
    return () => {
      document.removeEventListener("keydown", handleKeyDown);
      if (previouslyFocused instanceof HTMLElement) {
        previouslyFocused.focus();
      }
    };
  }, [isOpen]);

  if (!isOpen) {
    return null;
  }

  return (
    <div
      className="nk-modal-backdrop"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) {
          onClose?.();
        }
      }}
    >
      <div
        ref={dialogRef}
        className={`nk-modal ${wide ? "nk-modal--wide" : ""}`.trim()}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
      >
        <div className="nk-modal__header">
          <h2 id={titleId} className="nk-modal__title">
            {title}
          </h2>
          <button
            type="button"
            className="nk-modal__close"
            onClick={onClose}
            aria-label="Close dialog"
            disabled={busy}
          >
            <X size={18} strokeWidth={1.75} aria-hidden="true" />
          </button>
        </div>
        <div className="nk-modal__body">{children}</div>
        {footer && <div className="nk-modal__footer">{footer}</div>}
      </div>
    </div>
  );
}
