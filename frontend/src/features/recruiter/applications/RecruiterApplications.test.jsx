import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthContext, AUTH_STATUS } from "../../../app/authContextValue.js";
import { ProtectedRoute } from "../../../app/ProtectedRoute.jsx";
import { apiClient } from "../../../services/apiClient.js";
import { JobDashboard } from "../jobs/JobDashboard.jsx";
import { JobPage } from "../jobs/JobPage.jsx";
import { RecruiterApplicationPage } from "./RecruiterApplicationPage.jsx";
import { RecruiterApplicationsPage } from "./RecruiterApplicationsPage.jsx";

const jobs = "/recruiter/jobs";
const job = { id: "some-job", title: "Current listing", status: "CLOSED", revision: 4, companyDisplayName: "Orchard" };
const list = jobs + "/" + job.id + "/applications";
const detailPath = list + "/candidate";
const time = "2026-07-15T10:00:00Z";
const pdf = { state: "AVAILABLE", versionNumber: 1, originalFilename: "../example?.pdf",
  sizeBytes: 5, contentType: "application/pdf" };
const detail = {
  id: "candidate", jobId: job.id, revision: 2, status: "SUBMITTED", submittedAt: time, updatedAt: time,
  applicantSnapshot: { fullName: "Fictional Orchard", summary: "Original summary", skills: ["Java"],
    workExperience: [{ employer: "Original employer", title: "Engineer" }],
    education: [{ institution: "Example School", degree: "BSc" }], portfolioUrl: "https://example.invalid/portfolio",
    phoneNumber: "UNEXPECTED_PRIVATE_PHONE" },
  jobSnapshot: { title: "Original listing", companyDisplayName: "Orchard", description: "Original description" },
  attachment: pdf, history: [{ sequence: 1, toStatus: "SUBMITTED", occurredAt: time }],
};
const row = { id: detail.id, jobId: job.id, fullName: detail.applicantSnapshot.fullName,
  title: detail.jobSnapshot.title, status: detail.status, submittedAt: detail.submittedAt };
const serverPage = (items, page = 0, totalElements = items.length, totalPages = Number(Boolean(items.length))) =>
  ({ items, page, size: 10, totalElements, totalPages });
const adapter = apiClient.defaults.adapter;
const deny = status => { throw { response: { status, data: new Blob(["private error"], { type: "application/json" }) } }; };
const button = name => screen.getByRole("button", { name });

function mount(path, overrides = {}, role = "RECRUITER", roles = [role]) {
  const endpoints = {
    ["get " + jobs]: () => serverPage([job, { ...job, id: "draft", status: "DRAFT", title: "New draft" }]),
    ["get " + jobs + "/" + job.id]: () => job,
    ["get " + list]: () => serverPage([row]),
    ["get " + detailPath]: () => detail,
    ["get " + detailPath + "/interviews"]: () => ({
      ...serverPage([]), canSchedule: true, applicationRevision: 4, activeInterviewId: null,
    }),
    ["get " + detailPath + "/offers"]: () => ({
      offers:serverPage([]), canIssue:false, reason:"NOT_SHORTLISTED", applicationRevision:4,
    }),
    ...overrides,
  };
  const calls = [];
  apiClient.defaults.adapter = async config => {
    const key = config.method + " " + config.url.replace(/^\/api\/v1/, "");
    calls.push({ key, params: config.params, body: config.data && JSON.parse(config.data), signal: config.signal });
    const value = await endpoints[key](config);
    return { config, status: 200, headers: {}, data: config.responseType === "blob" ? value : { data: value } };
  };
  const router = createMemoryRouter([
    { path: "/login", element: <p>Sign in required</p> },
    { element: <ProtectedRoute allowedRoles={["RECRUITER"]} />, children: [
      { path: jobs, element: <JobDashboard /> },
      { path: jobs + "/:jobId", element: <JobPage /> },
      { path: jobs + "/:jobId/applications", element: <RecruiterApplicationsPage /> },
      { path: jobs + "/:jobId/applications/:applicationId", element: <RecruiterApplicationPage /> },
    ] },
  ], { initialEntries: [path] });
  render(<AuthContext.Provider value={{ status: role ? AUTH_STATUS.AUTHENTICATED : AUTH_STATUS.UNAUTHENTICATED,
    user: role ? { userId: "owner", role, roles } : null }}><RouterProvider router={router} /></AuthContext.Provider>);
  return { router, calls };
}

