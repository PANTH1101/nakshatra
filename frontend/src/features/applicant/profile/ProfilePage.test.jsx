import { StrictMode } from "react";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthProvider } from "../../../app/AuthContext.jsx";
import { ProtectedRoute } from "../../../app/ProtectedRoute.jsx";
import { apiClient } from "../../../services/apiClient.js";
import { ResumeParsingPage } from "../resumes/parsing/ResumeParsingPage.jsx";
import { ProfilePage } from "./ProfilePage.jsx";

const original = apiClient.defaults.adapter;
const path = "/api/v1/applicant/profile";
const blank = { skills: [], education: [], workExperience: [], projects: [] };
const complete = {
  fullName: "Asha", headline: "Developer", summary: "About", phoneNumber: "+919876543210",
  city: "Pune", state: "Maharashtra", country: "India", location: "Remote",
  githubUrl: "https://github.com/example", linkedinUrl: "https://linkedin.com/in/example",
  portfolioUrl: "https://example.org", skills: ["Java"],
  education: [{ institution: "College", degree: "BE", fieldOfStudy: "IT", startDate: "2020-01-01", endDate: null }],
  workExperience: [{ employer: "Example", title: "Intern", description: "Testing", startDate: null, endDate: null }],
  projects: [{ name: "Notes", description: "Writing", url: "https://example.org" }],
};

afterEach(() => {
  apiClient.defaults.adapter = original;
  sessionStorage.clear();
  vi.restoreAllMocks();
});

function fail(status, errors = []) {
  throw { response: { status, data: { message: "Request failed", errors } } };
}

// Exercise the real client, interceptor, session provider and role guard at the HTTP boundary.
function mount({ read = () => blank, initialize, write = (data) => data,
  progress = () => ({ percentage: 0, missing: ["fullName", "location", "skills"] }),
  extra = {},
  session = () => ({ userId: "a", role: "APPLICANT", roles: ["APPLICANT"] }) } = {}) {
  const calls = [];
  apiClient.defaults.adapter = async (config) => {
    const { url, method } = config;
    const op = method + " " + url;
    calls.push(op);
    try {
      expect(config.withCredentials).toBe(true);
      expect(config.headers.get("X-Requested-With")).toBe("XMLHttpRequest");
      const handlers = {
        "get /api/v1/auth/me": session,
        ["get " + path]: read,
        ["post " + path]: initialize,
        ["put " + path]: () => write(JSON.parse(config.data)),
        ["get " + path + "/completion"]: progress,
        ...extra,
      };
      const data = await handlers[op](config);
      return { config, status: 200, headers: {}, data: { success: true, data } };
    } catch (error) {
      throw Object.assign(error, { config });
    }
  };
  const router = createMemoryRouter([
    { element: <ProtectedRoute allowedRoles={["APPLICANT"]} />,
      children: [
        { path: "/applicant/profile", element: <ProfilePage /> },
        { path: "/applicant/resumes/:resumeId/versions/:versionId/extract/:parseId?", element: <ResumeParsingPage /> },
      ] },
    { path: "/login", element: <p>Sign in again</p> },
    { path: "/", element: <p>Home</p> },
  ], { initialEntries: ["/applicant/profile"] });
  render(<StrictMode><AuthProvider><RouterProvider router={router} /></AuthProvider></StrictMode>);
  return { calls, router };
}

const change = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const click = (name) => fireEvent.click(screen.getByRole("button", { name }));
const ready = () => screen.findByLabelText("Full name");

it("initializes only after a 404 and loads exactly once under StrictMode", async () => {
  const first = Promise.withResolvers();
  const creation = Promise.withResolvers();
  const read = vi.fn().mockReturnValueOnce(first.promise).mockReturnValue(blank);
  const { calls } = mount({ read, initialize: () => creation.promise });
  await screen.findByText("Loading your profile…");
  await waitFor(() => expect(read).toHaveBeenCalledOnce());
  first.reject({ response: { status: 404 } });
  await screen.findByText("Setting up your profile…");
  creation.resolve();
  await screen.findByText("0%");
  expect(calls).toEqual(["get /api/v1/auth/me", "get " + path, "post " + path, "get " + path, "get " + path + "/completion"]);
  expect(screen.getByText("No skills added yet.")).toBeVisible();
});

