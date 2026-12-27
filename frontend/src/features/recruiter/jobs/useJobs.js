import { deadlinePassed } from "./jobModel.js";
import { useEffect, useRef, useState } from "react";
import { normalizeApiError } from "../../../services/errorNormalizer.js";

function failure(error) {
  const { status, message, fieldErrors } = normalizeApiError(error);
  const explanations = {
    401: "Your session has expired. Sign in again.",
    403: "Access denied. Check your recruiter session and reload.",
    404: "This job is unavailable or you don’t have access to it.",
    409: "This job may have changed since you opened it. Reload the latest version before trying again.",
  };
  return { status, message: explanations[status] || message, fieldErrors };
}

// The caller keys the screen by its resource (page/filter or job ID).
export function useJobs(load) {
  const [result, setResult] = useState({});
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    async function read() {
      if (signal.aborted) return;
      try {
        const data = await load(signal);
        if (!signal.aborted) setResult({ data });
      } catch (error) {
        if (!signal.aborted) setResult({ error: failure(error) });
      }
    }
    queueMicrotask(read);
    return () => controller.abort();
  }, [load, attempt]);

  return {
    ...result,
    reload() {
      setResult({});
      setAttempt(value => value + 1);
    },
  };
}

export function useJobMutation() {
  const lock = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  async function run(operation) {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError(null);
    try {
      await operation();
    } catch (cause) {
      setError(failure(cause));
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }
  return { run, busy, error, setError };
}

export function useElapsedDeadline(job) {
  const deadline = job?.status === "PUBLISHED" ? job.applicationDeadline : null;
  const [, tick] = useState(0);
  useEffect(() => {
    if (!deadline) return;
    let timer;
    function check() {
      const left = Date.parse(deadline) - Date.now();
      if (left <= 0) tick(value => value + 1);
      else timer = window.setTimeout(check, Math.min(left, 2147483647));
    }
    check();
    return () => window.clearTimeout(timer);
  }, [deadline]);
  return Boolean(deadline && deadlinePassed(job));
}
