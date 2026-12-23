import { afterEach, expect, it, vi } from "vitest";
import { apiClient } from "./apiClient.js";
import { currentUserRequest, loginRequest, logoutRequest } from "../features/auth/authApi.js";

const adapter = apiClient.defaults.adapter;
afterEach(() => { apiClient.defaults.adapter = adapter; });

it("uses credentialed session requests, with no bearer or refresh endpoint", async () => {
  const calls = [];
  apiClient.defaults.adapter = async (config) => {
    calls.push(config.method + " " + config.url);
    expect(config.withCredentials).toBe(true);
    expect(config.headers.get("Authorization")).toBeUndefined();
    expect(config.headers.get("X-Requested-With")).toBe("XMLHttpRequest");
    return { status: 200, data: {}, config, headers: {} };
  };
  await loginRequest({});
  await currentUserRequest();
  await logoutRequest();
  expect(calls).toEqual(["post /api/v1/auth/login", "get /api/v1/auth/me", "post /api/v1/auth/logout"]);
});

it("requests a session check on a protected 401 without replaying the operation", async () => {
  const check = vi.fn();
  window.addEventListener("nakshatra:check-session", check);
  try {
    const send = vi.fn(async (config) => Promise.reject({ config, response: { status: 401 } }));
    apiClient.defaults.adapter = send;
    await expect(apiClient.post("/protected")).rejects.toBeDefined();
    expect(send).toHaveBeenCalledOnce();
    expect(check).toHaveBeenCalledOnce();
    await expect(currentUserRequest()).rejects.toBeDefined();
    expect(check).toHaveBeenCalledOnce();
  } finally {
    window.removeEventListener("nakshatra:check-session", check);
  }
});
