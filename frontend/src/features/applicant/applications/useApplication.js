import { useCallback, useEffect, useRef, useState } from "react";
import { existingApplication } from "./applicationApi.js";
import { normalizeApiError } from "../../../services/errorNormalizer.js";

// Each screen is keyed by its route ID or page. Nothing survives a route change.
export function useApplication(load) {
  const [result, setResult] = useState({});
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    load(signal).then(data => {
      if (!signal.aborted) setResult({ data });
    }).catch(error => {
      if (!signal.aborted) setResult({ error: normalizeApiError(error) });
    });
    return () => controller.abort();
  }, [load, attempt]);

  function reload() {
    setResult({});
    setAttempt(n => n + 1);
  }
  return { ...result, reload };
}

export function useApplicationEntry(jobId) {
  const lookup = useCallback(signal => existingApplication(jobId, signal), [jobId]);
  return useApplication(lookup);
}

// One explicit attempt. Never retry writes, even after an unknown network outcome.
export function useAction() {
  const lock = useRef(null);
  const [pending, setPending] = useState(false);
  useEffect(() => () => lock.current?.abort(), []);
  async function run(task, success, failure) {
    if (lock.current) return;
    const controller = new AbortController();
    lock.current = controller;
    setPending(true);
    try {
      const data = await task(controller.signal);
      if (!controller.signal.aborted) success(data);
    } catch (error) {
      if (!controller.signal.aborted) failure(normalizeApiError(error));
    } finally {
      if (!controller.signal.aborted) {
        setPending(false);
        lock.current = null;
      }
    }
  }
  return { run, pending };
}
