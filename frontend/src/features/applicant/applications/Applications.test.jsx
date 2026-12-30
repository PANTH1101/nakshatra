import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthContext, AUTH_STATUS } from "../../../app/authContextValue.js";
import { PublicOnlyRoute } from "../../../app/PublicOnlyRoute.jsx";
import { ProtectedRoute } from "../../../app/ProtectedRoute.jsx";
import { ApplicantLayout } from "../../../layouts/ApplicantLayout.jsx";
import { apiClient } from "../../../services/apiClient.js";
import { ApplyPage } from "./ApplyPage.jsx";
import { ApplicationsPage } from "./ApplicationsPage.jsx";
import { ApplicationPage } from "./ApplicationPage.jsx";
import { downloadAttachment } from "./applicationApi.js";

const job = "9db2c926-2842-4211-8a83-6f74f5ef4882";
const applyPath = "/applicant/jobs/" + job + "/apply";
const mine = "/applicant/applications";
const list = "/api/v1" + mine;
const submit = "/api/v1/applicant/jobs/" + job + "/applications";
const item = list + "/first";
const lookup = submit.slice(0, -1);
const detailPath = mine + "/first";
const uploaded = "2026-08-16T10:30:00Z";
const jobSnapshot = { id: job, companyDisplayName: "Orchard Labs", title: "Test developer",
  description: "Build tools\n- Design tests\n- Test services", location: "Pune", employmentType: "FULL_TIME" };
const profile = { fullName: "Fictional Example", skills: ["Java"], phoneNumber: "PRIVATE_FIELD",
  workExperience: [{ title: "QA", employer: "Example Works" }], projects: [{ name: "Project Pine" }] };
const resume = { id: "library", displayName: "Engineering", deletionPending: false };
const pdf = { id: "older", versionNumber: 1, originalFilename: "My.pdf", contentType: "application/pdf", sizeBytes: 5,
  sha256: "PRIVATE_DIGEST", uploadedAt: uploaded };
const docx = { ...pdf, id: "latest", versionNumber: 2, originalFilename: "Other.docx",
  contentType: "application/vnd.openxmlformats-officedocument.wordprocessingml.document" };
const detail = { id: "first", jobId: job, submittedAt: uploaded, revision: 3, status: "SUBMITTED",
  attachment: { ...pdf, state: "AVAILABLE" }, applicantSnapshot: profile, jobSnapshot,
  history: [{ sequence: 0, toStatus: "SUBMITTED", occurredAt: uploaded }] };
const page = { page: 0, totalPages: 2, items: [{ ...jobSnapshot, ...detail }] };
const adapter = apiClient.defaults.adapter;
const deny = (status, message = "PRIVATE_DIAGNOSTIC") => { throw { response: { status, data: { message } } }; };

function mount(route = applyPath, overrides = {}, role = "APPLICANT") {
  const calls = [];
  const endpoints = {
    ["/api/v1/jobs/" + job]: jobSnapshot,
    "/api/v1/applicant/profile": profile,
    "/api/v1/applicant/resumes": { resumes: [resume, { ...resume, displayName: "Design", id: "design" }] },
    "/api/v1/applicant/resumes/library": { resume, versions: [docx, pdf] },
    "/api/v1/applicant/resumes/design": { resume: { ...resume, id: "design" }, versions: [docx] },
    [lookup]: { applicationId: null }, [submit]: detail, [list]: page, [item]: detail,
    [item + "/interviews"]: { items:[], page:0, totalElements:0, totalPages:0 },
    [item + "/offers"]: { items:[], page:0, totalElements:0, totalPages:0 }, ...overrides,
  };
  apiClient.defaults.adapter = async config => {
    const { url, method, data, params } = config;
    const body = data && JSON.parse(data);
    calls.push({ url, method, body, params });
    const response = endpoints[url];
    if (!response) throw new Error("Unexpected request");
    const value = typeof response === "function" ? await response(config) : response;
    return { status: url === submit ? 201 : 200, data: { data: value }, config, headers: {} };
  };
  const router = createMemoryRouter([
    { path: "/login", element: <p>Login screen</p> },
    { element: <ProtectedRoute allowedRoles={["APPLICANT"]} />, children: [
      { path: "/applicant", element: <ApplicantLayout />, children: [
        { path: "jobs/:jobId/apply", element: <ApplyPage /> },
        { path: "applications", element: <ApplicationsPage /> },
        { path: "applications/:applicationId", element: <ApplicationPage /> },
      ] },
    ] },
  ], { initialEntries: [route] });
  const auth = { status: role ? AUTH_STATUS.AUTHENTICATED : AUTH_STATUS.UNAUTHENTICATED,
    user: role ? { role } : null, logout: vi.fn() };
  render(<AuthContext.Provider value={auth}><RouterProvider router={router} /></AuthContext.Provider>);
  return { calls, router };
}

