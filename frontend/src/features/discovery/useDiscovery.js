import { useEffect, useState } from "react";
import { normalizeApiError } from "../../services/errorNormalizer.js";
import { discover, readListing } from "./discoveryApi.js";

// Screens are keyed by the canonical query or ID. Aborting also guards against
// adapters resolving late, including after a history navigation.
export function useDiscovery({ id, search }) {
  const [result, setResult] = useState({});
  const [attempt, setAttempt] = useState(0);

  function retry() {
    setResult({});
    setAttempt(count => count + 1);
  }

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    let timer;
    let inFlight = false;

    function schedule(deadline) {
      clearTimeout(timer);
      const delay = deadline - Date.now();
      if (delay > 0) {
        timer = setTimeout(() => {
          if (Date.now() < deadline) schedule(deadline);
          else read();
        }, Math.min(delay, 2147483647));
      }
    }

    async function read() {
      if (signal.aborted || inFlight) return;
      inFlight = true;
      clearTimeout(timer);
      try {
        const data = id ? await readListing(id, signal) : await discover(search, signal);
        if (signal.aborted) return;
        if (!data) return setResult({ status: 404 });
        setResult({ data });
        // Recheck at the next cutoff. Only the server decides public visibility.
        const deadlines = (id ? [data] : data.items).map(job => Date.parse(job.applicationDeadline));
        const lastDeadline = Math.min(...deadlines.filter(time => time > Date.now()));
        if (Number.isFinite(lastDeadline)) schedule(lastDeadline);
      } catch (cause) {
        if (!signal.aborted) setResult({ status: normalizeApiError(cause).status });
      } finally {
        inFlight = false;
      }
    }

    // A recruiter can close a job while the reader is in another tab.
    function revalidate() {
      if (document.visibilityState === "visible") read();
    }
    document.addEventListener("visibilitychange", revalidate);
    queueMicrotask(read);
    return () => {
      document.removeEventListener("visibilitychange", revalidate);
      controller.abort();
      clearTimeout(timer);
    };
  }, [id, search, attempt]);

  return { ...result, retry };
}
