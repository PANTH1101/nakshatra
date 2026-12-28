import { StrictMode } from "react";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthProvider } from "../../app/AuthContext.jsx";
import { ProtectedRoute } from "../../app/ProtectedRoute.jsx";
import { HomePage } from "../../pages/HomePage.jsx";
import { PublicLayout } from "../../layouts/PublicLayout.jsx";
import { apiClient } from "../../services/apiClient.js";
import { DiscoveryPage } from "./DiscoveryPage.jsx";
import { ListingPage } from "./ListingPage.jsx";
import { parseSearch, queryString } from "./discoveryApi.js";

const root = "/api/v1/jobs";
const id = "02b7b328-9f89-4629-aac6-c6f20137fbee";
const listing = {
  id, title: "Service engineer", companyDisplayName: "Example Works", employmentType: "FULL_TIME",
  workplaceType: "REMOTE", publishedAt: "2026-06-12T12:30:00Z", location: "Zürich",
};
const detail = {
  ...listing, description: "Design infrastructure.\n\nReview changes.",
  requiredSkills: ["C++", "SQL"], qualifications: "Engineering experience",
  responsibilities: "Coordinate releases", minExperienceMonths: 0, maxExperienceMonths: 18,
  vacancies: 2, salary: { currency: "INR", min: 10000.22, max: 20000, period: "MONTHLY" },
};
const results = (items = [listing], page = 0, size = 20, totalElements = items.length) => ({
  items, page, size, totalElements, totalPages: Math.ceil(totalElements / size),
});
const saved = apiClient.defaults.adapter;
const reject = status => { throw { response: { status, data: { message: "SENSITIVE SERVER DIAGNOSTICS" } } }; };

afterEach(() => {
  apiClient.defaults.adapter = saved;
  vi.restoreAllMocks();
});

function mount(path = "/jobs", read = url => url.startsWith(root + "/") ? detail : results(), role = null, applicationId = null) {
  const calls = [];
  apiClient.defaults.adapter = async config => {
    try {
      let data;
      if (config.url === "/api/v1/auth/me") {
        if (!role) reject(401);
        data = { userId: "test", role, roles: [role] };
      } else {
        calls.push(config);
        data = config.url === "/api/v1/applicant/jobs/" + id + "/application"
          ? { applicationId } : await read(config.url);
      }
      return { config, status: 200, headers: {}, data: { success: true, data } };
    } catch (cause) {
      throw Object.assign(cause, { config });
    }
  };
  const router = createMemoryRouter([
    { element: <PublicLayout />, children: [
      { path: "/", element: <HomePage /> },
      { path: "/jobs", element: <DiscoveryPage /> },
      { path: "/jobs/:jobId", element: <ListingPage /> },
    ] },
    { element: <ProtectedRoute allowedRoles={["APPLICANT"]} />, children: [
      { path: "/applicant/jobs", element: <DiscoveryPage /> },
      { path: "/applicant/jobs/:jobId", element: <ListingPage /> },
    ] },
    { element: <ProtectedRoute allowedRoles={["RECRUITER"]} />, children: [
      { path: "/recruiter/jobs", element: <p>Owned listings</p> },
    ] },
    { path: "/login", element: <p>Sign in required</p> },
  ], { initialEntries: [path] });
  render(<StrictMode><AuthProvider><RouterProvider router={router} /></AuthProvider></StrictMode>);
  return { router, calls };
}
const keyword = () => screen.getByRole("searchbox");
const input = (name, value) => fireEvent.change(screen.getByLabelText(name), { target: { value } });
const click = name => fireEvent.click(screen.getByRole("button", { name }));
const link = name => fireEvent.click(screen.getByRole("link", { name }));
const readUrl = config => new URL(config.url, "http://localhost");
const search = () => fireEvent.submit(screen.getByRole("search"));

it("restores a guest without blocking listings or fetching per-result details", async () => {
  const { calls } = mount();
  await screen.findByRole("link", { name: listing.title });
  expect(calls).toHaveLength(1);
  expect(calls[0]).toMatchObject({ method: "get", url: root, withCredentials: true });
  expect(calls[0].headers.get("X-Requested-With")).toBe("XMLHttpRequest");
  expect(screen.getByText(listing.companyDisplayName)).toBeInTheDocument();
  expect(screen.getByText(listing.location)).toBeInTheDocument();
  expect(screen.queryByText(/salary|experience|revision|draft/i)).toBeNull();
});