afterEach(() => {
  apiClient.defaults.adapter = adapter;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const button = name => screen.getByRole("button", { name });
async function review() {
  fireEvent.change(await screen.findByRole("combobox"), { target: { value: "library" } });
  fireEvent.click(await screen.findByRole("radio", { name: /version 1/i }));
  fireEvent.click(button(/review application/i));
}
async function confirmWithdrawal() {
  fireEvent.click(await screen.findByRole("button", { name: "Withdraw application" }));
  fireEvent.click(button("Confirm withdrawal"));
}

it.each([mine, applyPath, detailPath])("returns a guest safely from %s", async path => {
  const { router, calls } = mount(path, {}, null);
  await screen.findByText("Login screen");
  expect(router.state.location.state.from.pathname).toBe(path);
  expect(calls).toHaveLength(0);
});

it.each([mine, applyPath, detailPath])("denies recruiter access to %s", async path => {
  const { calls } = mount(path, {}, "RECRUITER");
  await screen.findByText(/access denied/i);
  expect(calls).toHaveLength(0);
});

it("shows applicant navigation and opens the stored detail", async () => {
  const { router } = mount(mine);
  expect(screen.getByRole("link", { name: "My Applications" })).toHaveAttribute("aria-current", "page");
  fireEvent.click(await screen.findByRole("link", { name: /Test developer/ }));
  await screen.findByText("Submitted profile");
  expect(router.state.location.pathname).toBe(detailPath);
});

it.each([() => deny(404), { fullName: " " }])("requires an initialized named profile", async missing => {
  mount(applyPath, { "/api/v1/applicant/profile": missing });
  expect(await screen.findByRole("link", { name: "Edit profile" })).toHaveAttribute("href", "/applicant/profile");
  expect(button(/review application/i)).toBeDisabled();
});

it("guides applicants with no usable resumes to the library", async () => {
  mount(applyPath, { "/api/v1/applicant/resumes": { resumes: [{ ...resume, deletionPending: true }] } });
  expect(await screen.findByRole("link", { name: /upload a resume/i })).toHaveAttribute("href", "/applicant/resumes");
});

it("clears the version when switching libraries and never picks the latest silently", async () => {
  mount();
  const select = await screen.findByRole("combobox");
  fireEvent.change(select, { target: { value: "library" } });
  fireEvent.click(await screen.findByRole("radio", { name: /version 1/i }));
  fireEvent.change(select, { target: { value: "design" } });
  expect(await screen.findByRole("radio", { name: /version 2/i })).not.toBeChecked();
  expect(button(/review application/i)).toBeDisabled();
});

it("previews shared fields only, requires confirmation and navigates using the created ID", async () => {
  const { calls, router } = mount();
  await review();
  expect(screen.getByText(/Example Works/)).toBeInTheDocument();
  expect(screen.getByText(/private copy/i)).toBeInTheDocument();
  expect(screen.getByText(/retention policy/i)).toBeInTheDocument();
  expect(screen.getByText("My.pdf")).toBeVisible();
  expect(document.body).not.toHaveTextContent("PRIVATE_");
  expect(calls.some(call => call.method === "post")).toBe(false);
  fireEvent.click(button("Submit application"));
  await screen.findByText(/submitted successfully/i);
  expect(router.state.location.pathname).toBe(detailPath);
  expect(calls.filter(call => call.method === "post")).toEqual([{
    method: "post", url: submit, body: { resumeId: "library", resumeVersionId: "older" }, params: undefined,
  }]);
});

it.each([
  [409, "Already applied to this job", /already applied/i],
  [409, "Job is no longer accepting applications", /closed/i],
  [409, "Complete your profile with your full name", /complete your profile/i],
  [409, "Resume version changed", /choose a resume version/i],
  [404, "Resume version not found", /no longer available/i],
  [503, "storage", /storage is unavailable/i],
  [500, "internal", /confirm submission/i],
  [401, "expired", /sign in again/i],
  [403, "denied", /cannot access/i],
])("explains submission failure %i %s", async (status, message, visible) => {
  const { calls } = mount(applyPath, { [submit]: () => deny(status, message) });
  await review();
  fireEvent.click(button("Submit application"));
  expect(await screen.findByRole("alert")).toHaveTextContent(visible);
  expect(calls.filter(call => call.url === submit)).toHaveLength(1);
});

it("offers the existing application without loading preparation on a direct revisit", async () => {
  const { calls } = mount(applyPath, { [lookup]: { applicationId: detail.id } });
  expect(await screen.findByRole("link", { name: "View application" })).toHaveAttribute("href", detailPath);
  expect(screen.queryByRole("button", { name: "Review application" })).toBeNull();
  expect(calls.map(call => call.url)).toEqual([lookup]);
});

it("finds the existing application when a concurrent submission wins", async () => {
  const lookupResult = vi.fn().mockReturnValueOnce({ applicationId: null }).mockReturnValue({ applicationId: detail.id });
  mount(applyPath, { [lookup]: lookupResult, [submit]: () => deny(409, "Already applied to this job") });
  await review();
  fireEvent.click(button("Submit application"));
  expect(await screen.findByRole("link", { name: "View application" })).toHaveAttribute("href", detailPath);
  expect(lookupResult).toHaveBeenCalledTimes(2);
});

it("makes a single write while pending and after a lost response", async () => {
  const deferred = Promise.withResolvers();
  const { calls } = mount(applyPath, { [submit]: () => deferred.promise });
  await review();
  const submitButton = button("Submit application");
  fireEvent.click(submitButton);
  fireEvent.click(submitButton);
  expect(submitButton).toBeDisabled();
  deferred.reject(new Error("PRIVATE_DIAGNOSTIC"));
  expect(await screen.findByRole("alert")).toHaveTextContent(/check my applications/i);
  expect(calls.filter(call => call.url === submit)).toHaveLength(1);
  expect(document.body).not.toHaveTextContent("PRIVATE_DIAGNOSTIC");
});

it("handles a closed listing on a direct link", async () => {
  mount(applyPath, { ["/api/v1/jobs/" + job]: () => deny(404) });
  expect(await screen.findByText(/expired or is unavailable/i)).toBeVisible();
});

it("requests only the selected server page and honors browser back", async () => {
  const { calls, router } = mount(mine, { [list]: config => ({ ...page, page: config.params.page }) });
  fireEvent.click(await screen.findByRole("link", { name: "Next" }));
  await screen.findByText("Page 2 of 2");
  await act(() => router.navigate(-1));
  await screen.findByText("Page 1 of 2");
  expect(calls.map(call => call.params)).toEqual([0, 1, 0].map(page => ({ page, size: 10 })));
});

it("links to jobs from empty history", async () => {
  mount(mine, { [list]: { ...page, items: [] } });
  expect(await screen.findByRole("link", { name: /find jobs/i })).toHaveAttribute("href", "/applicant/jobs");
});

it("retries a failed page read", async () => {
  let calls = 0;
  mount(mine, { [list]: () => ++calls === 1 ? deny(500) : page });
  fireEvent.click(await screen.findByRole("button", { name: "Retry" }));
  expect(await screen.findByText(jobSnapshot.title)).toBeInTheDocument();
});

it.each([["SUBMITTED","Submitted"],["UNDER_REVIEW","Under review"],["SHORTLISTED","Shortlisted"],
  ["REJECTED","Rejected"],["WITHDRAWN","Withdrawn"],["HIRED","Hired"]])("renders actual history for %s", async (status, label) => {
  const { calls } = mount(detailPath, { [item]: { ...detail, status, history: [
    ...detail.history, { sequence: 1, toStatus: status, occurredAt: uploaded },
  ] } });
  await screen.findByText("Status history");
  const history = screen.getByText("Status history").nextElementSibling;
  expect(within(history).getAllByText(label).length).toBeGreaterThan(0);
  expect(screen.queryByRole("button", { name: "Withdraw application" }) !== null)
    .toBe(!["REJECTED","WITHDRAWN","HIRED"].includes(status));
  const rounds = ["SHORTLISTED", "WITHDRAWN", "REJECTED", "HIRED"].includes(status);
  if (rounds) expect(await screen.findByRole("heading",{ name:"Interviews" })).toBeVisible();
  expect(calls.map(call => call.url).sort()).toEqual((rounds ? [item, item + "/interviews", item + "/offers"] : [item]).sort());
});

it("renders stored text literally and handles protected history without live reads", async () => {
  const { calls } = mount(detailPath, { [item]: { ...detail, applicantSnapshot: null, attachment: { state: "PURGED" },
    jobSnapshot: { ...jobSnapshot, title: "<b>Historical listing</b>" } } });
  expect(await screen.findByText("<b>Historical listing</b>")).toBeVisible();
  expect(screen.getByText("Design tests").tagName).toBe("LI");
  expect(screen.queryByRole("button", { name: /download/i })).toBeNull();
  expect(screen.getByText(/profile details are no longer available/i)).toBeVisible();
  expect(calls).toHaveLength(1);
});

it.each([403,404])("hides unavailable or forbidden detail %i", async code => {
  mount(detailPath, { [item]: () => deny(code) });
  await screen.findByRole("alert");
  expect(document.body).not.toHaveTextContent("PRIVATE_");
});

it("restores focus when cancelling withdrawal with Escape", async () => {
  mount(detailPath);
  const trigger = await screen.findByRole("button", { name: "Withdraw application" });
  trigger.focus();
  fireEvent.click(trigger);
  expect(screen.getByRole("dialog")).toHaveFocus();
  fireEvent.keyDown(document, { key: "Escape" });
  expect(trigger).toHaveFocus();
});

it("uses the current revision once and replaces history with the withdrawal response", async () => {
  const pending = Promise.withResolvers();
  const { calls } = mount(detailPath, { [item + "/withdraw"]: () => pending.promise });
  await confirmWithdrawal();
  expect(button("Confirm withdrawal")).toBeDisabled();
  fireEvent.click(button("Confirm withdrawal"));
  pending.resolve({ ...detail, status: "WITHDRAWN", history: [
    ...detail.history, { sequence: 1, occurredAt: uploaded, toStatus: "WITHDRAWN" },
  ] });
  await screen.findByText("Application withdrawn.");
  expect(screen.getAllByText("Withdrawn")).toHaveLength(2);
  expect(calls.filter(call => call.method === "post").map(call => call.body)).toEqual([{ expectedRevision: 3 }]);
  expect(screen.queryByRole("button", { name: "Withdraw application" })).toBeNull();
});

it("reloads a conflict once and requires confirmation with the new revision", async () => {
  let reads = 0;
  const { calls } = mount(detailPath, {
    [item]: () => ++reads === 1 ? detail : { ...detail, status: "SHORTLISTED", revision: 4 },
    [item + "/withdraw"]: () => deny(409),
  });
  await confirmWithdrawal();
  await screen.findByText(/application changed/i);
  await screen.findByText("Shortlisted");
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(calls.filter(call => call.method === "post")).toHaveLength(1);
  await confirmWithdrawal();
  await waitFor(() => expect(calls.filter(call => call.method === "post").map(call => call.body))
    .toEqual([{ expectedRevision: 3 }, { expectedRevision: 4 }]));
});

it.each([pdf,docx])("saves verified $contentType and revokes the object URL", async file => {
  const urls = { createObjectURL: vi.fn(() => "blob:local"), revokeObjectURL: vi.fn() };
  vi.stubGlobal("URL", urls);
  const click = vi.spyOn(HTMLAnchorElement.prototype,"click").mockImplementation(function () {
    expect(this.download).toBe("document." + file.originalFilename.split(".").pop());
  });
  vi.spyOn(apiClient, "get").mockResolvedValue({ data: new Blob(["12345"], { type: file.contentType }) });
  vi.useFakeTimers();
  try {
    await downloadAttachment("first", { ...file, originalFilename: "../document.exe" }, new AbortController().signal);
    expect(click).toHaveBeenCalledTimes(1);
    vi.advanceTimersByTime(30000);
    expect(urls.revokeObjectURL).toHaveBeenCalledWith("blob:local");
  } finally { vi.useRealTimers(); }
});

it.each([401,403,404,503])("keeps binary failure %i out of downloads", async status => {
  const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.spyOn(apiClient, "get").mockRejectedValue({ response: { status, data: new Blob(["{}"], { type: "application/json" }) } });
  expect(click).not.toHaveBeenCalled();
  await expect(downloadAttachment("first", pdf, new AbortController().signal)).rejects.toBeDefined();
  expect(click).not.toHaveBeenCalled();
});

it.each([
  ["APPLICANT", applyPath, applyPath],
  ["APPLICANT", "//example.invalid", "/applicant"],
  ["APPLICANT", applyPath + "/../private", "/applicant"],
  ["RECRUITER", applyPath, "/recruiter"],
])("accepts only a role-safe sign-in destination for %s requesting %s", async (role, pathname, expected) => {
  const router = createMemoryRouter([
    { element: <PublicOnlyRoute />, children: [{ path: "/login", element: <p>Login</p> }] },
    { path: "*", element: <p>Signed in</p> },
  ], { initialEntries: [{ pathname: "/login", state: { from: { pathname } } }] });
  render(<AuthContext.Provider value={{ status: AUTH_STATUS.AUTHENTICATED, user: { role } }}>
    <RouterProvider router={router} />
  </AuthContext.Provider>);
  await screen.findByText("Signed in");
  expect(router.state.location.pathname).toBe(expected);
});

it("reloads a revoked file and removes the stale download action", async () => {
  let loads = 0;
  mount(detailPath, {
    [item]: () => ++loads === 1 ? detail : { ...detail, applicantSnapshot: null, attachment: { state: "PURGED" } },
    [item + "/resume"]: () => deny(404),
  });
  fireEvent.click(await screen.findByRole("button", { name: /download submitted resume/i }));
  await screen.findByText(/profile details are no longer available/i);
  expect(screen.queryByRole("button", { name: /download/i })).toBeNull();
  expect(loads).toBe(2);
});

it("filters Hired applications on the server and carries the filter back from detail", async () => {
  const { calls } = mount(mine, { [list]: config => ({
    ...page, items: config.params.status ? page.items.map(row => ({ ...row, status: "HIRED" })) : page.items,
  }), [item]: { ...detail, status:"HIRED" } });
  fireEvent.change(screen.getByLabelText("Application status"), { target:{ value:"HIRED" } });
  expect(await screen.findByText("Hired")).toBeVisible();
  expect(calls.at(-1).params).toEqual({ page:0, size:10, status:"HIRED" });
  fireEvent.click(screen.getByRole("link",{name:/Hired/}));
  const links = await screen.findAllByRole("link",{ name:"My Applications" });
  expect(links.some(link => link.getAttribute("href") === "/applicant/applications?status=HIRED")).toBe(true);
});
