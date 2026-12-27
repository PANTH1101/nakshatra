import { StrictMode } from "react";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthProvider } from "../../../app/AuthContext.jsx";
import { ProtectedRoute } from "../../../app/ProtectedRoute.jsx";
import { apiClient } from "../../../services/apiClient.js";
import { ResumePage } from "./ResumePage.jsx";

const originalAdapter = apiClient.defaults.adapter;
const path = "/api/v1/applicant/resumes";
const applicant = { userId: "a", role: "APPLICANT", roles: ["APPLICANT"] };
const timestamp = "2026-12-20T12:00:00Z";
const base = { id: "first", displayName: "Engineering CV", preferred: false, deletionPending: false };
const pdf = { id: "v1", versionNumber: 1, originalFilename: "resume.pdf", sizeBytes: 1024, uploadedAt: timestamp, contentType: "application/pdf" };
const docx = { id: "v2", versionNumber: 2, originalFilename: "resume.docx", sizeBytes: 2048, uploadedAt: timestamp,
  contentType: "application/vnd.openxmlformats-officedocument.wordprocessingml.document" };

afterEach(() => {
  apiClient.defaults.adapter = originalAdapter;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

function httpError(status, message = "Request failed") {
  return { response: { status, data: { message } } };
}

function setup(options = {}) {
  const calls = [];
  const handlers = {
    "get /api/v1/auth/me": () => applicant,
    ["get " + path]: () => ({ resumes: [base] }),
    ["get " + path + "/first"]: () => ({ resume: base, versions: [docx, pdf] }),
    ...options,
  };
  apiClient.defaults.adapter = async (config) => {
    const request = config.method + " " + config.url;
    calls.push(request);
    expect(config.withCredentials).toBe(true);
    expect(config.headers.get("X-Requested-With")).toBe("XMLHttpRequest");
    try {
      const result = await handlers[request](config);
      return { config, status: 200, headers: result?.headers ?? {}, data: result?.raw ?? { success: true, data: result } };
    } catch (error) {
      throw Object.assign(error, { config });
    }
  };
  const router = createMemoryRouter([
    { element: <ProtectedRoute allowedRoles={["APPLICANT"]} />,
      children: [{ path: "/applicant/resumes", element: <ResumePage /> }] },
    { path: "/login", element: <p>Sign in required</p> },
    { path: "/", element: <p>Home</p> },
  ], { initialEntries: ["/applicant/resumes"] });
  render(<StrictMode><AuthProvider><RouterProvider router={router} /></AuthProvider></StrictMode>);
  return { calls, router };
}

const click = (name) => fireEvent.click(screen.getByRole("button", { name, exact: true }));
const moreActions = () => fireEvent.click(screen.getByRole("button", { name: /More actions for/ }));
const ready = () => screen.findByRole("heading", { name: base.displayName });
const upload = async () => {
  await screen.findByText("No resumes yet");
  click("Upload resume");
  return within(screen.getByRole("dialog"));
};
const select = (file) => fireEvent.change(screen.getByLabelText("Resume file"), { target: { files: [file] } });

it("shows loading then joins list and details once in StrictMode", async () => {
  const list = Promise.withResolvers();
  const { calls } = setup({ ["get " + path]: () => list.promise });
  await screen.findByLabelText("Loading resumes");
  list.resolve({ resumes: [base] });
  await ready();
  expect(screen.getByText("resume.docx")).toBeVisible();
  expect(screen.getByText("Version 2")).toBeVisible();
  expect(screen.getByText("2 versions")).toBeVisible();
  expect(calls).toEqual(["get /api/v1/auth/me", "get " + path, "get " + path + "/first"]);
});

it.each([pdf, docx])("uploads $originalFilename using multipart", async (version) => {
  const write = vi.fn((config) => {
    expect(config.data).toBeInstanceOf(FormData);
    expect(config.data.get("file").name).toBe(version.originalFilename);
    expect(config.data.get("file").type).toBe(version.contentType);
    expect(config.data.get("displayName")).toBe("My CV");
    return { resume: base, versions: [version] };
  });
  setup({ ["get " + path]: () => ({ resumes: [] }), ["post " + path]: write });
  const modal = await upload();
  select(new File(["bytes"], version.originalFilename, { type: version === pdf ? pdf.contentType : "" }));
  fireEvent.change(modal.getByLabelText("Display name (optional)"), { target: { value: " My CV " } });
  fireEvent.click(modal.getByRole("button", { name: "Upload resume" }));
  await screen.findByText("Resume uploaded.");
  expect(write).toHaveBeenCalledOnce();
  expect(screen.getByText(version.originalFilename)).toBeVisible();
});

it("accepts a dropped file and keeps a multi-file drop from submitting", async () => {
  const send = vi.fn(() => ({ resume: base, versions: [pdf] }));
  setup({ ["get " + path]: () => ({ resumes: [] }), ["post " + path]: send });
  const modal = await upload();
  const file = new File(["bytes"], "resume.pdf", { type: pdf.contentType });
  const drop = modal.getByText("Drag and drop a resume");
  fireEvent.drop(drop, { dataTransfer: { files: [file, file] } });
  expect(modal.getByText("Choose one file per upload.")).toBeVisible();
  expect(send).not.toHaveBeenCalled();
  fireEvent.drop(drop, { dataTransfer: { files: [file] } });
  fireEvent.click(modal.getByRole("button", { name: "Upload resume" }));
  await screen.findByText("Resume uploaded.");
  expect(send).toHaveBeenCalledOnce();
});

it.each([
  [new File(["x"], "unsafe.exe"), "Choose a PDF or DOCX file."],
  [new File([new Uint8Array(5 * 1024 * 1024 + 1)], "large.pdf"), "Choose a file no larger than 5 MB."],
  [new File([], "empty.pdf"), "This file is empty."],
  [new File(["x"], "mismatch.pdf", { type: "text/plain" }), "The file type does not match its extension."],
])("rejects invalid selections without sending a request", async (file, message) => {
  const { calls } = setup({ ["get " + path]: () => ({ resumes: [] }) });
  const modal = await upload();
  select(file);
  expect(modal.getByText(message)).toBeVisible();
  fireEvent.click(modal.getByRole("button", { name: "Upload resume" }));
  expect(calls).not.toContain("post " + path);
});

it("shows previous versions and sends a new version without a display name", async () => {
  const write = Promise.withResolvers();
  const detail = vi.fn().mockReturnValueOnce({ resume: base, versions: [pdf] })
    .mockReturnValue({ resume: base, versions: [docx, pdf] });
  setup({
    ["get " + path + "/first"]: detail,
    ["post " + path + "/first/versions"]: (config) => {
      expect(config.data.has("displayName")).toBe(false);
      return write.promise;
    },
  });
  await ready();
  moreActions();
  click("Upload new version");
  select(new File(["bytes"], "resume.docx", { type: docx.contentType }));
  fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Upload new version" }));
  expect(await screen.findByText("Uploading…")).toBeInTheDocument();
  write.resolve(docx);
  await screen.findByText("2 versions");
  click("Version history, 2 versions");
  expect(screen.getByRole("button", { name: "Download version 1" })).toBeVisible();
  expect(screen.getByRole("button", { name: "Download version 2" })).toBeVisible();
});

it("downloads an older binary version with its UTF-8 attachment filename", async () => {
  const blob = new Blob(["PDF"], { type: pdf.contentType });
  const create = vi.fn(() => "blob:resume");
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL: create, revokeObjectURL: vi.fn() }));
  let name;
  vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(function() { name = this.download; });
  setup({ ["get " + path + "/first/versions/v1/download"]: (config) => {
    expect(config.responseType).toBe("blob");
    return { raw: blob, headers: { "content-disposition": "attachment; filename*=UTF-8''R%C3%A9sum%C3%A9.pdf" } };
  } });
  await ready();
  click("Version history, 2 versions");
  click("Download version 1");
  await waitFor(() => expect(name).toBe("Résumé.pdf"));
  expect(create).toHaveBeenCalledWith(blob);
});