it("saves a full replacement without ownership fields and refreshes completion after confirmation", async () => {
  const save = Promise.withResolvers();
  const write = vi.fn(() => save.promise);
  const progress = vi.fn().mockReturnValueOnce({ percentage: 67, missing: ["location"] })
    .mockReturnValue({ percentage: 100, missing: [] });
  mount({ read: () => ({ ...complete, userId: "ignored" }), write, progress });
  await screen.findByText("67%");
  expect(screen.getByRole("progressbar", { name: "Profile completion" })).toHaveAttribute("aria-valuenow", "67");
  change("Full name", "Edited");
  click("Save changes");
  await screen.findByText("Saving…");
  expect(screen.getByLabelText("Full name")).toBeDisabled();
  expect(screen.queryByText("Changes saved")).toBeNull();
  expect(write).toHaveBeenCalledWith({ ...complete, fullName: "Edited" });
  save.resolve(write.mock.calls[0][0]);
  await screen.findByText("100%");
  expect(screen.getByRole("progressbar", { name: "Profile completion" })).toHaveAttribute("aria-valuenow", "100");
  expect(screen.getByText("Changes saved")).toBeVisible();
});

it("trims skills, rejects duplicates and blanks, and removes tags", async () => {
  mount();
  await ready();
  change("New skill", "   ");
  click("Add skill");
  expect(screen.getByText("Enter a skill.")).toBeVisible();
  change("New skill", " Java ");
  fireEvent.keyDown(screen.getByLabelText("New skill"), { key: "Enter" });
  change("New skill", "JAVA");
  click("Add skill");
  expect(screen.getByText("This skill is already listed.")).toBeVisible();
  click("Remove Java");
  expect(screen.queryByText("Java")).toBeNull();
});

it.each([
  ["education", /Institution/, "education", "institution"],
  ["experience", /Company/, "workExperience", "employer"],
  ["project", /Project name/, "projects", "name"],
])("adds, edits and removes %s only after confirmation", async (item, label, key, field) => {
  const write = vi.fn((data) => data);
  vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValue(true);
  mount({ write });
  await ready();
  click("Add " + item);
  change(label, "Original");
  change(label, "Updated");
  click("Save changes");
  await screen.findByText("Changes saved");
  expect(write.mock.calls[0][0][key][0][field]).toBe("Updated");
  click("Remove " + item + " 1");
  expect(screen.getByLabelText(label)).toHaveValue("Updated");
  click("Remove " + item + " 1");
  click("Save changes");
  await waitFor(() => expect(write).toHaveBeenCalledTimes(2));
  expect(write.mock.calls[1][0][key]).toEqual([]);
});

it("keeps invalid values and shows phone, link, nested required and date errors", async () => {
  const write = vi.fn();
  mount({ write });
  await ready();
  change("Phone number", "12");
  change("GitHub URL", "javascript:alert(1)");
  click("Add education");
  change("Start date", "2025-01-01");
  change("End date", "2024-01-01");
  click("Save changes");
  expect(screen.getByLabelText("Phone number")).toHaveValue("12");
  for (const label of ["Phone number", "GitHub URL", /Institution/, "End date"]) {
    expect(screen.getByLabelText(label)).toBeInvalid();
  }
  expect(write).not.toHaveBeenCalled();
});

it("retries a failed read without initializing", async () => {
  const read = vi.fn().mockImplementationOnce(() => fail(503)).mockReturnValue(complete);
  const { calls } = mount({ read });
  await screen.findByText("Request failed");
  click("Retry");
  expect(await ready()).toHaveValue("Asha");
  expect(calls).not.toContain("post " + path);
});