it("submits the homepage GET search with exact encoding and keeps hiring guidance", async () => {
  const { router, calls } = mount("/");
  expect(calls).toHaveLength(0);
  input("Job title, company or skill", "  C++ & QA  ");
  input("Location", "Zürich");
  expect(calls).toHaveLength(0);
  click("Find jobs");
  await screen.findByText(listing.title);
  expect(router.state.location.pathname).toBe("/jobs");
  expect(router.state.location.search).toBe("?q=C%2B%2B+%26+QA&location=Z%C3%BCrich");
  expect(calls[0].url).toBe(root + router.state.location.search);
});

it("combines all supported filters, resets page and removes individual criteria", async () => {
  const { router, calls } = mount("/jobs?q=design&location=Rome&size=5&page=4&sort=oldest");
  await screen.findByText(listing.title);
  expect(keyword()).toHaveValue("design");
  input("Employment type", "FULL_TIME");
  input("Workplace type", "REMOTE");
  input("Required skill", "SQL");
  click("Apply filters");
  await waitFor(() => expect(calls).toHaveLength(2));
  expect(Object.fromEntries(readUrl(calls[1]).searchParams)).toEqual({
    q: "design", location: "Rome", employmentType: "FULL_TIME", workplaceType: "REMOTE", skill: "SQL", sort: "oldest", size: "5",
  });
  click(/remove skill/i);
  expect(router.state.location.search).not.toContain("skill=");
  expect(screen.getByLabelText("Required skill")).toHaveValue("");
  click(/remove search/i);
  expect(keyword()).toHaveValue("");
  link("Clear all");
  expect(router.state.location.search).toBe("");
});

it("submits only on demand, retains the active filter and starts a new query at page zero", async () => {
  const { calls } = mount("/jobs?skill=Rust&page=1");
  await screen.findByText(listing.title);
  for (const entry of ["n", "ne", "new"]) input("Job title, company or skill", entry);
  expect(calls).toHaveLength(1);
  search();
  await waitFor(() => expect(calls.at(-1).url).toBe(root + "?q=new&skill=Rust"));
});

it("uses server paging, handles edge controls and resets the page on sorting", async () => {
  const { calls } = mount("/jobs?size=1", url => {
    const page = Number(new URL(url, "http://localhost").searchParams.get("page"));
    return results([{ ...listing, title: "Role " + page }], page, 1, 2);
  });
  await screen.findByText("Role 0");
  expect(screen.getByRole("button", { name: /Previous/ })).toBeDisabled();
  link(/Next/);
  await screen.findByText("Role 1");
  expect(screen.getByRole("button", { name: /Next/ })).toBeDisabled();
  input(/Sort by/, "oldest");
  await screen.findByText("Role 0");
  expect(calls.map(call => call.url)).toEqual([root + "?size=1", root + "?size=1&page=1", root + "?sort=oldest&size=1"]);
});

it("drops invalid, repeated and unsupported parameters without exposing their values", async () => {
  const { calls } = mount("/jobs?skill=A&skill=B&sort=rank&status=DRAFT&size=0&page=1&location=Paris");
  await screen.findByText(listing.title);
  expect(calls[0].url).toBe(root + "?location=Paris");
  expect(screen.getByRole("alert")).toHaveTextContent(/invalid|unsupported/i);
  expect(screen.queryByText("DRAFT")).toBeNull();
  link(/valid filters only/i);
  expect(screen.queryByRole("alert")).toBeNull();
  expect(calls).toHaveLength(1);
});

it("normalizes bounds, enum keys and default values", () => {
  expect(queryString(parseSearch("?q=%20&size=20&page=0&sort=newest").values)).toBe("");
  expect(parseSearch("?page=1000&size=100").values).toMatchObject({ page: 1000, size: 100 });
  expect(parseSearch("?page=1001&size=101&workplaceType=constructor&q=%00&skill=" + "x".repeat(81)).invalid).toHaveLength(5);
});

it("aborts stale reads and ignores late completion even if the adapter continues", async () => {
  let finish;
  const { calls } = mount("/jobs?q=slow", url => url.includes("slow")
    ? new Promise(resolve => { finish = resolve; }) : results());
  await screen.findByText(/Searching for jobs/);
  await waitFor(() => expect(calls).toHaveLength(1));
  input("Job title, company or skill", "fast");
  click("Find jobs");
  await screen.findByText(listing.title);
  expect(calls[0].signal.aborted).toBe(true);
  await act(async () => finish(results([{ ...listing, title: "Stale" }])));
  expect(screen.queryByText("Stale")).toBeNull();
  expect(calls).toHaveLength(2);
});