afterEach(() => {
  apiClient.defaults.adapter = adapter;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it.each([[null, "Sign in required"], ["APPLICANT", "Access denied"]])("protects recruiter deep links for %s", async (role, label) => {
  const { calls, router } = mount(detailPath, {}, role);
  await screen.findByText(label);
  expect(calls).toHaveLength(0);
  if (!role) expect(router.state.location.state.from.pathname).toBe(detailPath);
});

it("honors the selected portal role even when the account holds both roles", async () => {
  const roles = ["APPLICANT", "RECRUITER"];
  const { calls } = mount(detailPath, {}, "APPLICANT", roles);
  await screen.findByText("Access denied");
  expect(calls).toHaveLength(0);
});

it("keeps the recruiter workspace available when the recruiter role is selected on a dual-role account", async () => {
  mount(detailPath, {}, "RECRUITER", ["APPLICANT", "RECRUITER"]);
  await screen.findByRole("heading", { name: "Fictional Orchard" });
});

it("links owned closed jobs from the dashboard and the job page while hiding the action on drafts", async () => {
  const { router } = mount(jobs);
  const link = await screen.findByRole("link", { name: "View applications" });
  expect(link).toHaveAttribute("href", list);
  await act(() => router.navigate(jobs + "/" + job.id));
  fireEvent.click(await screen.findByRole("link", { name: "View applications" }));
  await screen.findByText(/Current listing · Orchard · Closed listing/);
});

it("shows loading and an empty server page", async () => {
  mount(list, { ["get " + list]: () => serverPage([]) });
  expect(screen.getByText(/Loading applications/)).toBeInTheDocument();
  await screen.findByRole("heading", { name: "No applications yet" });
});

it("uses server-side pagination and filters and retains the list context on detail navigation", async () => {
  const { calls } = mount(list, {
    ["get " + list]: ({ params }) => serverPage([{ ...row, fullName: params.page ? "Second page" : "First page" }],
      params.page, 17, 2),
  });
  await screen.findByText("17 applications");
  fireEvent.click(screen.getByRole("link", { name: "Next" }));
  await screen.findByText("Second page");
  expect(calls.at(-1).params).toEqual({ page: 1, size: 10, status: undefined });
  fireEvent.click(screen.getByRole("link", { name: "Under review" }));
  await screen.findByText("17 applications matching this status");
  expect(calls.at(-1).params).toEqual({ page: 0, size: 10, status: "UNDER_REVIEW" });
  fireEvent.click(screen.getByRole("link", { name: /First page/ }));
  expect(await screen.findByRole("link", { name: "Received applications" })).toHaveAttribute("href", list + "?status=UNDER_REVIEW");
});

it("ignores stale page results after navigating to another page", async () => {
  let finish;
  const { router, calls } = mount(list, {
    ["get " + list]: ({ params }) => params.page ? serverPage([{ ...row, fullName: "Current response" }], 1, 20, 2)
      : new Promise(resolve => { finish = resolve; }),
  });
  await waitFor(() => expect(finish).toBeTypeOf("function"));
  await act(() => router.navigate(list + "?page=1"));
  await screen.findByText("Current response");
  await act(async () => finish(serverPage([{ ...row, fullName: "Outdated response" }])));
  expect(calls.find(call => call.key === "get " + list).signal.aborted).toBe(true);
  expect(screen.queryByText("Outdated response")).not.toBeInTheDocument();
});

it("allows a read retry after a transient list error", async () => {
  let calls = 0;
  mount(list, { ["get " + list]: () => ++calls === 1 ? deny(503) : serverPage([row]) });
  fireEvent.click(await screen.findByRole("button", { name: "Retry" }));
  await screen.findByText("Fictional Orchard");
});

it.each([[403, /cannot access/], [404, /listing is unavailable/]])("distinguishes a list API %s", async (status, message) => {
  mount(list, { ["get " + list]: () => deny(status) });
  await screen.findByText(message);
  expect(screen.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
});

it("renders only submitted snapshots and server history", async () => {
  const { calls } = mount(detailPath);
  expect(screen.getByText(/Loading application/)).toBeInTheDocument();
  await screen.findByText("Original summary");
  ["Original listing", "Original employer", "Example School", "https://example.invalid/portfolio"]
    .forEach(text => expect(screen.getByText(new RegExp(text))).toBeInTheDocument());
  expect(screen.queryByText(/UNEXPECTED_PRIVATE_PHONE|Current listing/)).not.toBeInTheDocument();
  expect(calls.map(call => call.key)).toEqual(["get " + detailPath]);
  expect(within(screen.getByRole("list")).getByText("Submitted")).toBeInTheDocument();
});

it.each(["PURGE_PENDING", "PURGED"])("renders limited history for a %s attachment and removed snapshot", async state => {
  const { calls } = mount(detailPath, { ["get " + detailPath]: () => ({ ...detail,
    applicantSnapshot: null, attachment: { state, originalFilename: "HIDDEN_FILE" },
  }) });
  await screen.findByText(/protected profile details are no longer available/i);
  expect(screen.getByText(/submitted resume is no longer available/)).toBeInTheDocument();
  expect(screen.queryByText("HIDDEN_FILE")).not.toBeInTheDocument();
  expect(screen.queryByRole("button", { name: /download/ })).not.toBeInTheDocument();
  expect(calls).toHaveLength(1);
});

it("saves a validated private binary once, sanitizes its filename, and revokes the object URL", async () => {
  let finish;
  const create = vi.fn(() => "blob:resume");
  const revoke = vi.fn();
  const hrefs = [];
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL: create, revokeObjectURL: revoke }));
  vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(function () { hrefs.push(this.download); });
  const { calls } = mount(detailPath, { ["get " + detailPath + "/resume"]: () => new Promise(resolve => { finish = resolve; }) });
  const download = await screen.findByRole("button", { name: "Download submitted resume" });
  expect(create).not.toHaveBeenCalled();
  fireEvent.click(download);
  fireEvent.click(download);
  expect(calls.filter(call => call.key.endsWith("/resume"))).toHaveLength(1);
  const timer = vi.spyOn(window, "setTimeout");
  await act(async () => finish(new Blob(["bytes"], { type: pdf.contentType })));
  expect(hrefs).toEqual(["example_.pdf"]);
  expect(document.querySelector("a[download]")).toBeNull();
  const cleanup = timer.mock.calls.find(([, delay]) => delay === 30_000);
  expect(cleanup).toBeDefined();
  cleanup[0]();
  expect(revoke).toHaveBeenCalledWith("blob:resume");
});

