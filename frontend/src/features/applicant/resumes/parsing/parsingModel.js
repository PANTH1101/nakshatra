import { collections, links, locationFields, personal, profilePayload, skillError, validateProfile } from "../../profile/profileModel.js";

export const scalars = [...personal.filter(({ name }) => name !== "headline"), locationFields.at(-1), ...links];
export const plural = [{ key: "skills", title: "Skills" }, ...collections];

const fields = {
  fullName: "FULL_NAME", phoneNumber: "PHONE_NUMBER", location: "LOCATION", summary: "SUMMARY",
  linkedinUrl: "LINKEDIN_URL", githubUrl: "GITHUB_URL", portfolioUrl: "PORTFOLIO_URL",
  skills: "SKILLS", education: "EDUCATION", workExperience: "WORK_EXPERIENCE", projects: "PROJECTS",
};

export function reviewValues(candidate) {
  const link = (label) => candidate.professionalLinks?.find((entry) => entry.label === label)?.url ?? "";
  return {
    fullName: candidate.fullName ?? "", phoneNumber: candidate.phone ?? "", location: candidate.location ?? "",
    summary: candidate.summary ?? "", linkedinUrl: link("LinkedIn"), githubUrl: link("GitHub"),
    portfolioUrl: link("Portfolio"), skills: candidate.skills ?? [], education: candidate.education ?? [],
    workExperience: candidate.workExperience ?? [], projects: candidate.projects ?? [],
  };
}

export function buildConfirmation(draft, selected, expectedProfileRevision) {
  const chosen = Object.keys(fields).filter((name) => selected[name]);
  const clean = Object.fromEntries(chosen.map((name) => [name,
    typeof draft[name] === "string" ? draft[name].trim() : draft[name],
  ]));
  const values = profilePayload({ skills: [], education: [], workExperience: [], projects: [], ...clean });
  const errors = validateProfile(values);
  for (const { name } of scalars) {
    if (selected[name] && !clean[name]) errors[name] = "Enter a value or leave this field unselected.";
  }
  for (const [index, skill] of values.skills.entries()) {
    const error = skillError(skill, values.skills.slice(0, index));
    if (error) { errors.skills = error; break; }
  }
  return {
    errors,
    data: { expectedProfileRevision, changes: {
      selectedFields: chosen.map((name) => fields[name]),
      values: Object.fromEntries(chosen.map((name) => [name, values[name]])),
    } },
  };
}

export function newExtractedFields(extracted, draft, current) {
  const populated = (value) => Array.isArray(value) ? value.length > 0 : Boolean(value?.trim());
  return Object.keys(fields).filter((name) => {
    if (populated(current[name]) || !populated(extracted[name]) || !populated(draft[name])) return false;
    return Object.keys(buildConfirmation(draft, { [name]: true }).errors).length === 0;
  });
}

const failures = {
  UNSUPPORTED_FORMAT: "Choose a PDF or DOCX resume.",
  UNREADABLE_DOCUMENT: "This file could not be read. Try another version.",
  NO_TEXT: "There was no readable text. Upload a text-based PDF or DOCX instead of a scan.",
  LIMIT_EXCEEDED: "The document is too large to extract. Try a shorter version.",
  EXTRACTION_BUSY: "Extraction is busy. You can start a new request later.",
  STORAGE_UNAVAILABLE: "Resume storage is temporarily unavailable.",
  SOURCE_UNAVAILABLE: "This resume version is no longer available.",
  LEASE_EXHAUSTED: "Extraction did not finish within the processing time limit.",
  AI_DISABLED: "AI extraction is currently disabled.",
  CONSENT_REQUIRED: "Start a new extraction and accept the current disclosure.",
  PROVIDER_UNAVAILABLE: "The AI service was busy, timed out, or could not be reached. You can start a new request later.",
  PROVIDER_CONFIGURATION: "AI extraction is unavailable because of a service configuration issue.",
  INVALID_PROVIDER_OUTPUT: "The AI service did not return a usable draft. You can try another version.",
  GENERATION_BLOCKED: "The AI service could not process this document.",
};

export function failureMessage(code) {
  return Object.hasOwn(failures, code) ? failures[code] : "Extraction failed. You can try again from My Resumes.";
}

export function requestMessage(error) {
  switch (error.response?.status) {
    case 401: return "Your session has expired. Sign in again to continue.";
    case 403: return "You do not have access to this extraction.";
    case 404: return "This extraction or resume version is no longer available.";
    case 429: return "Too many requests. Wait a moment before trying again.";
    case undefined: return "Unable to reach the server. Check your connection and try again.";
    default: return "The request could not be completed. Try again.";
  }
}

export const isActive = (status) => status === "QUEUED" || status === "PROCESSING";
export const isRecoverable = (status) => isActive(status) || status === "READY_FOR_REVIEW";
export const canExtract = (version) => ["application/pdf",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document"].includes(version?.contentType);

export function extractionUrl(resumeId, versionId, parseId) {
  return "/applicant/resumes/" + encodeURIComponent(resumeId) + "/versions/" + encodeURIComponent(versionId) +
    "/extract" + (parseId ? "/" + encodeURIComponent(parseId) : "");
}

const jobKey = (userId, resumeId, versionId) => ["nakshatra.parse", userId, resumeId, versionId].join(":");

// The tab stores an opaque job ID only. The authenticated API owns the draft.
export function rememberedJob(userId, resumeId, versionId) {
  try { return sessionStorage.getItem(jobKey(userId, resumeId, versionId)); }
  catch { return null; }
}

export function rememberJob(userId, { resumeId, versionId, parseId }, status) {
  const key = jobKey(userId, resumeId, versionId);
  try {
    if (isRecoverable(status)) sessionStorage.setItem(key, parseId);
    else if (sessionStorage.getItem(key) === parseId) sessionStorage.removeItem(key);
  } catch { /* The review URL still works when browser storage is unavailable. */ }
}
