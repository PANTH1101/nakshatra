import { useEffect, useState } from "react";
import { useAction, useApplication } from "../applicant/applications/useApplication.js";

export function useOffers(load, locked = false) {
  const query = useApplication(load);
  const { data, reload } = query;
  const rows = data?.offers?.items ?? data?.items ?? (data?.summary ? [data.summary] : []);
  const deadlines = rows.filter(row => row.status === "PENDING").map(row => row.expiresAt).join(",");
  useEffect(() => {
    if (!data || locked) return;
    const now = Date.now();
    const next = deadlines ? Math.min(...deadlines.split(",").map(Date.parse).filter(t => t > now)) : Infinity;
    const timer = Number.isFinite(next) ? setTimeout(reload, Math.min(next - now + 100, 2147483647)) : null;
    function refresh() { if (document.visibilityState !== "hidden") reload(); }
    window.addEventListener("focus", refresh);
    document.addEventListener("visibilitychange", refresh);
    return () => {
      clearTimeout(timer);
      window.removeEventListener("focus", refresh);
      document.removeEventListener("visibilitychange", refresh);
    };
  }, [data, deadlines, locked, reload]);
  return query;
}

export function useOfferAction({ success, refresh, denied }) {
  const { pending, run } = useAction();
  const [error, setError] = useState("");
  function submit(task) {
    setError("");
    run(task, success, failure => {
      if (failure.status === 400) {
        setError("The server rejected this request. Check the terms, deadline or current offer before trying again.");
      } else if (failure.status === 429) {
        setError(failure.message);
      } else if ([401, 403].includes(failure.status)) {
        denied(failure);
      } else {
        refresh(failure.status === 409 ? "The offer or application changed. Review the latest information before confirming again."
          : failure.status === 404 ? "This offer may no longer be available. Checking current access."
            : "We couldn’t confirm this change. Review the refreshed information before making another decision.");
      }
    });
  }
  return { submit, pending, error, clear: () => setError("") };
}
