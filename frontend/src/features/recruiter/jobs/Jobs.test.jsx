import { StrictMode } from "react";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthProvider } from "../../../app/AuthContext.jsx";
import { ProtectedRoute } from "../../../app/ProtectedRoute.jsx";
import { apiClient } from "../../../services/apiClient.js";
import { JobDashboard } from "./JobDashboard.jsx";
import { JobPage } from "./JobPage.jsx";
import { jobsPath } from "./jobApi.js";
import { editorValues, prepareJob, localTime } from "./jobModel.js";

const base = "/api/v1/recruiter/jobs";
const id = "124de91f-9a88-4ce3-a81c-28ba17a3af45";
const me = "/api/v1/auth/me";
const time = "2026-01-18T12:30:00Z";
const draft = {
  title: "Designer", id, revision: 0, status: "DRAFT", createdAt: time, updatedAt: time,
};
const complete = {
  ...draft, revision: 2, description: "Design tools", companyDisplayName: "Sample studio",
  employmentType: "FULL_TIME", workplaceType: "REMOTE", requiredSkills: ["Figma"],
};
const published = { ...complete, status: "PUBLISHED", publishedAt: time, revision: 3 };
const closed = { ...published, status: "CLOSED", closedAt: time, revision: 4 };
const adapter = apiClient.defaults.adapter;
const page = (...items) => ({ page: 0, size: 10, items, totalElements: items.length, totalPages: items.length ? 1 : 0 });
const reject = (status, message = "Request failed", errors = []) => {
  throw { response: { status, data: { success: false, message, errors } } };
};
afterEach(() => {
  apiClient.defaults.adapter = adapter;
  vi.restoreAllMocks();
});

function setup(path = "", handlers = {}, role = "RECRUITER") {
  const calls = [];
  apiClient.defaults.adapter = async config => {
    const key = config.method + " " + config.url;
    const body = config.data && JSON.parse(config.data);
    calls.push({ key, params: config.params, body });
    try {
      const handler = handlers[key];
      let data;
      if (handler) data = await handler(body, config.params);
      else if (config.url === me) data = role ? { userId: "r", role, roles: [role] } : reject(401);
      else if (key === "get " + base) data = page(draft);
      else if (key === "get " + base + "/" + id) data = draft;
      else throw Error("Unexpected request " + key);
      return { config, headers: {}, status: config.method === "delete" ? 204 : 200, data: { success: true, data } };
    } catch (error) {
      throw Object.assign(error, { config });
    }
  };
  const router = createMemoryRouter([
    { element: <ProtectedRoute allowedRoles={["RECRUITER"]} />, children: [
      { path: jobsPath, element: <JobDashboard /> },
      { path: jobsPath + "/new", element: <JobPage /> },
      { path: jobsPath + "/:jobId/edit", element: <JobPage edit /> },
      { path: jobsPath + "/:jobId", element: <JobPage /> },
    ] },
    { path: "/login", element: <p>Sign in required</p> },
    { path: "/", element: <p>Home</p> },
  ], { initialEntries: [jobsPath + path] });
  render(<StrictMode><AuthProvider><RouterProvider router={router} /></AuthProvider></StrictMode>);
  return calls;
}

const click = name => fireEvent.click(screen.getByRole("button", { name }));
const change = (key, value) => fireEvent.change(document.getElementById(key), { target: { value } });
const confirm = async label => fireEvent.click(within(await screen.findByRole("dialog")).getByRole("button", { name: label }));
const detail = "get " + base + "/" + id;
const update = "put " + base + "/" + id;
const publish = "post " + base + "/" + id + "/publish";
const editPath = "/" + id + "/edit";

it.each([[null, "Sign in required"], ["APPLICANT", "Access denied"]])("guards direct edit access for %s", async (role, message) => {
  const requests = setup(editPath, {}, role);
  await screen.findByText(message);
  expect(requests.every(request => request.key.endsWith(me))).toBe(true);
});

