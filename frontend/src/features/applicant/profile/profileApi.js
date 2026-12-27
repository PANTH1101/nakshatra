import { apiClient } from "../../../services/apiClient.js";

const path = "/api/v1/applicant/profile";

export async function initializeProfile() {
  await apiClient.post(path);
}

export async function getProfile(signal) {
  return (await apiClient.get(path, { signal })).data.data;
}

export async function updateProfile(profileData) {
  return (await apiClient.put(path, profileData)).data.data;
}

export async function getProfileCompletion(signal) {
  const progress = (await apiClient.get(path + "/completion", { signal })).data.data;
  if (!Number.isFinite(progress?.percentage) || !Array.isArray(progress.missing)) {
    throw new Error("Invalid profile completion response");
  }
  return progress;
}

export async function loadProfile(onInitialize) {
  try {
    return await getProfile();
  } catch (error) {
    if (error.response?.status !== 404) throw error;
    onInitialize();
    await initializeProfile();
    return getProfile();
  }
}