it("maps backend date errors to the row and retries a failed save without losing edits", async () => {
  const write = vi.fn().mockImplementationOnce(() => fail(400, [
    { field: "education[0].dateRangeValid", message: "Invalid interval" },
  ])).mockImplementationOnce(() => fail(503)).mockImplementation((data) => data);
  mount({ read: () => complete, write });
  await ready();
  change("City", "Mumbai");
  click("Save changes");
  await screen.findByText("Invalid interval");
  expect(screen.getAllByLabelText("End date")[0]).toBeInvalid();
  click("Save changes");
  await screen.findByText("Retry save");
  expect(screen.getByLabelText("City")).toHaveValue("Mumbai");
  click("Retry save");
  await screen.findByText("Changes saved");
});

it("lets the user retry completion independently of a confirmed save", async () => {
  const progress = vi.fn().mockReturnValueOnce({ percentage: 0, missing: ["fullName"] })
    .mockImplementationOnce(() => fail(503)).mockReturnValue({ percentage: 33, missing: ["skills"] });
  const write = vi.fn((data) => data);
  mount({ write, progress });
  await screen.findByText("0%");
  change("Full name", "Asha");
  click("Save changes");
  await screen.findByText("Completion unavailable");
  expect(screen.getByText("Changes saved")).toBeVisible();
  click("Retry");
  await screen.findByText("33%");
  expect(write).toHaveBeenCalledOnce();
});

it("protects unsaved changes during navigation", async () => {
  const { router } = mount();
  const confirm = vi.spyOn(window, "confirm").mockReturnValue(false);
  await ready();
  change("City", "Pune");
  await act(async () => { await router.navigate("/"); });
  expect(confirm).toHaveBeenCalledOnce();
  expect(screen.getByLabelText("City")).toHaveValue("Pune");
});

it("includes a pending skill on save even when the rest of the draft is empty", async () => {
  const write = vi.fn((data) => data);
  mount({ write });
  await ready();
  change("New skill", "  SQL  ");
  click("Save changes");
  await screen.findByText("Changes saved");
  expect(write.mock.calls[0][0]).toMatchObject({ fullName: null, skills: ["SQL"] });
  expect(screen.getByLabelText("New skill")).toHaveValue("");
});

it("does not request an applicant profile for a recruiter", async () => {
  const { calls } = mount({ session: () => ({ userId: "r", role: "RECRUITER", roles: ["RECRUITER"] }) });
  await screen.findByText("Access denied");
  expect(calls).toEqual(["get /api/v1/auth/me"]);
});

it("drops a private draft when the session switches to a different applicant", async () => {
  const session = vi.fn().mockReturnValueOnce({ userId: "a", role: "APPLICANT", roles: ["APPLICANT"] })
    .mockReturnValue({ userId: "b", role: "APPLICANT", roles: ["APPLICANT"] });
  const read = vi.fn().mockReturnValueOnce(complete).mockReturnValue({ ...blank, fullName: "Mira" });
  mount({ session, read });
  await ready();
  change("Full name", "Private draft");
  await act(async () => { window.dispatchEvent(new Event("nakshatra:check-session")); });
  await screen.findByDisplayValue("Mira");
  expect(screen.queryByDisplayValue("Private draft")).toBeNull();
  expect(screen.queryByText("Java")).toBeNull();
  expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
});

it("clears the protected page after a confirmed session expiry without replaying the PUT", async () => {
  const session = vi.fn().mockReturnValueOnce({ userId: "a", role: "APPLICANT", roles: ["APPLICANT"] })
    .mockImplementation(() => fail(401));
  const write = vi.fn(() => fail(401));
  mount({ session, write, read: () => complete });
  await ready();
  change("City", "Mumbai");
  click("Save changes");
  await screen.findByText("Sign in again");
  expect(write).toHaveBeenCalledOnce();
  expect(screen.queryByLabelText("City")).toBeNull();
});