it("loads owned jobs, resets paging on filter and requests the next page on the server", async () => {
  const calls = setup("", {
    ["get " + base]: (_, params) => params.status
      ? { ...page({ ...published, title: params.page ? "Second" : "First" }), page: params.page, totalElements: 11, totalPages: 2 }
      : page(draft),
  });
  await screen.findByText("Designer");
  fireEvent.click(screen.getByRole("link", { name: "Published" }));
  await screen.findByText("First");
  fireEvent.click(screen.getByRole("link", { name: "Next" }));
  await screen.findByText("Second");
  expect(calls.filter(c => c.key === "get " + base).map(c => c.params)).toEqual([
    { page: 0, size: 10 }, { page: 0, size: 10, status: "PUBLISHED" }, { page: 1, size: 10, status: "PUBLISHED" },
  ]);
});

it("recovers from a failed page read and distinguishes filtered emptiness", async () => {
  let failed = true;
  setup("?status=CLOSED", { ["get " + base]: () => failed ? reject(503, "Offline") : page() });
  await screen.findByText("Offline");
  failed = false;
  click("Retry");
  fireEvent.click(await screen.findByText("Show all jobs"));
  await screen.findByText(/first job/i);
});

it("accepts a title-only draft and locks out repeated submits", async () => {
  let finish;
  const write = vi.fn(() => new Promise(resolve => { finish = resolve; }));
  setup("/new", { ["post " + base]: write });
  await screen.findByLabelText(/Job title/);
  change("title", "  Designer  ");
  click("Publish");
  expect(screen.getByLabelText(/Job description/)).toHaveAttribute("aria-invalid", "true");
  expect(screen.queryByRole("dialog")).toBeNull();
  click("Save draft");
  fireEvent.submit(document.querySelector(".job-editor"));
  await waitFor(() => expect(write).toHaveBeenCalledTimes(1));
  expect(write.mock.calls[0][0]).toEqual({ title: "Designer" });
  finish(draft);
  await screen.findByText("Draft saved.");
});

it("blocks unsaved navigation and preserves form input on server validation", async () => {
  const guard = vi.spyOn(window, "confirm").mockReturnValue(false);
  setup(editPath, { [update]: () => reject(400, "Invalid", [{ field: "title", message: "Check the title" }]) });
  await screen.findByDisplayValue("Designer");
  change("title", "Local edits");
  fireEvent.click(screen.getByText("Cancel"));
  expect(guard).toHaveBeenCalledOnce();
  click("Save draft");
  await waitFor(() => expect(screen.getByDisplayValue("Local edits")).toHaveAttribute("aria-invalid", "true"));
});

it("requires confirmation, saves edits first, then publishes only the returned revision", async () => {
  const calls = setup(editPath, {
    [detail]: () => complete, [update]: () => ({ ...complete, title: "Edited", revision: 6 }),
    [publish]: () => ({ ...published, revision: 7 }), ["get " + base]: () => page(published),
  });
  await screen.findByDisplayValue("Designer");
  change("title", "Edited");
  click("Publish");
  expect(screen.getByRole("dialog")).toBeInTheDocument();
  expect(calls.some(c => c.key === update)).toBe(false);
  await confirm("Publish job");
  await screen.findByText("Job published.");
  expect(calls.filter(c => c.body).map(c => [c.key, c.body])).toEqual([
    [update, { expectedRevision: 2, title: "Edited", companyDisplayName: complete.companyDisplayName,
      description: complete.description, employmentType: "FULL_TIME", workplaceType: "REMOTE", requiredSkills: ["Figma"] }],
    [publish, { expectedRevision: 6 }],
  ]);
});