it("updates the default only after the server confirms", async () => {
  const write = Promise.withResolvers();
  setup({ ["put " + path + "/first/default"]: () => write.promise });
  await ready();
  moreActions();
  click("Set as default");
  expect(screen.getByText("No default selected")).toBeVisible();
  write.resolve();
  await screen.findByText("Default resume updated.");
  expect(screen.getByText("Default", { exact: true })).toBeVisible();
});

it("asks for confirmation and keeps a failed deletion available for retry", async () => {
  const write = vi.fn().mockImplementationOnce(() => { throw httpError(503, "Storage unavailable"); })
    .mockResolvedValue(undefined);
  setup({
    ["delete " + path + "/first"]: write,
    ["get " + path + "/first"]: () => ({ resume: { ...base, deletionPending: write.mock.calls.length > 0 }, versions: [pdf] }),
  });
  await ready();
  moreActions();
  click("Delete");
  click("Cancel");
  expect(write).not.toHaveBeenCalled();
  moreActions();
  click("Delete");
  click("Delete resume");
  await screen.findByText("Storage unavailable");
  click("Cancel");
  expect(screen.getByText("Deletion pending")).toBeVisible();
  click("Retry deletion");
  click("Delete resume");
  await screen.findByText("Resume deleted.");
  expect(screen.getByText("No resumes yet")).toBeVisible();
});

it("retries a failed library request and preserves a selected file when upload fails", async () => {
  const read = vi.fn().mockImplementationOnce(() => { throw httpError(503); }).mockReturnValue({ resumes: [] });
  const write = vi.fn().mockImplementation(() => { throw httpError(400, "Invalid PDF document"); });
  setup({ ["get " + path]: read, ["post " + path]: write });
  await screen.findByText("Could not load resumes");
  click("Retry");
  const modal = await upload();
  select(new File(["bytes"], "resume.pdf", { type: pdf.contentType }));
  fireEvent.click(modal.getByRole("button", { name: "Upload resume" }));
  await modal.findByText("Invalid PDF document");
  expect(modal.getByText("resume.pdf")).toBeVisible();
});