it.each([["", /no jobs available/i], ["?q=missing", /no jobs match your search/i],
  ["?skill=missing", /no jobs match your filters/i], ["?page=7", /page is empty/i]])("gives a useful empty state for %s", async (suffix, heading) => {
  mount("/jobs" + suffix, () => results([]));
  await screen.findByRole("heading", { name: heading });
});

it.each([0, 400, 500])("preserves the failed query and retries it without server diagnostics (%s)", async status => {
  const read = vi.fn().mockImplementationOnce(() => reject(status)).mockReturnValue(results());
  const { calls } = mount("/jobs?q=Data", read);
  await screen.findByRole("alert");
  expect(keyword()).toHaveValue("Data");
  expect(screen.queryByText("SENSITIVE SERVER DIAGNOSTICS")).toBeNull();
  click("Retry");
  await screen.findByText(listing.title);
  expect(calls.map(c => c.url)).toEqual([root + "?q=Data", root + "?q=Data"]);
});

it("restores the query from detail links, history traversal and the explicit return link", async () => {
  const { router } = mount("/jobs?q=Service&size=1&page=2");
  await screen.findByText(listing.title);
  link(listing.title);
  await screen.findByText(detail.description.split(".")[0] + ".", { exact: false });
  expect(router.state.location.search).toBe("?q=Service&size=1&page=2");
  link(/Back to results/);
  await screen.findByText(listing.title);
  expect(keyword()).toHaveValue("Service");
  await act(() => router.navigate(-1));
  await screen.findByText("Job description");
  await act(() => router.navigate(1));
  await screen.findByRole("link", { name: listing.title });
});

it("renders only public detail fields and treats long multiline content as plain text", async () => {
  const long = "<img src=x onerror=alert(1)>\n" + "F".repeat(4500);
  const { calls } = mount("/jobs/" + id, () => ({ ...detail, description: long, ownerEmail: "private", revision: 9 }));
  await screen.findByText("SQL");
  expect(screen.getByText(/onerror=/).textContent).toBe(long);
  expect(document.querySelector(".listing-detail img")).toBeNull();
  expect(screen.getByText(/INR.*10,000.22.*20,000.*Monthly/)).toBeInTheDocument();
  expect(screen.getByText(/up to 1 year 6 months/i)).toBeInTheDocument();
  expect(screen.queryByText("private")).toBeNull();
  expect(calls.map(c => c.url)).toEqual([root + "/" + id]);
});

it("omits absent pay, experience and optional content", async () => {
  mount("/jobs/" + id, () => ({ ...listing, description: "Creative work" }));
  await screen.findByText("Creative work");
  expect(screen.queryByText(/salary|experience|deadline|required skills|qualifications/i)).toBeNull();
});

it.each([["bad-id",0],[id,1]])("recovers safely from unavailable listing %s", async (key, reads) => {
  const { calls } = mount("/jobs/" + key + "?skill=SQL", () => reject(404));
  await screen.findByText(/this job is unavailable/i);
  expect(screen.getByRole("link", { name: /back to results/i })).toHaveAttribute("href", "/jobs?skill=SQL");
  expect(calls).toHaveLength(reads);
  expect(calls.every(call => call.url.startsWith(root))).toBe(true);
});

it("refreshes visibility from the server when the deadline passes", async () => {
  const read = vi.fn().mockImplementationOnce(() => ({ ...detail, applicationDeadline: new Date(Date.now() + 250).toISOString() }))
    .mockImplementation(() => reject(404));
  mount("/jobs/" + id, read);
  await screen.findByText("Job description");
  await screen.findByText(/this job is unavailable/i);
  expect(read).toHaveBeenCalledTimes(2);
});

it("keeps applicants in the protected workspace and links to the exact job application", async () => {
  mount("/applicant/jobs?location=Zürich", undefined, "APPLICANT");
  await screen.findByText(listing.title);
  link(listing.title);
  expect(await screen.findByRole("link", { name: "Apply now" })).toHaveAttribute("href", "/applicant/jobs/" + id + "/apply");
  expect(screen.getByRole("link", { name: /back to results/i })).toHaveAttribute("href", "/applicant/jobs?location=Z%C3%BCrich");
  expect(screen.queryByRole("button", { name: /apply/i })).toBeNull();
});

it("links applicants back to the existing application instead of offering a second submission", async () => {
  mount("/applicant/jobs/" + id, undefined, "APPLICANT", "saved-application");
  expect(await screen.findByRole("link", { name: "View application" }))
    .toHaveAttribute("href", "/applicant/applications/saved-application");
  expect(screen.queryByRole("link", { name: "Apply now" })).toBeNull();
});