it("rejects a successful-looking JSON blob and never saves it as a resume", async () => {
  const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  mount(detailPath, { ["get " + detailPath + "/resume"]: () => new Blob(["error"], { type: "application/json" }) });
  fireEvent.click(await screen.findByRole("button", { name: "Download submitted resume" }));
  await screen.findByText(/Couldn’t verify or download/);
  expect(click).not.toHaveBeenCalled();
});

it("handles a forbidden error blob without surfacing backend diagnostics", async () => {
  mount(detailPath, { ["get " + detailPath + "/resume"]: () => deny(403) });
  fireEvent.click(await screen.findByRole("button", { name: "Download submitted resume" }));
  await screen.findByText(/cannot access this application workflow/);
  expect(screen.queryByText("private error")).not.toBeInTheDocument();
});

it("refreshes after a 404 error blob and drops stale file metadata", async () => {
  let unavailable = false;
  mount(detailPath, {
    ["get " + detailPath]: () => unavailable ? { ...detail, applicantSnapshot: null, attachment: { state: "PURGE_PENDING" } } : detail,
    ["get " + detailPath + "/resume"]: () => { unavailable = true; deny(404); },
  });
  fireEvent.click(await screen.findByRole("button", { name: "Download submitted resume" }));
  await screen.findByText(/Access may have expired/);
  await screen.findByText(/submitted resume is no longer available/);
  expect(screen.queryByText(/example\?\.pdf/)).not.toBeInTheDocument();
});

async function choose(label) {
  const trigger = await screen.findByRole("button", { name: label });
  trigger.focus();
  fireEvent.click(trigger);
  const modal = await screen.findByRole("dialog");
  const confirm = within(modal).getByRole("button", { name: "Confirm decision" });
  return { modal, confirm };
}

function changed(status, revision) {
  return { ...detail, status, revision, history: [...detail.history,
    { sequence: revision, toStatus: status, occurredAt: "2026-07-16T10:00:00Z" }] };
}

