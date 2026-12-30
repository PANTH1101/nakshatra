import { useEffect, useState } from "react";
import { useAction, useApplication } from "../applicant/applications/useApplication.js";

// A route key changes on navigation or session replacement. Abort prior reads and writes on unmount.
export function useInterviews(load, busy = false) {
  const query = useApplication(load);
  const rows = query.data?.items ?? (query.data ? [query.data] : []);
  const boundaries = rows.flatMap(row => [row.startsAt, row.endsAt]).filter(Boolean).join(",");
  const { reload } = query;
  useEffect(() => {
    if (busy || !query.data) return;
    const now = Date.now();
    const next = Math.min(...boundaries.split(",").map(Date.parse).filter(ms => ms > now));
    // Timers only request a fresh projection. The API decides which actions are permitted.
    const timer = Number.isFinite(next) ? setTimeout(reload, Math.min(2147483647, next - now + 100)) : null;
    function refresh() {
      if (document.visibilityState !== "hidden") reload();
    }
    window.addEventListener("focus", refresh);
    document.addEventListener("visibilitychange", refresh);
    return () => {
      clearTimeout(timer);
      window.removeEventListener("focus", refresh);
      document.removeEventListener("visibilitychange", refresh);
    };
  }, [boundaries, busy, query.data, reload]);
  return query;
}

export function useDecision(refresh, success) {
  const { pending, run } = useAction();
  const [error, setError] = useState("");
  const [denied, setDenied] = useState(null);
  function submit(write) {
    setError("");
    run(write, success, failure => {
      if (failure.status === 400 || failure.status === 429) {
        setError(failure.status === 429 ? "Too many changes. Wait " + (failure.retryAfterSeconds ?? 60) + " seconds before trying again."
          : "Check your entries, including the date, time zone and duration. Your changes have been kept.");
      } else if ([401, 403].includes(failure.status)) {
        setDenied(failure);
      } else {
        refresh(failure.status === 409
          ? "This decision is no longer available. Review the latest details and choose again."
          : "We couldn’t confirm the change. Review the refreshed information before making another decision.");
      }
    });
  }
  return { pending, submit, error, denied };
}
