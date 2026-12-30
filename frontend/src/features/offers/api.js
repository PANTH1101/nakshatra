import { apiClient } from "../../services/apiClient.js";

const segment = encodeURIComponent;
export const offerPath = (role, id) => "/" + role + "/offers" + (id ? "/" + segment(id) : "");
export const applicationPath = (role, item) => (role === "recruiter"
  ? "/recruiter/jobs/" + segment(item.jobId) : "/applicant") + "/applications/" + segment(item.applicationId);
const nested = parent => "/api/v1" + applicationPath("recruiter", parent) + "/offers";

async function read(path, params, signal) {
  const response = await apiClient.get(path, { params, signal });
  if (!response.data?.data) throw new Error("Missing offer response");
  return response.data.data;
}

export const listOffers = (role, params, signal) => read("/api/v1" + offerPath(role), params, signal);
export const getOffer = (role, id, signal) => read("/api/v1" + offerPath(role, id), undefined, signal);
export const recruiterHistory = (parent, page, signal) => read(nested(parent), { page, size: 5 }, signal);

function confirmed(response, status, expected) {
  const result = response.data?.data;
  if (response.status !== status || !result?.summary?.id || !result.terms || !Array.isArray(result.allowedActions)
      || Object.entries(expected).some(([key, value]) => result.summary[key] !== value)) {
    throw new Error("Unconfirmed offer change");
  }
  return result;
}

export async function issue(parent, expectedApplicationRevision, fields, signal) {
  const response = await apiClient.post(nested(parent), { ...fields, expectedApplicationRevision }, { signal });
  return confirmed(response, 201, { ...parent, status: "PENDING", revision: 0 });
}

const outcomes = { withdraw: "WITHDRAWN", replace: "PENDING", accept: "ACCEPTED", decline: "DECLINED" };

export async function decide(role, item, action, fields, signal) {
  const { id, applicationId, jobId, revision } = item.summary;
  const response = await apiClient.patch("/api/v1" + offerPath(role, id) + "/" + action,
    { ...fields, expectedRevision: revision, expectedApplicationRevision: item.applicationRevision }, { signal });
  const expected = action === "replace" ? { revision: 0 } : { id, revision: revision + 1 };
  const result = confirmed(response, 200, { ...expected, applicationId, jobId, status: outcomes[action] });
  if ((action === "replace" && result.summary.id === id) || (action === "accept"
      && (result.applicationStatus !== "HIRED" || result.applicationRevision !== item.applicationRevision + 1))) {
    throw new Error("Unconfirmed offer decision");
  }
  return result;
}

export const applicantHistory = (applicationId, page, signal) =>
  read("/api/v1" + applicationPath("applicant",{ applicationId }) + "/offers", { page, size: 5 }, signal);