const resumeRoot = "/api/v1/applicant/resumes";
const originalResume = { id: "rs1", displayName: "Engineering CV", deletionPending: false };
const earlier = { id: "vs1", versionNumber: 1, originalFilename: "resume.pdf", contentType: "application/pdf" };
const latest = { id: "vs2", versionNumber: 2, originalFilename: "latest.docx",
  contentType: "application/vnd.openxmlformats-officedocument.wordprocessingml.document" };
const parseBase = resumeRoot + "/rs1/versions/vs1/parses";
const extract = "/applicant/resumes/rs1/versions/vs1/extract";
const applicantConsent = { consentVersion: "from-server", text: "This consent applies to Google Gemini." };
const fixture = {
  id: "p1", status: "READY_FOR_REVIEW", profileRevision: 2,
  candidateDraft: { fullName: "Sample Applicant", skills: ["Java"], summary: "Sample professional summary", phone: "invalid",
    education: [{ institution: "Example college" }] },
};
function savedResumes() {
  return {
    ["get " + resumeRoot]: () => ({ resumes: [originalResume] }),
    ["get " + resumeRoot + "/rs1"]: () => ({ resume: originalResume, versions: [latest, earlier] }),
    ["get " + parseBase + "/disclosure"]: () => applicantConsent,
  };
}
const autofill = () => click("Autofill Profile with AI");

it("initializes a new applicant once, uploads a PDF and opens consent without creating a parsing job", async () => {
  const makeUpload = vi.fn(() => ({ resume: originalResume, versions: [earlier] }));
  const read = vi.fn().mockImplementationOnce(() => fail(404)).mockReturnValue(blank);
  const { router, calls } = mount({
    read, initialize: () => null, extra: { ...savedResumes(), ["post " + resumeRoot]: makeUpload },
  });
  await ready();
  autofill();
  click("Upload a new resume");
  const dialog = within(screen.getByRole("dialog"));
  fireEvent.change(dialog.getByLabelText("Resume file"), {
    target: { files: [new File(["content"], "resume.pdf", { type: "application/pdf" })] },
  });
  fireEvent.click(dialog.getByRole("button", { name: "Upload resume" }));
  expect(await screen.findByText(applicantConsent.text)).toBeVisible();
  expect(router.state.location.pathname).toBe(extract);
  expect(makeUpload).toHaveBeenCalledTimes(1);
  expect(makeUpload.mock.calls[0][0].data.get("file").name).toBe("resume.pdf");
  expect(calls.filter((op) => op === "post " + path)).toHaveLength(1);
  expect(calls).not.toContain("post " + parseBase);
  expect(screen.getByRole("checkbox", { name: /I consent/ })).not.toBeChecked();
});

