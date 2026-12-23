import { useEffect, useState } from "react";
import { normalizeApiError } from "../../../services/errorNormalizer.js";
import { getResume, listResumes } from "./resumeApi.js";

export function useResumeLibrary() {
  const [rows, setRows] = useState(null);
  const [loadError, setLoadError] = useState("");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;

    async function load() {
      try {
        const resumes = await listResumes(signal);
        const details = [];
        // The list endpoint omits versions. Limit concurrent detail requests.
        for (let start = 0; start < resumes.length && !signal.aborted; start += 4) {
          const batch = await Promise.all(resumes.slice(start, start + 4).map(async (resume) => {
            try {
              const detail = await getResume(resume.id, signal);
              return { ...detail.resume, versions: detail.versions };
            } catch (error) {
              if (error.response?.status === 401) throw error;
              return { ...resume, versions: null };
            }
          }));
          details.push(...batch);
        }
        if (!signal.aborted) setRows(details);
      } catch (error) {
        if (!signal.aborted) setLoadError(normalizeApiError(error).message);
      }
    }

    // Avoid an extra HTTP request during StrictMode's effect setup and cleanup pass.
    queueMicrotask(() => { if (!signal.aborted) void load(); });
    return () => controller.abort();
  }, [attempt]);

  function reload() {
    setRows(null);
    setLoadError("");
    setAttempt((value) => value + 1);
  }

  return { rows, setRows, loadError, reload };
}
