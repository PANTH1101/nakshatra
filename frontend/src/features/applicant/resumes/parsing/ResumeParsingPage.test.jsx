import { StrictMode } from "react";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthProvider } from "../../../../app/AuthContext.jsx";
import { ProtectedRoute } from "../../../../app/ProtectedRoute.jsx";
import { apiClient } from "../../../../services/apiClient.js";
import { ResumePage } from "../ResumePage.jsx";
import { extractionUrl, rememberedJob } from "./parsingModel.js";
import { ResumeParsingPage } from "./ResumeParsingPage.jsx";

const adapter = apiClient.defaults.adapter;
const uploadedAt = "2026-12-20T12:00:00Z";
const versions = [
  { id: "v2", versionNumber: 2, originalFilename: "latest.docx", sizeBytes: 1000, uploadedAt,
    contentType: "application/vnd.openxmlformats-officedocument.wordprocessingml.document" },
  { id: "v1", versionNumber: 1, originalFilename: "older.pdf", sizeBytes: 1000, uploadedAt, contentType: "application/pdf" },
];
const resume = { id: "resume", displayName: "Sample résumé", deletionPending: false };
const profile = { fullName: "Current name", headline: "Keep this headline", skills: ["Kotlin"],
  education: [{ institution: "Current University" }], workExperience: [], projects: [{ name: "Saved project" }] };
const disclosure = { text: "Google Gemini receives extracted resume text. Profile updates require confirmation.", consentVersion: "server-version" };
const candidateDraft = { fullName: "Sample Applicant", phone: "+12025550100", location: "Sample City",
  summary: "A synthetic professional summary.", skills: ["Java"], education: [{ institution: "Sample University" }],
  workExperience: [], projects: [], email: "unsupported@example.invalid", certifications: [],
  professionalLinks: [{ label: "GitHub", url: "https://github.com/example" }] };
const ready = { id: "active", status: "READY_FOR_REVIEW", profileRevision: 7, candidateDraft };
const root = "/api/v1/applicant/resumes";
const base = root + "/resume/versions/v1/parses";
const job = base + "/active";
const review = extractionUrl("resume", "v1", "active");
const auth = { userId: "applicant", roles: ["APPLICANT"], role: "APPLICANT" };

function http(status, message = "Private provider payload") {
  throw { response: { status, data: { message } } };
}

function setup({ initial = review, handlers = {}, strict = true } = {}) {
  const calls = [];
  const routes = {
    "get /api/v1/auth/me": () => auth,
    "get /api/v1/applicant/profile": () => profile,
    ["get " + root]: () => ({ resumes: [resume] }),
    ["get " + root + "/resume"]: () => ({ resume, versions }),
    ["get " + base + "/disclosure"]: () => disclosure,
    ["post " + base]: () => ready,
    ["get " + job]: () => ready,
    ["post " + job + "/confirm"]: () => profile,
    ["delete " + job]: () => null,
    ...handlers,
  };
  apiClient.defaults.adapter = async (config) => {
    const request = config.method + " " + config.url;
    calls.push({ request, data: config.data ? JSON.parse(config.data) : undefined, signal: config.signal });
    expect(config.withCredentials).toBe(true);
    expect(config.headers.get("X-Requested-With")).toBe("XMLHttpRequest");
    try {
      const result = await routes[request](config);
      return { config, status: 200, headers: {}, data: { success: true, data: result } };
    } catch (error) {
      throw Object.assign(error, { config });
    }
  };
  const router = createMemoryRouter([
    { element: <ProtectedRoute allowedRoles={["APPLICANT"]} />, children: [
      { path: "/applicant/resumes", element: <ResumePage /> },
      { path: "/applicant/resumes/:resumeId/versions/:versionId/extract/:parseId?", element: <ResumeParsingPage /> },
      { path: "/applicant/profile", element: <h1>My Profile</h1> },
    ] },
    { path: "/login", element: <h1>Sign in again</h1> },
  ], { initialEntries: [initial] });
  const app = <AuthProvider><RouterProvider router={router} /></AuthProvider>;
  const rendered = render(strict ? <StrictMode>{app}</StrictMode> : app);
  return { calls, router, rendered };
}

const consentRoute = extractionUrl("resume", "v1");
const press = (name) => fireEvent.click(screen.getByRole("button", { name }));
const select = (name) => fireEvent.click(screen.getByRole("checkbox", { name }));
const proposedName = () => screen.findByLabelText("Proposed Full name");
const readyConsent = () => screen.findByRole("checkbox", { name: /I consent/ });