it("keeps the saved draft after a failed publish and does not create a second draft", async () => {
  const create = vi.fn(() => complete);
  const send = vi.fn().mockImplementationOnce(() => reject(503, "Try later")).mockResolvedValue(published);
  setup("/new", { ["post " + base]: create, [publish]: send });
  await screen.findByLabelText(/Job title/);
  for (const key of ["title", "companyDisplayName", "description", "employmentType", "workplaceType"]) change(key, complete[key]);
  click("Publish");
  await confirm("Publish job");
  await screen.findByText("Try later");
  click("Publish");
  await confirm("Publish job");
  await screen.findByText("Job published.");
  expect(create).toHaveBeenCalledOnce();
  expect(send.mock.calls.map(call => call[0])).toEqual([{ expectedRevision: 2 }, { expectedRevision: 2 }]);
});

it("requires explicit conflict recovery and keeps edits until the user accepts reload", async () => {
  const confirmReload = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
  const write = vi.fn(() => reject(409));
  setup(editPath, { [detail]: vi.fn().mockResolvedValueOnce(draft).mockResolvedValue({ ...draft, title: "New version", revision: 2 }), [update]: write });
  await screen.findByDisplayValue("Designer");
  change("title", "My edits");
  click("Save draft");
  await screen.findByText("Reload latest");
  click("Reload latest");
  expect(screen.getByDisplayValue("My edits")).toBeInTheDocument();
  expect(screen.getByRole("button", { name: "Save draft" })).toBeDisabled();
  click("Reload latest");
  await screen.findByDisplayValue("New version");
  expect(write).toHaveBeenCalledOnce();
  expect(confirmReload).toHaveBeenCalledTimes(2);
});

it("adds skills with Enter, rejects duplicates and removes entries", async () => {
  setup("/new");
  const skill = await screen.findByLabelText(/Required skills/);
  change("skill", " SQL ");
  fireEvent.keyDown(skill, { key: "Enter" });
  change("skill", "sql");
  click("Add skill");
  expect(skill).toHaveAttribute("aria-invalid", "true");
  click("Remove SQL");
  expect(screen.queryByText("SQL")).toBeNull();
});

it("checks missing fields before prompting to publish a summary", async () => {
  const requests = setup();
  await screen.findByText("Designer");
  click("Publish");
  await screen.findByText("Edit draft");
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(requests.every(r => r.key.startsWith("get"))).toBe(true);
});

it("confirms closing a published job with the current revision and refreshes", async () => {
  const list = vi.fn().mockReturnValueOnce(page(published)).mockReturnValue(page(closed));
  const close = "post " + base + "/" + id + "/close";
  const calls = setup("", { ["get " + base]: list, [close]: () => closed });
  await screen.findByText("Designer");
  click("Close");
  await confirm("Close job");
  await screen.findByText("Job closed.");
  await waitFor(() => expect(screen.queryByText("Edit")).toBeNull());
  expect(calls.find(call => call.key === close).body).toEqual({ expectedRevision: 3 });
});

it("cancels draft deletion and only removes a draft after a successful response", async () => {
  const remove = "delete " + base + "/" + id;
  const list = vi.fn().mockReturnValueOnce(page(draft)).mockReturnValue(page());
  const del = vi.fn().mockImplementationOnce(() => reject(503, "Cannot delete")).mockResolvedValue(undefined);
  const calls = setup("", { ["get " + base]: list, [remove]: del });
  await screen.findByText("Designer");
  click("Delete");
  click("Cancel");
  expect(del).not.toHaveBeenCalled();
  click("Delete");
  await confirm("Delete draft");
  await screen.findByText("Cannot delete");
  expect(screen.getByText("Designer")).toBeInTheDocument();
  click("Delete");
  await confirm("Delete draft");
  await screen.findByText("Draft deleted.");
  await waitFor(() => expect(screen.queryByText("Designer")).toBeNull());
  expect(calls.filter(call => call.key === remove).map(c => c.params)).toEqual([{ expectedRevision: 0 }, { expectedRevision: 0 }]);
});

it("restores the session on 401 without replaying the update", async () => {
  const write = vi.fn(() => reject(401));
  setup(editPath, {
    ["get " + me]: vi.fn().mockResolvedValueOnce({ userId: "r", role: "RECRUITER", roles: ["RECRUITER"] }).mockImplementation(() => reject(401)),
    [update]: write,
  });
  await screen.findByDisplayValue("Designer");
  change("title", "Updated");
  click("Save draft");
  await screen.findByText("Sign in required");
  expect(write).toHaveBeenCalledOnce();
});

