import { useEffect, useRef, useState } from "react";
import { useBlocker } from "react-router-dom";
import { normalizeApiError } from "../../../services/errorNormalizer.js";
import { getProfileCompletion, loadProfile, updateProfile } from "./profileApi.js";
import { mapFieldErrors, profilePayload, skillError, validateProfile } from "./profileModel.js";

export function useProfile() {
  const [draft, setDraft] = useState(null);
  const [saved, setSaved] = useState(null);
  const [skill, setSkill] = useState("");
  const [completion, setCompletion] = useState(null);
  const [phase, setPhase] = useState("loading");
  const [message, setMessage] = useState("");
  const [errors, setErrors] = useState({});
  const [attempt, setAttempt] = useState(0);
  const progressRequest = useRef(0);
  const saving = phase === "saving";
  const dirty = Boolean(skill || JSON.stringify(draft) !== JSON.stringify(saved));

  useBlocker(({ currentLocation, nextLocation }) => dirty &&
    currentLocation.pathname !== nextLocation.pathname && nextLocation.pathname !== "/login" &&
    !window.confirm("Leave this page and discard your unsaved profile changes?"));

  useEffect(() => {
    if (!dirty) return;
    const warn = (event) => {
      event.preventDefault();
      event.returnValue = true;
    };
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [dirty]);

  async function refreshCompletion() {
    const request = ++progressRequest.current;
    setCompletion(null);
    try {
      const result = await getProfileCompletion();
      if (request === progressRequest.current) setCompletion(result);
    } catch {
      if (request === progressRequest.current) setCompletion({ failed: true });
    }
  }

  useEffect(() => {
    let active = true;
    // Defer until after StrictMode's setup/cleanup cycle. Never cache a draft across accounts.
    async function start() {
      if (!active) return;
      try {
        const data = await loadProfile(() => { if (active) setPhase("initializing"); });
        if (!active) return;
        const profile = profilePayload(data);
        setDraft(profile);
        setSaved(profile);
        setPhase("ready");
        refreshCompletion();
      } catch (error) {
        if (active) setMessage(normalizeApiError(error).message);
      }
    }
    queueMicrotask(start);
    return () => { active = false; };
  }, [attempt]);

  function retry() {
    setMessage("");
    setPhase("loading");
    setAttempt((n) => n + 1);
  }

  function edit(key, value, field) {
    if (key === "skill") setSkill(value);
    else setDraft((prev) => ({ ...prev, [key]: value }));
    setPhase("ready");
    setMessage("");
    setErrors((prev) => Object.fromEntries(Object.entries(prev).filter(([path]) => {
      if (field) return path !== field && path !== field.replace(/\.startDate$/, ".endDate");
      return path !== (key === "skill" ? "skills" : key) && !path.startsWith(key + "[");
    })));
  }

  function addSkill() {
    const issue = skillError(skill, draft.skills);
    if (issue) {
      setErrors((prev) => ({ ...prev, skills: issue }));
      return;
    }
    edit("skills", [...draft.skills, skill.trim()]);
    setSkill("");
  }

  async function save(event) {
    event.preventDefault();
    if (saving || !dirty) return;
    const form = event.currentTarget;
    const payload = profilePayload(draft);
    const issues = validateProfile(payload);
    if (skill) {
      const issue = skillError(skill, payload.skills);
      if (issue) issues.skills = issue;
      else payload.skills.push(skill.trim());
    }
    for (const date of form.querySelectorAll('input[type="date"]')) {
      if (date.validity.badInput) issues[date.name] = "Enter a complete date.";
    }
    function report(fields, text) {
      setErrors(fields);
      setMessage(text);
      setPhase("failed");
      requestAnimationFrame(() => form.querySelector('[aria-invalid="true"]')?.focus());
    }
    if (Object.keys(issues).length) {
      report(issues, "Check the highlighted fields before saving.");
      return;
    }
    setPhase("saving");
    setMessage("");
    setErrors({});
    try {
      const result = profilePayload(await updateProfile(payload));
      setDraft(result);
      setSaved(result);
      setSkill("");
      setPhase("saved");
      refreshCompletion();
    } catch (error) {
      const { fieldErrors, message } = normalizeApiError(error);
      report(mapFieldErrors(fieldErrors), message);
    }
  }

  return { draft, skill, completion, phase, message, errors, dirty, saving,
    retry, edit, addSkill, save, refreshCompletion };
}
