import { apiClient } from "../../../../services/apiClient.js";

function path({ resumeId, versionId, parseId }) {
  return "/api/v1/applicant/resumes/" + encodeURIComponent(resumeId) + "/versions/" +
    encodeURIComponent(versionId) + "/parses" + (parseId ? "/" + encodeURIComponent(parseId) : "");
}

export async function getDisclosure(source, signal) {
  return (await apiClient.get(path(source) + "/disclosure", { signal })).data.data;
}

export async function startParse(source, consentVersion, signal) {
  return (await apiClient.post(path(source), { consentVersion }, { signal })).data.data;
}

export async function getParse(source, signal) {
  return (await apiClient.get(path(source), { signal })).data.data;
}

export function discardParse(source, signal) {
  return apiClient.delete(path(source), { signal });
}

export async function confirmParse(source, changes, signal) {
  return (await apiClient.post(path(source) + "/confirm", changes, { signal })).data.data;
}
