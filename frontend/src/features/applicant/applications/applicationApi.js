import { apiClient } from "../../../services/apiClient.js";
import { saveDownload } from "../resumes/resumeApi.js";

const root = "/api/v1/applicant/applications";
const path = id => root + "/" + encodeURIComponent(id);

export async function applications(page, signal, status) {
  const response = await apiClient.get(root, { params: { page, size: 10, ...(status ? { status } : {}) }, signal });
  return response.data.data;
}

export async function application(id, signal) {
  return (await apiClient.get(path(id), { signal })).data.data;
}

export async function existingApplication(jobId, signal) {
  const path = "/api/v1/applicant/jobs/" + encodeURIComponent(jobId) + "/application";
  return (await apiClient.get(path, { signal })).data.data;
}

export async function submitApplication(jobId, resumeId, resumeVersionId) {
  const response = await apiClient.post("/api/v1/applicant/jobs/" + encodeURIComponent(jobId) + "/applications",
    { resumeId, resumeVersionId });
  const id = response.data?.data?.id;
  if (response.status !== 201 || !id) throw new Error("Unconfirmed submission");
  return id;
}

export async function withdrawApplication(id, expectedRevision) {
  return (await apiClient.post(path(id) + "/withdraw", { expectedRevision })).data.data;
}

const extensions = {
  "application/pdf": "pdf",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document": "docx",
};

export async function downloadAttachment(id, attachment, signal) {
  const response = await apiClient.get(path(id) + "/resume", { responseType: "blob", signal });
  if (!signal.aborted) saveApplicationAttachment(response.data, attachment);
}

export function saveApplicationAttachment(blob, attachment) {
  const type = blob?.type?.split(";")[0];
  if (!(blob instanceof Blob) || !Object.hasOwn(extensions, type) || type !== attachment.contentType ||
      !blob.size || blob.size !== attachment.sizeBytes) throw new Error("Invalid attachment");
  const base = (attachment.originalFilename || "resume").split(/[\\/]/).pop()
    .replace(/\.[^.]*$/, "").replace(/[<>:"|?*\p{C}]/gu, "_").replace(/^[. ]+|[. ]+$/g, "").slice(0, 130);
  saveDownload({ blob, name: (base || "resume") + "." + extensions[type] });
}
