import { StrictMode } from "react";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthContext } from "../../app/authContextValue.js";
import { apiClient } from "../../services/apiClient.js";
import { ProfilePage } from "./profile/ProfilePage.jsx";
import { ApplicantOverview } from "./ApplicantOverview.jsx";

const adapter = apiClient.defaults.adapter;
const profilePath = "/api/v1/applicant/profile";
const resumesPath = "/api/v1/applicant/resumes";
const sample = { fullName: "Mira Vale", skills: [], education: [], workExperience: [], projects: [] };

afterEach(() => { apiClient.defaults.adapter = adapter; });

function mount(overrides = {}) {
  const requests = [];
  const handlers = {
    [profilePath]: () => sample,
    [profilePath + "/completion"]: () => ({ percentage: 33, missing: ["skills", "location"] }),
    [resumesPath]: () => ({ resumes: [] }),
    ...overrides,
  };
  apiClient.defaults.adapter = async (config) => {
    requests.push(config.method + " " + config.url);
    const data = await handlers[config.url]();
    return { config, status: 200, headers: {}, data: { success: true, data } };
  };
  const router = createMemoryRouter([
    { path: "/applicant", element: <ApplicantOverview /> },
    { path: "/applicant/profile", element: <ProfilePage /> },
    { path: "/applicant/resumes", element: <p>Resume library</p> },
  ], { initialEntries: ["/applicant"] });
  render(<StrictMode><AuthContext.Provider value={{ user: { userId: "sample", role: "APPLICANT" } }}>
    <RouterProvider router={router} />
  </AuthContext.Provider></StrictMode>);
  return requests;
}

it("shows the signed-in applicant’s completion and default resume using only metadata", async () => {
  const requests = mount({ [resumesPath]: () => ({ resumes: [
    { displayName: "Archived", deletionPending: true },
    { displayName: "Alternate" },
    { displayName: "Design", preferred: true },
  ] }) });
  expect(await screen.findByRole("heading", { name: "Welcome back, Mira." })).toBeVisible();
  expect(await screen.findByRole("progressbar")).toHaveAttribute("aria-valuenow", "33");
  expect(screen.getByText("2 saved resumes")).toBeVisible();
  expect(screen.getByText("Design")).toBeVisible();
  expect(screen.getByRole("link", { name: "Manage resumes" })).toHaveAttribute("href", "/applicant/resumes");
  expect(requests.sort()).toEqual([profilePath, profilePath + "/completion", resumesPath].map((url) => "get " + url));
});

it("offers first steps without creating an empty profile on a visit", async () => {
  const requests = mount({ [profilePath]: () => { throw { response: { status: 404 } }; } });
  expect(await screen.findByRole("link", { name: "Create my profile" })).toHaveAttribute("href", "/applicant/profile");
  expect(await screen.findByText(/No resumes yet/)).toBeVisible();
  expect(requests.sort()).toEqual(["get " + profilePath, "get " + resumesPath]);
});

it("retries only the failed summary and keeps the other one usable", async () => {
  let first = true;
  const requests = mount({ [resumesPath]: () => {
    if (first) {
      first = false;
      throw { response: { status: 503 } };
    }
    return { resumes: [] };
  } });
  fireEvent.click(await screen.findByRole("button", { name: "Retry" }));
  expect(await screen.findByText(/No resumes yet/)).toBeVisible();
  expect(await screen.findByRole("progressbar")).toBeVisible();
  expect(requests.filter((item) => item.endsWith(profilePath))).toHaveLength(1);
  expect(requests.filter((item) => item.endsWith(resumesPath))).toHaveLength(2);
});

it("opens the existing source picker without submitting a document and closes back to the editor", async () => {
  const requests = mount();
  fireEvent.click(await screen.findByRole("link", { name: "Autofill from resume" }));
  const dialog = await screen.findByRole("dialog", { name: /autofill profile with AI/i });
  expect(within(dialog).getByRole("button", { name: /choose a saved resume/i })).toBeEnabled();
  expect(within(dialog).getByRole("button", { name: /upload a new resume/i })).toBeEnabled();
  fireEvent.keyDown(dialog, { key: "Escape" });
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(await screen.findByLabelText("Full name")).toHaveValue(sample.fullName);
  expect(requests.every((call) => call.startsWith("get ") && !call.includes("/parses"))).toBe(true);
});