it.each([403, 404])("keeps unavailable details private on %s", async status => {
  setup(editPath, { [detail]: () => reject(status) });
  await screen.findByRole("alert");
  expect(screen.queryByRole("textbox")).toBeNull();
});

it("keeps closed jobs read-only even on a direct edit URL", async () => {
  setup(editPath, { [detail]: () => closed });
  await screen.findByText("Design tools");
  expect(screen.queryByRole("textbox")).toBeNull();
  expect(screen.queryByText("Edit job")).toBeNull();
  expect(screen.queryByText("Delete")).toBeNull();
});

it("preserves an expired listing’s published state and exact deadline on edit", async () => {
  const job = { ...published, applicationDeadline: "2021-11-04T01:30:00.123456Z" };
  const save = vi.fn(body => ({ ...job, title: body.title, revision: 4 }));
  setup(editPath, { [detail]: () => job, [update]: save });
  await screen.findByText("Deadline passed");
  expect(screen.getByText("Published")).toBeInTheDocument();
  expect(document.getElementById("applicationDeadline")).toHaveAttribute("readonly");
  change("title", "Designer II");
  click("Save changes");
  await screen.findByText("Changes saved.");
  expect(save.mock.calls[0][0]).toMatchObject({ title: "Designer II", expectedRevision: 3, applicationDeadline: job.applicationDeadline });
});

it("validates salary groups, positive decimals, vacancies and experience bounds", () => {
  const values = editorValues(draft);
  const invalid = prepareJob({ ...values, min: "0", minExperienceMonths: "32", maxExperienceMonths: "1", vacancies: "1.5" });
  expect(Object.keys(invalid.errors)).toEqual(expect.arrayContaining(["min", "max", "currency", "period", "vacancies", "maxExperienceMonths"]));
  const range = { ...values, min: "125.60", max: "200", period: "HOURLY", currency: "inr", minExperienceMonths: "0" };
  expect(prepareJob({ ...range, max: "100" }).errors.max).toBeTruthy();
  expect(prepareJob({ ...range, min: "1.999" }).errors.min).toBeTruthy();
  expect(prepareJob(range).fields).toMatchObject({ minExperienceMonths: 0, salary: { min: 125.6, max: 200, currency: "INR", period: "HOURLY" } });
});

it("accepts incomplete drafts but requires a location for hybrid and on-site publication", () => {
  expect(prepareJob(editorValues(draft)).fields).toEqual({ title: draft.title });
  expect(prepareJob(editorValues(complete), complete, true).errors).toEqual({});
  for (const workplaceType of ["ON_SITE", "HYBRID"]) {
    expect(prepareJob({ ...editorValues(complete), workplaceType }, complete, true).errors.location).toBeTruthy();
  }
});

it("converts a local deadline, allows clearing a future date and prevents shortening it", () => {
  const job = { ...published, applicationDeadline: "2098-06-08T12:00:00Z" };
  const applicationDeadline = "2099-06-08T12:30";
  const result = prepareJob({ ...editorValues(job), applicationDeadline }, job);
  expect(result.fields.applicationDeadline).toBe(new Date(applicationDeadline).toISOString());
  expect(localTime(result.fields.applicationDeadline)).toBe(applicationDeadline + ":00");
  expect(prepareJob({ ...editorValues(job), applicationDeadline: "" }, job).fields.applicationDeadline).toBeUndefined();
  expect(prepareJob({ ...editorValues(job), applicationDeadline: "2097-06-08T12:00" }, job).errors.applicationDeadline).toBeTruthy();
  const past = { ...editorValues(complete), applicationDeadline: "2000-06-08T12:30" };
  expect(prepareJob(past).errors).toEqual({});
  expect(prepareJob(past, complete, true).errors.applicationDeadline).toBeTruthy();
});