it("protects a selected upload when navigating away", async () => {
  const confirm = vi.spyOn(window, "confirm").mockReturnValue(false);
  const { router } = setup({ ["get " + path]: () => ({ resumes: [] }) });
  await upload();
  select(new File(["bytes"], "resume.pdf", { type: pdf.contentType }));
  await act(async () => router.navigate("/"));
  expect(confirm).toHaveBeenCalledOnce();
  expect(screen.getByRole("dialog")).toBeVisible();
});

it.each([
  [() => { throw httpError(401); }, "Sign in required"],
  [() => ({ userId: "r", role: "RECRUITER", roles: ["RECRUITER"] }), "Access denied"],
])("protects the library before sending requests", async (session, expected) => {
  const { calls } = setup({ "get /api/v1/auth/me": session });
  await screen.findByText(expected);
  expect(calls).toEqual(["get /api/v1/auth/me"]);
});

it("redirects on confirmed session expiry and does not replay a write", async () => {
  const session = vi.fn().mockReturnValueOnce(applicant).mockImplementation(() => { throw httpError(401); });
  const write = vi.fn(() => { throw httpError(401); });
  setup({ "get /api/v1/auth/me": session, ["put " + path + "/first/default"]: write });
  await ready();
  moreActions();
  click("Set as default");
  await screen.findByText("Sign in required");
  expect(write).toHaveBeenCalledOnce();
  expect(screen.queryByText(base.displayName)).toBeNull();
});

it("searches original filenames across versions and sorts without reloading the library", async () => {
  const other = { ...base, id: "alternate", displayName: "Academic CV", preferred: true };
  const { calls } = setup({
    ["get " + path]: () => ({ resumes: [base, other] }),
    ["get " + path + "/alternate"]: () => ({ resume: other, versions: [{ ...pdf, originalFilename: "thesis.pdf" }] }),
  });
  await ready();
  const headings = () => screen.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent);
  const initial = [...calls];
  const input = screen.getByRole("searchbox");
  const sort = screen.getByRole("combobox", { name: "Sort resumes" });
  fireEvent.change(sort, { target: { value: "name" } });
  expect(headings()).toEqual([other.displayName, base.displayName]);
  fireEvent.change(sort, { target: { value: "versions" } });
  expect(headings()).toEqual([base.displayName, other.displayName]);
  fireEvent.change(input, { target: { value: " RESUME.PDF " } });
  expect(headings()).toEqual([base.displayName]);
  expect(screen.getByRole("button", { name: "Download default" })).toBeVisible();
  fireEvent.change(input, { target: { value: "not in library" } });
  expect(screen.getByText(/No matching resumes/)).toBeVisible();
  click("Clear search");
  expect(input).toHaveFocus();
  expect(headings()).toHaveLength(2);
  expect(calls).toEqual(initial);
});

it("closes More actions on Escape or outside focus without changing any files", async () => {
  const { calls } = setup();
  await ready();
  const trigger = screen.getByRole("button", { name: "More actions for " + base.displayName });
  fireEvent.click(trigger);
  expect(screen.getByRole("button", { name: "Delete" })).toBeVisible();
  fireEvent.keyDown(screen.getByRole("button", { name: "Delete" }), { key: "Escape" });
  expect(trigger).toHaveFocus();
  expect(trigger).toHaveAttribute("aria-expanded", "false");
  fireEvent.click(trigger);
  act(() => screen.getByRole("searchbox").focus());
  expect(screen.queryByRole("button", { name: "Delete" })).toBeNull();
  expect(calls.every((call) => call.startsWith("get "))).toBe(true);
});

it("keeps a default with missing details visible and recovers before offering download", async () => {
  const preferred = { ...base, preferred: true };
  const read = vi.fn().mockImplementationOnce(() => { throw httpError(503); })
    .mockReturnValue({ resume: preferred, versions: [pdf] });
  setup({ ["get " + path]: () => ({ resumes: [preferred] }), ["get " + path + "/first"]: read });
  await ready();
  expect(screen.queryByRole("button", { name: "Download default" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Extract with AI" })).toBeNull();
  click("Retry details");
  expect(await screen.findByRole("button", { name: "Download default" })).toBeEnabled();
  expect(read).toHaveBeenCalledTimes(2);
});

it("downloads the current default version even when the search hides its row", async () => {
  const preferred = { ...base, preferred: true };
  const download = vi.fn(() => { throw httpError(503, "Download unavailable"); });
  setup({
    ["get " + path + "/first"]: () => ({ resume: preferred, versions: [docx, pdf] }),
    ["get " + path + "/first/versions/v2/download"]: download,
  });
  await ready();
  fireEvent.change(screen.getByRole("searchbox"), { target: { value: "no match" } });
  click("Download default");
  await waitFor(() => expect(download).toHaveBeenCalledOnce());
  expect(download.mock.calls[0][0].responseType).toBe("blob");
  expect(await screen.findByRole("button", { name: "Download default" })).toBeEnabled();
});
