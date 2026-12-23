import { StrictMode } from "react";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import { act, render, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import * as api from "../features/auth/authApi.js";
import { AuthProvider } from "./AuthContext.jsx";
import { ProtectedRoute } from "./ProtectedRoute.jsx";
import { PublicOnlyRoute } from "./PublicOnlyRoute.jsx";
import { useAuth } from "./useAuth.js";

const applicant = { data: { userId: "a", role: "APPLICANT", roles: ["APPLICANT"] } };
let auth;
function Probe() {
  auth = useAuth();
  return <div>{auth.status}</div>;
}
function mount(path = "/applicant") {
  return render(
    <StrictMode>
      <AuthProvider>
        <Probe />
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route element={<ProtectedRoute allowedRoles={["APPLICANT"]} />}>
              <Route path="/applicant" element={<p>Dashboard</p>} />
            </Route>
            <Route element={<PublicOnlyRoute />}>
              <Route path="/login" element={<p>Login</p>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    </StrictMode>
  );
}
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("waits for one StrictMode bootstrap and restores again after a reload", async () => {
  const start = Promise.withResolvers();
  const read = vi.spyOn(api, "currentUserRequest").mockResolvedValue(applicant).mockReturnValueOnce(start.promise);
  const page = mount();
  expect(screen.getByText("INITIALIZING")).toBeTruthy();
  expect(screen.queryByText("Login")).toBeNull();
  start.resolve(applicant);
  await screen.findByText("Dashboard");
  expect(read).toHaveBeenCalledOnce();
  page.unmount();
  mount("/login");
  await screen.findByText("Dashboard");
  expect(read).toHaveBeenCalledTimes(2);
});

it("redirects only on a confirmed 401 and respects role restrictions", async () => {
  vi.spyOn(api, "currentUserRequest").mockRejectedValueOnce({ response: { status: 401 } })
    .mockResolvedValue({ data: { userId: "b", role: "ADMIN", roles: ["ADMIN"] } });
  const page = mount();
  await screen.findByText("Login");
  page.unmount();
  mount();
  await screen.findByText("Access denied");
});

it.each([403, 429, 503, 0, 200])("keeps a failed session check recoverable (%i)", async (status) => {
  const read = vi.spyOn(api, "currentUserRequest");
  if (status === 200) read.mockResolvedValueOnce({ data: {} });
  else read.mockRejectedValueOnce({ response: { status } });
  read.mockResolvedValue(applicant);
  mount();
  await screen.findByText("CHECK_FAILED");
  await act(async () => auth.retrySession());
  await screen.findByText("Dashboard");
});

it("ignores a late anonymous bootstrap after login", async () => {
  const start = Promise.withResolvers();
  vi.spyOn(api, "currentUserRequest").mockReturnValue(start.promise);
  vi.spyOn(api, "loginRequest").mockResolvedValue(applicant);
  mount();
  await act(async () => { await auth.login({}); start.reject({ response: { status: 401 } }); });
  await screen.findByText("Dashboard");
});

it("ignores a late successful check after logout", async () => {
  const late = Promise.withResolvers();
  vi.spyOn(api, "currentUserRequest").mockResolvedValueOnce(applicant).mockReturnValue(late.promise);
  vi.spyOn(api, "logoutRequest").mockResolvedValue({});
  mount();
  await screen.findByText("Dashboard");
  await act(async () => { auth.retrySession(); await auth.logout(); late.resolve(applicant); });
  await screen.findByText("Login");
});

it("reports incomplete logout when the server cannot be reached", async () => {
  vi.spyOn(api, "currentUserRequest").mockResolvedValue(applicant);
  vi.spyOn(api, "logoutRequest").mockRejectedValue(new Error());
  mount();
  await screen.findByText("Dashboard");
  await act(async () => expect((await auth.logout()).serverRevoked).toBe(false));
  await waitFor(() => expect(auth.isAuthenticated).toBe(false));
});

it("rechecks after another tab signs out while an earlier session read is pending", async () => {
  const stale = Promise.withResolvers();
  let channel;
  vi.stubGlobal("BroadcastChannel", class {
    constructor() { channel = this; }
    close() {}
  });
  const read = vi.spyOn(api, "currentUserRequest").mockReturnValueOnce(stale.promise)
    .mockRejectedValueOnce({ response: { status: 401 } });
  mount();
  await act(async () => channel.onmessage({ data: "changed" }));
  await screen.findByText("Login");
  await act(async () => stale.resolve(applicant));
  expect(read).toHaveBeenCalledTimes(2);
  expect(screen.getByText("Login")).toBeTruthy();
});