afterEach(() => {
  apiClient.defaults.adapter = adapter;
  sessionStorage.clear();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

it("selects the exact historical version, requires affirmative consent and opens the backend job", async () => {
  const { router, calls } = setup({ initial: "/applicant/resumes" });
  expect(await screen.findByRole("button", { name: "Extract with AI" })).toBeVisible();
  fireEvent.click(await screen.findByRole("button", { name: "Version history, 2 versions" }));
  fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Extract with AI from version 1" }));
  expect(await readyConsent()).not.toBeChecked();
  expect(screen.getByText("Version 1 · older.pdf")).toBeVisible();
  expect(screen.getByText(disclosure.text)).toBeVisible();
  expect(screen.getByRole("button", { name: "Start extraction" })).toBeDisabled();
  select(/I consent/);
  press("Start extraction");
  await proposedName();
  expect(router.state.location.pathname).toBe(review);
  expect(calls.filter(({ request }) => request === "post " + base).map(({ data }) => data))
    .toEqual([{ consentVersion: "server-version" }]);
  expect(rememberedJob(auth.userId, "resume", "v1")).toBe("active");
});

it("resumes a known job after leaving and opens a bookmarked job without submitting again", async () => {
  const { router, calls } = setup();
  await proposedName();
  await act(async () => { await router.navigate("/applicant/resumes"); });
  press("Version history, 2 versions");
  fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Extract with AI from version 1" }));
  await proposedName();
  expect(router.state.location.pathname).toBe(review);
  expect(calls.some(({ request }) => request.startsWith("post "))).toBe(false);
  expect(Object.values(sessionStorage)).toEqual(["active"]);
});

it("shows a disabled provider without leaking the response or retrying the write", async () => {
  const { calls } = setup({ initial: consentRoute, handlers: { ["post " + base]: () => http(409) } });
  await readyConsent();
  select(/I consent/);
  press("Start extraction");
  expect(await screen.findByText(/AI extraction is currently disabled/)).toBeVisible();
  expect(screen.queryByText("Private provider payload")).not.toBeInTheDocument();
  expect(screen.getByRole("button", { name: "Start extraction" })).toBeDisabled();
  expect(calls.filter(({ request }) => request === "post " + base)).toHaveLength(1);
});

it("retrieves renewed disclosure and requires new consent after a rejected consent version", async () => {
  let current = disclosure;
  const { calls } = setup({ initial: consentRoute, handlers: {
    ["get " + base + "/disclosure"]: () => current,
    ["post " + base]: ({ data }) => {
      if (JSON.parse(data).consentVersion === disclosure.consentVersion) {
        current = { ...disclosure, consentVersion: "renewed", text: "Updated backend disclosure" };
        http(400);
      }
      return ready;
    },
  } });
  await readyConsent();
  select(/I consent/);
  press("Start extraction");
  expect(await screen.findByText("Updated backend disclosure")).toBeVisible();
  expect(await readyConsent()).not.toBeChecked();
  select(/I consent/);
  press("Start extraction");
  await proposedName();
  expect(calls.filter(({ request }) => request === "post " + base).map(({ data }) => data.consentVersion))
    .toEqual(["server-version", "renewed"]);
});

it("polls sequentially and stops scheduling checks after the draft is ready", async () => {
  let count = 0;
  const next = Promise.withResolvers();
  setup({ strict: false, handlers: { ["get " + job]: () => (++count === 1 ? { ...ready, status: "QUEUED" } : next.promise) } });
  await screen.findByText("Your resume is queued for extraction.");
  await waitFor(() => expect(count).toBe(2), { timeout: 3500 });
  vi.useFakeTimers();
  await act(() => vi.advanceTimersByTimeAsync(6000));
  expect(count).toBe(2);
  await act(async () => next.resolve(ready));
  expect(screen.getByLabelText("Proposed Full name")).toBeVisible();
  await act(() => vi.advanceTimersByTimeAsync(6000));
  expect(count).toBe(2);
});

it("aborts a pending status request when leaving the review", async () => {
  const pending = Promise.withResolvers();
  const { calls, router } = setup({ handlers: { ["get " + job]: () => pending.promise } });
  await waitFor(() => expect(calls.some(({ request }) => request === "get " + job)).toBe(true));
  const request = calls.find((entry) => entry.request === "get " + job);
  await act(async () => { await router.navigate("/applicant/resumes"); });
  expect(request.signal.aborted).toBe(true);
  await act(async () => pending.resolve(ready));
  expect(screen.queryByLabelText("Proposed Full name")).not.toBeInTheDocument();
});

it("reviews existing and proposed values, edits fields and submits only explicit selections at the captured revision", async () => {
  const { calls } = setup();
  expect(await proposedName()).toHaveValue("Sample Applicant");
  expect(screen.getByText("Current name")).toBeVisible();
  expect(screen.getByLabelText("Proposed GitHub URL")).toHaveValue("https://github.com/example");
  expect(screen.queryByText("unsupported@example.invalid")).not.toBeInTheDocument();
  expect(screen.getByRole("button", { name: /Confirm selected fields/ })).toBeDisabled();
  fireEvent.change(screen.getByLabelText("Proposed Full name"), { target: { value: "Edited name" } });
  fireEvent.change(screen.getByLabelText("Proposed Professional summary"), { target: { value: "Unselected edit" } });
  select("Update Full name");
  press(/Confirm selected fields/);
  expect(await screen.findByText("Profile updated")).toBeVisible();
  expect(screen.getByRole("link", { name: "View updated profile" })).toHaveAttribute("href", "/applicant/profile");
  expect(screen.queryByLabelText("Proposed Full name")).not.toBeInTheDocument();
  expect(calls.find(({ request }) => request.endsWith("/confirm")).data).toEqual({
    expectedProfileRevision: 7, changes: { selectedFields: ["FULL_NAME"], values: { fullName: "Edited name" } },
  });
  expect(rememberedJob(auth.userId, "resume", "v1")).toBeNull();
});

it("combines current entries and requires an explicit second confirmation for an emptied collection", async () => {
  const { calls } = setup();
  await proposedName();
  const skills = within(screen.getByRole("region", { name: "Skills" }));
  expect(skills.getByText(/replaces every current entry/)).toBeVisible();
  fireEvent.click(skills.getByRole("button", { name: "Add current entries" }));
  expect(skills.getByRole("button", { name: "Remove Kotlin" })).toBeVisible();
  const education = within(screen.getByRole("region", { name: "Education" }));
  fireEvent.click(education.getByRole("button", { name: "Add education" }));
  const second = within(education.getByRole("group", { name: "Education 2" }));
  fireEvent.change(second.getByRole("textbox", { name: "Institution" }), { target: { value: "Edited University" } });
  fireEvent.click(education.getByRole("button", { name: "Remove education 1" }));
  press("Remove Java");
  press("Remove Kotlin");
  select("Replace Skills");
  select("Replace Education");
  press(/Confirm selected fields/);
  expect(screen.getByRole("dialog", { name: "Clear selected collections?" })).toBeVisible();
  expect(calls.some(({ request }) => request.endsWith("/confirm"))).toBe(false);
  press("Clear and confirm");
  await screen.findByText("Profile updated");
  expect(calls.find(({ request }) => request.endsWith("/confirm")).data.changes).toEqual({
    selectedFields: ["SKILLS", "EDUCATION"],
    values: { skills: [], education: [{ institution: "Edited University", degree: null, fieldOfStudy: null, startDate: null, endDate: null }] },
  });
});

it("rejects a selected empty or invalid scalar before submitting", async () => {
  const { calls } = setup();
  await proposedName();
  fireEvent.change(screen.getByLabelText("Proposed Full name"), { target: { value: "" } });
  fireEvent.change(screen.getByLabelText("Proposed GitHub URL"), { target: { value: "javascript:alert(1)" } });
  select("Update Full name");
  select("Update GitHub URL");
  press(/Confirm selected fields/);
  expect(screen.getByText(/Enter a value or leave/)).toBeVisible();
  expect(screen.getByText(/Enter a valid HTTP/)).toBeVisible();
  expect(calls.some(({ request }) => request.endsWith("/confirm"))).toBe(false);
});

it("keeps edits after a revision conflict and warns before navigating away", async () => {
  const { router } = setup({ handlers: { ["post " + job + "/confirm"]: () => http(409) } });
  fireEvent.change(await proposedName(), { target: { value: "Edited while reviewing" } });
  select("Update Full name");
  press(/Confirm selected fields/);
  expect(await screen.findByText("Your profile changed")).toBeVisible();
  expect(screen.getByLabelText("Proposed Full name")).toHaveValue("Edited while reviewing");
  expect(screen.getByRole("button", { name: /Confirm selected fields/ })).toBeDisabled();
  const confirm = vi.spyOn(window, "confirm").mockReturnValue(false);
  const event = new Event("beforeunload", { cancelable: true });
  window.dispatchEvent(event);
  expect(event.defaultPrevented).toBe(true);
  await act(async () => { await router.navigate("/applicant/resumes"); });
  expect(confirm).toHaveBeenCalled();
  expect(router.state.location.pathname).toBe(review);
});

it("discards after confirmation and clears the review and remembered job ID", async () => {
  const { calls } = setup();
  await proposedName();
  press("Discard draft");
  expect(screen.getByRole("dialog", { name: "Discard this extraction?" })).toBeVisible();
  press("Discard extraction");
  expect(await screen.findByText("Draft discarded")).toBeVisible();
  expect(calls.some(({ request }) => request === "delete " + job)).toBe(true);
  expect(screen.queryByLabelText("Proposed Full name")).not.toBeInTheDocument();
  expect(rememberedJob(auth.userId, "resume", "v1")).toBeNull();
});

it.each([
  ["EXPIRED", null, "Draft expired"],
  ["DISCARDED", null, "Draft discarded"],
  ["FAILED", "NO_TEXT", /no readable text/],
  ["FAILED", "PROVIDER_CONFIGURATION", /service configuration issue/],
  ["FAILED", "PROVIDER_UNAVAILABLE", /busy, timed out/],
])("handles %s with safe user-facing text", async (status, failureCode, message) => {
  setup({ handlers: { ["get " + job]: () => ({ id: "active", status, failureCode }) } });
  expect(await screen.findByText(message)).toBeVisible();
  expect(screen.queryByLabelText("Proposed Full name")).not.toBeInTheDocument();
});

it("allows a manual status check after a connection failure", async () => {
  let fail = true;
  setup({ handlers: { ["get " + job]: () => { if (fail) throw new Error("offline"); return ready; } } });
  expect(await screen.findByText(/Unable to reach the server/)).toBeVisible();
  fail = false;
  press("Check status again");
  await proposedName();
});

it("returns to sign-in when the authenticated session expires", async () => {
  let authenticated = true;
  setup({ handlers: {
    "get /api/v1/auth/me": () => authenticated ? auth : http(401),
    ["get " + job]: () => { authenticated = false; http(401); },
  } });
  expect(await screen.findByRole("heading", { name: "Sign in again" })).toBeVisible();
});

it("shows safe extraction warnings without selecting or submitting omitted fields", async () => {
  const { calls } = setup({ handlers: { ["get " + job]: () => ({ ...ready, candidateDraft: {
    ...candidateDraft, phone: null, projects: [{ name: "Recovered project", url: null }],
    warnings: [
      { field: "PHONE_NUMBER", action: "FIELD_OMITTED", constraint: "PHONE_FORMAT" },
      { field: "PROJECT_URL", action: "FIELD_OMITTED", rejectedValue: "unsafe-hidden-value" },
      { field: "UNKNOWN_PRIVATE_VALUE", action: "FIELD_OMITTED" },
    ],
  } }) } });
  await proposedName();
  expect(screen.getByText("Review extraction adjustments")).toBeVisible();
  expect(screen.getByText(/^Phone number — Left blank/)).toBeVisible();
  expect(screen.getByText(/^Project URL — Left blank/)).toBeVisible();
  expect(screen.getByLabelText("Proposed Phone number")).toHaveValue("");
  expect(screen.queryByText(/unsafe-hidden-value|UNKNOWN_PRIVATE_VALUE/)).not.toBeInTheDocument();
  select("Update Full name");
  press(/Confirm selected fields/);
  await screen.findByText("Profile updated");
  expect(calls.find(({ request }) => request === "post " + job + "/confirm").data.changes)
    .toEqual({ selectedFields: ["FULL_NAME"], values: { fullName: candidateDraft.fullName } });
});

it("moves keyboard focus within the review while preserving the applicant’s selections", async () => {
  const { calls } = setup();
  await proposedName();
  const scroll = vi.fn();
  const heading = screen.getByRole("heading", { name: "Skills" });
  heading.scrollIntoView = scroll;
  select("Update Full name");
  fireEvent.change(screen.getByRole("combobox", { name: /Review by section/ }), { target: { value: "skills" } });
  expect(heading).toHaveFocus();
  expect(scroll).toHaveBeenCalledOnce();
  press("Review actions");
  expect(screen.getByRole("group", { name: "Confirmation controls" })).toHaveFocus();
  expect(screen.getByRole("checkbox", { name: "Update Full name" })).toBeChecked();
  expect(calls.some(({ request }) => request.endsWith("/confirm"))).toBe(false);
});
