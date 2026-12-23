import axios from "axios";

export const apiClient = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || "",
  withCredentials: true,
  headers: { "X-Requested-With": "XMLHttpRequest" },
  timeout: 15000,
});

// Never replay a write. Recheck the current session if a protected request is denied.
apiClient.interceptors.response.use(undefined, (error) => {
  if (error.response?.status === 401 && !error.config?.url?.startsWith("/api/v1/auth/")) {
    window.dispatchEvent(new Event("nakshatra:check-session"));
  }
  return Promise.reject(error);
});
