import { apiClient } from "../../../services/apiClient.js";
import { saveApplicationAttachment } from "../../applicant/applications/applicationApi.js";

export const applicationListPath = jobId => "/recruiter/jobs/" + encodeURIComponent(jobId) + "/applications";
const endpoint = (jobId, id) => "/api/v1" + applicationListPath(jobId) +
  (id === undefined ? "" : "/" + encodeURIComponent(id));

export async function listApplications(jobId, page, status, signal) {
  const response = await apiClient.get(endpoint(jobId), { params: { page, size: 10, status }, signal });
  return response.data.data;
}

export async function getApplication(jobId, id, signal) {
  return (await apiClient.get(endpoint(jobId, id), { signal })).data.data;
}

export async function changeApplicationStatus(jobId, { id, revision }, status, signal) {
  const response = await apiClient.patch(endpoint(jobId, id) + "/status", { status, expectedRevision: revision }, { signal });
  const detail = response.data?.data;
  if (response.status !== 200 || detail?.id !== id || detail.jobId !== jobId ||
      detail.status !== status || detail.revision !== revision + 1) throw new Error("Unconfirmed application update");
  return detail;
}

export async function downloadApplication(jobId, id, attachment, signal) {
  const response = await apiClient.get(endpoint(jobId, id) + "/resume", { responseType: "blob", signal });
  if (!signal.aborted) saveApplicationAttachment(response.data, attachment);
}