it("lets a recruiter view a public role and return to My Jobs without listing controls", async () => {
  mount("/jobs/" + id, undefined, "RECRUITER");
  await screen.findByText("Job description");
  expect(await screen.findByRole("link", { name: "My Jobs" })).toHaveAttribute("href", "/recruiter/jobs");
  expect(screen.queryByRole("button", { name: /Edit|Close|Publish/ })).toBeNull();
});

it.each([["/applicant/jobs", null], ["/recruiter/jobs", "APPLICANT"]])("retains protection on %s", async (path, role) => {
  const { calls } = mount(path, undefined, role);
  await screen.findByText(role ? "Access denied" : "Sign in required");
  expect(calls).toHaveLength(0);
});

it("uses a keyboard-dismissible filter dialog and restores trigger focus", async () => {
  mount();
  await screen.findByText(listing.title);
  const trigger = screen.getByRole("button", { name: "Filters" });
  trigger.focus();
  fireEvent.click(trigger);
  const modal = screen.getByRole("dialog", { name: "Filters" });
  expect(modal).toHaveFocus();
  fireEvent.keyDown(modal, { key: "Escape" });
  expect(trigger).toHaveFocus();
  expect(screen.queryByRole("dialog")).toBeNull();
  fireEvent.click(trigger);
  const dialog = within(screen.getByRole("dialog"));
  fireEvent.change(dialog.getByLabelText("Required skill"), { target: { value: "Java" } });
  fireEvent.click(dialog.getByRole("button", { name: "Apply filters" }));
  await screen.findByText(listing.title);
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.getByRole("button", { name: "Remove Skill: Java" })).toBeInTheDocument();
});

it("rechecks the public endpoint after returning to a listing closed in another tab", async () => {
  const read = vi.fn().mockReturnValueOnce(detail).mockImplementation(() => reject(404));
  mount("/jobs/" + id, read);
  await screen.findByText("Job description");
  vi.spyOn(document, "visibilityState", "get").mockReturnValueOnce("hidden").mockReturnValue("visible");
  fireEvent(document, new Event("visibilitychange"));
  expect(read).toHaveBeenCalledTimes(1);
  fireEvent(document, new Event("visibilitychange"));
  await screen.findByText(/this job is unavailable/i);
  expect(screen.queryByText("Job description")).toBeNull();
  expect(read).toHaveBeenCalledTimes(2);
});

it("stays on public search when a session recheck finds no user", async () => {
  const { router, calls } = mount("/jobs?q=Rust", () => reject(401));
  await screen.findByRole("alert");
  expect(router.state.location.pathname).toBe("/jobs");
  expect(screen.queryByText("Sign in required")).toBeNull();
  expect(calls).toHaveLength(1);
});

it("retries only public detail after a connection failure", async () => {
  const read = vi.fn().mockImplementationOnce(() => reject(0)).mockReturnValue(detail);
  const { calls } = mount("/jobs/" + id, read);
  await screen.findByRole("alert");
  expect(screen.queryByText("SENSITIVE SERVER DIAGNOSTICS")).toBeNull();
  click("Retry");
  await screen.findByText("Job description");
  expect(calls.map(call => call.url)).toEqual([root + "/" + id, root + "/" + id]);
});

it("renders a minimum and a maximum independently without adding missing months", async () => {
  const { router } = mount("/jobs/" + id, url => ({
    ...listing,
    description: "Build useful software",
    ...(url.endsWith(id) ? { minExperienceMonths: 6 } : { maxExperienceMonths: 12 }),
  }));
  await screen.findByText("At least 6 months");
  await act(() => router.navigate("/jobs/" + id.slice(0, -1) + (id.endsWith("0") ? "1" : "0")));
  await screen.findByText("Up to 1 year");
});

it("renders marked responsibilities as a list and preserves the employer’s prose", async () => {
  mount("/jobs/" + id, () => ({
    ...detail, location: "• Bengaluru",
    responsibilities: "Work across teams.\r\n• Design APIs\r\n- Review code\n* Document releases\nUse C++ and C#.",
  }));
  await screen.findByText("Bengaluru");
  const section = screen.getByRole("heading", { name: "Responsibilities" }).closest("section");
  expect(within(section).getByText("Work across teams.")).toBeInTheDocument();
  expect(within(section).getAllByRole("listitem").map(item => item.textContent))
    .toEqual(["Design APIs", "Review code", "Document releases"]);
  expect(within(section).getByText("Use C++ and C#.")).toBeInTheDocument();
  expect(within(screen.getByRole("complementary", { name: "Listing information" })).getByText("Posted"))
    .toBeInTheDocument();
});
