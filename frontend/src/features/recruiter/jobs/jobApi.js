import { apiClient } from "../../../services/apiClient.js";

export const jobsPath = "/recruiter/jobs";
const base = "/api/v1" + jobsPath;
const item = id => base + "/" + encodeURIComponent(id);

export async function listJobs(status, page, signal) {
  const response = await apiClient.get(base, { params: { status, page, size: 10 }, signal });
  return response.data.data;
}

export async function getJob(id, signal) {
  const response = await apiClient.get(item(id), { signal });
  return response.data.data;
}

export async function saveJob(job, fields) {
  const response = job
    ? await apiClient.put(item(job.id), { ...fields, expectedRevision: job.revision })
    : await apiClient.post(base, fields);
  return response.data.data;
}

export async function changeStatus(job, action) {
  const expectedRevision = job.revision;
  if (action === "delete") {
    await apiClient.delete(item(job.id), { params: { expectedRevision } });
    return;
  }
  const response = await apiClient.post(item(job.id) + "/" + action, { expectedRevision });
  return response.data.data;
}
