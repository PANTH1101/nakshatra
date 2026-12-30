import { apiClient } from "../../services/apiClient.js";

const segment = value => encodeURIComponent(value);
const root = role => "/api/v1/" + role;
export const booking = (role, id) => "/" + role + "/interviews/" + segment(id);
export function parentPath(role, item) {
  const jobs = role === "recruiter" ? "/jobs/" + segment(item.jobId) : "";
  return "/" + role + jobs + "/applications/" + segment(item.applicationId);
}

async function read(url, params, signal) {
  const { data } = await apiClient.get(url, { params, signal });
  if (!data?.data) throw new Error("Missing interview response");
  return data.data;
}

export const agenda = (role, params, signal) => read(root(role) + "/interviews", params, signal);
export const interview = (role, id, signal) => read("/api/v1" + booking(role, id), undefined, signal);
export const rounds = (role, item, page, signal) =>
  read("/api/v1" + parentPath(role, item) + "/interviews", { page, size: 5 }, signal);

function confirmed(response, id, revision) {
  const item = response.data?.data;
  if (!item?.id || (id && item.id !== id) || item.revision !== revision || !Array.isArray(item.allowedActions)) {
    throw new Error("Unconfirmed interview change");
  }
  return item;
}

export async function invite(parent, expectedApplicationRevision, fields, signal) {
  const response = await apiClient.post("/api/v1" + parentPath("recruiter", parent) + "/interviews",
    { ...fields, expectedApplicationRevision }, { signal });
  const result = confirmed(response, null, 0);
  if (response.status !== 201 || result.applicationId !== parent.applicationId || result.jobId !== parent.jobId) {
    throw new Error("Unconfirmed invitation");
  }
  return result;
}

export async function decide(role, item, path, fields, signal) {
  const response = await apiClient.patch("/api/v1" + booking(role, item.id) + "/" + path,
    { ...fields, expectedRevision: item.revision }, { signal });
  if (response.status !== 200) throw new Error("Unconfirmed response");
  return confirmed(response, item.id, item.revision + 1);
}