it("uses the current revision, locks pending actions and renders only authoritative status history", async () => {
  let finish;
  const { calls } = mount(detailPath, {
    ["patch " + detailPath + "/status"]: () => new Promise(resolve => { finish = resolve; }),
  });
  expect(await screen.findByRole("button", { name: "Start review" })).toBeInTheDocument();
  expect(screen.queryByRole("button", { name: "Shortlist" })).not.toBeInTheDocument();
  const { confirm } = await choose("Start review");
  fireEvent.click(confirm);
  fireEvent.click(confirm);
  expect(calls.filter(call => call.key.startsWith("patch")).map(call => call.body))
    .toEqual([{ status: "UNDER_REVIEW", expectedRevision: 2 }]);
  expect(screen.queryByText("Under review")).not.toBeInTheDocument();
  await act(async () => finish(changed("UNDER_REVIEW", 3)));
  await screen.findByRole("button", { name: "Shortlist" });
  expect(within(screen.getByRole("list")).getByText("Under review")).toBeInTheDocument();
});

it("requires a new explicit confirmation and fresh revision after a conflict", async () => {
  let current = detail;
  const { calls } = mount(detailPath, {
    ["get " + detailPath]: () => current,
    ["patch " + detailPath + "/status"]: () => {
      if (current.status === "SUBMITTED") { current = changed("UNDER_REVIEW", 3); deny(409); }
      return changed("SHORTLISTED", 4);
    },
  });
  fireEvent.click((await choose("Start review")).confirm);
  await screen.findByText(/review its latest status/i);
  await screen.findByRole("button", { name: "Shortlist" });
  expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  expect(calls.filter(call => call.key.startsWith("patch"))).toHaveLength(1);
  fireEvent.click((await choose("Shortlist")).confirm);
  await screen.findByText("Application status updated.");
  expect(calls.filter(call => call.key === "patch " + detailPath + "/status").map(call => call.body))
    .toEqual([{ status: "UNDER_REVIEW", expectedRevision: 2 }, { status: "SHORTLISTED", expectedRevision: 3 }]);
  expect(await screen.findByRole("button", { name: "Schedule interview" })).toBeVisible();
  expect(calls.slice(-2).map(call => call.key)).toEqual(expect.arrayContaining(
    ["get " + detailPath + "/interviews", "get " + detailPath + "/offers"]));
  expect(screen.queryByRole("button", { name: "Shortlist" })).not.toBeInTheDocument();
});

it("dismisses a rejection with Escape and accepts no recruiter actions after applicant withdrawal", async () => {
  let withdrawn = false;
  const { calls } = mount(detailPath, {
    ["get " + detailPath]: () => withdrawn ? changed("WITHDRAWN", 3) : detail,
    ["patch " + detailPath + "/status"]: () => { withdrawn = true; deny(409); },
  });
  const { modal } = await choose("Reject");
  expect(modal).toHaveFocus();
  fireEvent.keyDown(document, { key: "Escape" });
  expect(button("Reject")).toHaveFocus();
  expect(calls.filter(call => call.key.startsWith("patch"))).toHaveLength(0);
  fireEvent.click((await choose("Reject")).confirm);
  await screen.findByText(/status can no longer be changed/);
  expect(screen.queryByRole("button", { name: /reject|start review|shortlist/i })).not.toBeInTheDocument();
  expect(within(screen.getByRole("list")).getByText("Withdrawn")).toBeInTheDocument();
});

it("refreshes after an ambiguous write without resending it or claiming the outcome", async () => {
  let changedOnServer = false;
  const { calls } = mount(detailPath, {
    ["get " + detailPath]: () => changedOnServer ? changed("REJECTED", 3) : detail,
    ["patch " + detailPath + "/status"]: () => { changedOnServer = true; throw new Error("Connection ended"); },
  });
  fireEvent.click((await choose("Reject")).confirm);
  await screen.findByText(/couldn’t confirm the decision/i);
  await screen.findByText(/status can no longer be changed/);
  expect(screen.queryByText("Application status updated.")).not.toBeInTheDocument();
  expect(within(screen.getByRole("list")).getByText("Rejected")).toBeInTheDocument();
  expect(calls.filter(call => call.key.startsWith("patch"))).toHaveLength(1);
});

it("shows the Hired application without review mutations and retains histories", async () => {
  mount(detailPath, {
    ["get " + detailPath]: () => changed("HIRED",3),
    ["get " + detailPath + "/interviews"]: () => ({ ...serverPage([]), canSchedule:false, reason:"NOT_SHORTLISTED" }),
  });
  expect(await screen.findByText(/application is final/)).toBeVisible();
  expect(screen.queryByRole("button",{ name:"Reject" })).not.toBeInTheDocument();
  expect(await screen.findByRole("heading",{ name:"Offers" })).toBeVisible();
  expect(screen.getAllByText("Hired").length).toBeGreaterThan(1);
});
