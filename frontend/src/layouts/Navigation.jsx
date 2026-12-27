import { useEffect, useRef, useState } from "react";
import { Menu } from "lucide-react";
import { Link, useLocation } from "react-router-dom";
import { Modal } from "../components/index.js";

export function Wordmark() {
  return (
    <Link className="wordmark" to="/">
      <img src="/wordmark.svg" width="2150" height="684" alt="नक्षत्र · Nakshatra" />
    </Link>
  );
}

export function NavigationMenu({ children, label, breakpoint }) {
  const [open, setOpen] = useState(false);
  const { key, hash } = useLocation();

  useEffect(() => {
    if (!open) return;
    const wide = window.matchMedia?.("(min-width: " + breakpoint + "px)");
    if (!wide) return;
    function resize() {
      if (!wide.matches) return;
      setOpen(false);
      requestAnimationFrame(() => document.querySelector("main")?.focus({ preventScroll: true }));
    }
    wide.addEventListener("change", resize);
    return () => wide.removeEventListener("change", resize);
  }, [open, breakpoint]);

  const previousKey = useRef(key);
  useEffect(() => {
    if (previousKey.current === key && !hash) return;
    previousKey.current = key;
    setOpen(false);
    const frame = requestAnimationFrame(() => {
      const target = document.getElementById(hash.slice(1)) || document.querySelector("main");
      // A fast keyboard user can already be typing when the navigation frame runs.
      if (!hash && target?.contains(document.activeElement)) return;
      target?.focus({ preventScroll: true });
      target?.scrollIntoView?.({ block: "start" });
    });
    return () => cancelAnimationFrame(frame);
  }, [key, hash]);

  return (
    <>
      <button className="menu-trigger" type="button" aria-expanded={open}
        aria-label="Open navigation menu" aria-haspopup="dialog"
        onClick={(event) => {
          event.currentTarget.focus({ preventScroll: true });
          setOpen(true);
        }}>
        <Menu size={22} aria-hidden="true" />
      </button>
      <Modal isOpen={open} onClose={() => setOpen(false)} title={label} drawer>
        {children}
      </Modal>
    </>
  );
}