it("chooses an exact saved version, imports only valid new fields and refreshes the profile after confirmation", async () => {
  const before = { ...blank, headline: "Preserve headline", summary: "Preserve existing summary", skills: ["Kotlin"] };
  let serverProfile = before;
  const saveImport = vi.fn(({ data }) => {
    const payload = JSON.parse(data);
    serverProfile = { ...serverProfile, ...payload.changes.values };
    return serverProfile;
  });
  const { router, calls } = mount({
    read: () => serverProfile, extra: {
      ...savedResumes(), ["post " + parseBase]: () => fixture, ["get " + parseBase + "/p1"]: () => fixture,
      ["post " + parseBase + "/p1/confirm"]: saveImport,
    },
  });
  await ready();
  expect(screen.getByText(/choose what to import/)).toBeVisible();
  autofill();
  click("Choose a saved resume");
  const picker = await screen.findByLabelText("Resume and version");
  expect(within(picker).getByRole("option", { name: /Version 2/ })).toBeInTheDocument();
  fireEvent.change(picker, { target: { value: "vs1" } });
  click("Use this version");
  fireEvent.click(await screen.findByRole("checkbox", { name: /I consent/ }));
  click("Start extraction");
  expect(await screen.findByLabelText("Proposed Full name")).toHaveValue("Sample Applicant");
  expect(screen.getByRole("checkbox", { name: "Update Full name" })).not.toBeChecked();
  click("Select new information");
  expect(screen.getByRole("checkbox", { name: "Update Full name" })).toBeChecked();
  expect(screen.getByRole("checkbox", { name: "Replace Education" })).toBeChecked();
  expect(screen.getByRole("checkbox", { name: "Replace Skills" })).not.toBeChecked();
  expect(screen.getByRole("checkbox", { name: "Update Phone number" })).not.toBeChecked();
  expect(screen.getByRole("checkbox", { name: "Update Professional summary" })).not.toBeChecked();
  fireEvent.change(screen.getByLabelText("Proposed Full name"), { target: { value: "Edited Sample Applicant" } });
  click(/Confirm selected fields/);
  expect(await screen.findByText("Selected resume details were added to your profile.")).toBeVisible();
  expect(router.state.location.pathname).toBe("/applicant/profile");
  expect(screen.getByLabelText("Full name")).toHaveValue("Edited Sample Applicant");
  expect(screen.getByLabelText("Professional summary")).toHaveValue(before.summary);
  expect(screen.getByLabelText("Professional headline")).toHaveValue(before.headline);
  expect(screen.getByText("Kotlin")).toBeVisible();
  expect(screen.getByLabelText(/Institution/)).toHaveValue("Example college");
  expect(calls).not.toContain("put " + path);
  expect(calls).not.toContain("post " + resumeRoot);
  expect(calls.filter((op) => op === "get " + path).length).toBeGreaterThanOrEqual(3);
  expect(saveImport).toHaveBeenCalledTimes(1);
  const submitted = JSON.parse(saveImport.mock.calls[0][0].data);
  expect(submitted.expectedProfileRevision).toBe(2);
  expect(submitted.changes.selectedFields).toEqual(["FULL_NAME", "EDUCATION"]);
  expect(Object.keys(submitted.changes.values)).toEqual(["fullName", "education"]);
  expect(Object.values(sessionStorage)).toEqual([]);
});

it("protects unsaved manual edits and allows cancelling the source chooser", async () => {
  const { calls } = mount();
  await ready();
  change("Full name", "Temporary name");
  expect(screen.getByRole("button", { name: "Autofill Profile with AI" })).toBeDisabled();
  expect(screen.getByText("Save your manual edits or undo them to use Autofill.")).toBeVisible();
  expect(screen.getByLabelText("Full name")).toHaveValue("Temporary name");
  change("Full name", "");
  autofill();
  click("Close dialog");
  expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  expect(calls.some((op) => op.includes(resumeRoot))).toBe(false);
});

it("handles failed listing and upload errors without starting extraction", async () => {
  const uploadFailed = vi.fn(() => fail(503));
  let unavailable = true;
  const { router, calls } = mount({ extra: {
    ...savedResumes(), ["post " + resumeRoot]: uploadFailed,
    ["get " + resumeRoot]: () => unavailable ? fail(503) : ({ resumes: [] }),
  } });
  await ready();
  autofill();
  click("Choose a saved resume");
  await screen.findByText("Request failed");
  unavailable = false;
  click("Retry");
  await screen.findByText(/No saved versions/);
  click("Back");
  click("Upload a new resume");
  const dialog = within(screen.getByRole("dialog"));
  fireEvent.change(dialog.getByLabelText("Resume file"), {
    target: { files: [new File(["text"], "resume.txt", { type: "text/plain" })] },
  });
  expect(await dialog.findByText("Choose a PDF or DOCX file.")).toBeVisible();
  fireEvent.click(dialog.getByRole("button", { name: "Upload resume" }));
  expect(uploadFailed).not.toHaveBeenCalled();
  fireEvent.change(dialog.getByLabelText("Resume file"), {
    target: { files: [new File(["fixture"], "resume.pdf", { type: "application/pdf" })] },
  });
  fireEvent.click(dialog.getByRole("button", { name: "Upload resume" }));
  expect(await dialog.findByText("Request failed")).toBeVisible();
  expect(uploadFailed).toHaveBeenCalledTimes(1);
  expect(router.state.location.pathname).toBe("/applicant/profile");
  expect(calls).not.toContain("post " + parseBase);
});
