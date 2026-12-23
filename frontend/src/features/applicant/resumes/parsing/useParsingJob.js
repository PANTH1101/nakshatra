import { useEffect, useRef, useState } from "react";
import { getParse } from "./parsingApi.js";
import { isActive, rememberJob, requestMessage } from "./parsingModel.js";

const POLL_INTERVAL = 2000;
const POLL_LIMIT = 90;

export function useParsingJob(source, userId) {
  const { resumeId, versionId, parseId } = source;
  const [job, setJob] = useState(null);
  const [error, setError] = useState("");
  const [cycle, setCycle] = useState(0);
  const [settled, setSettled] = useState(false);
  const polling = useRef(null);

  useEffect(() => {
    if (!parseId || settled) return;
    const controller = new AbortController();
    polling.current = controller;
    const { signal } = controller;
    const route = { resumeId, versionId, parseId };
    let timer;
    let requests = 0;

    async function poll() {
      try {
        const result = await getParse(route, signal);
        if (signal.aborted) return;
        setJob(result);
        rememberJob(userId, route, result.status);
        if (!isActive(result.status)) return;
        if (++requests >= POLL_LIMIT) {
          setError("Automatic status checks paused. Check the status again to continue.");
          return;
        }
        timer = window.setTimeout(poll, POLL_INTERVAL);
      } catch (problem) {
        if (signal.aborted) return;
        if (problem.response?.status === 404) {
          rememberJob(userId, route, "EXPIRED");
          setJob(null);
        }
        setError(requestMessage(problem));
      }
    }

    poll();
    return () => { controller.abort(); window.clearTimeout(timer); };
  }, [resumeId, versionId, parseId, userId, cycle, settled]);

  return {
    job, error,
    checkStatus() { setError(""); setCycle((value) => value + 1); },
    settle(status) {
      polling.current?.abort();
      rememberJob(userId, source, status);
      setSettled(true);
      setError("");
      setJob({ status });
    },
  };
}
