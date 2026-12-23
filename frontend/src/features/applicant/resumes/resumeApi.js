import { apiClient } from "../../../services/apiClient.js";

const path = "/api/v1/applicant/resumes";
const resumePath = (id) => path + "/" + encodeURIComponent(id);

export async function listResumes(signal) {
  return (await apiClient.get(path, { signal })).data.data.resumes;
}

export async function getResume(id, signal) {
  return (await apiClient.get(resumePath(id), { signal })).data.data;
}

function uploadForm(file, displayName) {
  const form = new FormData();
  form.append("file", file);
  if (displayName) form.append("displayName", displayName);
  return form;
}

export async function uploadResume(file, displayName, signal) {
  return (await apiClient.post(path, uploadForm(file, displayName), { signal })).data.data;
}

export async function uploadResumeVersion(id, file, signal) {
  return (await apiClient.post(resumePath(id) + "/versions", uploadForm(file), { signal })).data.data;
}

export function setDefaultResume(id, signal) {
  return apiClient.put(resumePath(id) + "/default", undefined, { signal });
}

export function deleteResume(id, signal) {
  return apiClient.delete(resumePath(id), { signal });
}

function filename(disposition, fallback) {
  const encoded = disposition?.match(/filename\*\s*=\s*UTF-8'[^']*'([^;]+)/i)?.[1];
  const ordinary = disposition?.match(/filename\s*=\s*(?:"([^"]*)"|([^;]+))/i);
  let name = ordinary?.[1] ?? ordinary?.[2] ?? fallback;
  if (encoded) {
    try { name = decodeURIComponent(encoded.trim()); } catch { /* Fall back to the plain filename. */ }
  }
  return name.replace(/[\\/:\p{C}]/gu, "_").trim() || "resume";
}

export async function downloadResumeVersion(id, version, signal) {
  try {
    const response = await apiClient.get(
      resumePath(id) + "/versions/" + encodeURIComponent(version.id) + "/download",
      { responseType: "blob", signal },
    );
    return { blob: response.data, name: filename(response.headers.get("content-disposition"), version.originalFilename) };
  } catch (error) {
    // Axios uses the requested Blob type for JSON error bodies too.
    const body = error.response?.data;
    if (body instanceof Blob && body.type.includes("json")) {
      try { error.response.data = JSON.parse(await body.text()); } catch { /* Keep the HTTP status. */ }
    }
    throw error;
  }
}

export function saveDownload({ blob, name }) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = name;
  document.body.append(link);
  try {
    link.click();
  } finally {
    link.remove();
    // Keep the URL briefly so Safari can begin reading the attachment.
    window.setTimeout(() => URL.revokeObjectURL(url), 30_000);
  }
}
