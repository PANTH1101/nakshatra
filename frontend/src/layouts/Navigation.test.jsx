import { afterEach, expect, it, vi } from "vitest";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { AuthContext, AUTH_STATUS } from "../app/authContextValue.js";
import { HomePage } from "../pages/HomePage.jsx";
import { PortalLayout } from "./PortalLayout.jsx";
import { PublicLayout } from "./PublicLayout.jsx";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function renderSite(role, status = role ? AUTH_STATUS.AUTHENTICATED : AUTH_STATUS.UNAUTHENTICATED) {
  const auth = { user: role ? { role } : null, status, isAuthenticated: Boolean(role), retrySession: vi.fn() };
  const router = createMemoryRouter([{
    element: <PublicLayout />,
    children: [{ path: "/", element: <HomePage /> }],
  }]);
  const view = render(<AuthContext.Provider value={auth}><RouterProvider router={router} /></AuthContext.Provider>);
  return { ...view, auth };
}

it("offers working registration and recruiter guidance alongside the public job search", () => {
  const { container } = renderSite();
  const brand = within(screen.getByRole("banner")).getByRole("link", { name: /नक्षत्र.*nakshatra/i });
  expect(brand).toHaveAttribute("href", "/");
  const hero = within(screen.getByRole("region", { name: /make your next move/i }));
  expect(hero.getByRole("link", { name: /create a profile/i })).toHaveAttribute("href", "/register");
  const recruiter = hero.getByRole("link", { name: /hiring/i });
  expect(recruiter).toHaveAttribute("href", "/#recruiters");
  expect(document.getElementById("recruiters")).toHaveTextContent(/register/i);
  expect(hero.getByRole("searchbox", { name: /job title, company or skill/i })).toBeInTheDocument();
  expect(hero.getByRole("search")).toHaveAttribute("action", "/jobs");
  expect(within(screen.getByRole("banner")).getByRole("link", { name: "Browse jobs" })).toHaveAttribute("href", "/jobs");
  expect(container.querySelector("a button, button a")).toBeNull();
});

it("keeps applicant help on the page and only expands the requested guidance", () => {
  renderSite();
  const guides = within(screen.getByRole("region", { name: /build your applicant profile/i }));
  const tools = guides.getAllByRole("listitem");
  expect(tools).toHaveLength(3);
  const [profile, files, review] = tools.map((item) => item.querySelector("details"));
  fireEvent.click(files.querySelector("summary"));
  expect(files).toHaveAttribute("open");
  expect(files).toHaveTextContent(/PDF or DOCX up to 5 MB/i);
  expect(profile).not.toHaveAttribute("open");
  expect(review).not.toHaveAttribute("open");
  fireEvent.click(files.querySelector("summary"));
  expect(files).not.toHaveAttribute("open");
});

it("withholds guest actions during session restoration and lets a failed check retry", () => {
  const { unmount } = renderSite(null, AUTH_STATUS.INITIALIZING);
  expect(screen.getByRole("status")).toHaveTextContent(/session/i);
  expect(screen.queryByRole("link", { name: /sign in/i })).toBeNull();
  unmount();
  const { auth } = renderSite(null, AUTH_STATUS.CHECK_FAILED);
  fireEvent.click(screen.getByRole("button", { name: /retry/i }));
  expect(auth.retrySession).toHaveBeenCalledTimes(1);
});

it.each(["APPLICANT", "RECRUITER", "ADMIN"])("restores the %s destination without a second register action", (role) => {
  const { container } = renderSite(role);
  expect(container.querySelector("a[href='/register']")).toBeNull();
  const hero = within(screen.getByRole("region", { name: /make your next move/i }));
  const routes = hero.getAllByRole("link").map((link) => link.getAttribute("href"));
  expect(routes).toEqual(role === "APPLICANT" ? ["/applicant/profile", "/applicant/resumes"] : ["/" + role.toLowerCase()]);
});

it("keeps the closed applicant drawer out of the tab order, restores focus and handles resizing", () => {
  const media = new EventTarget();
  vi.stubGlobal("matchMedia", () => media);
  const router = createMemoryRouter([{
    path: "/applicant",
    element: <PortalLayout variant="applicant" portalLabel="Applicant" />,
  }], { initialEntries: ["/applicant"] });
  const { container } = render(
    <AuthContext.Provider value={{ logout: vi.fn() }}>
      <RouterProvider router={router} />
    </AuthContext.Provider>,
  );
  const trigger = screen.getByRole("button", { name: "Open navigation menu" });
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(container.querySelector("a button")).toBeNull();
  fireEvent.click(trigger);
  const drawer = screen.getByRole("dialog");
  expect(drawer).toHaveFocus();
  expect(within(drawer).getByRole("link", { name: "My Profile" })).toHaveAttribute("href", "/applicant/profile");
  expect(within(drawer).getByRole("link", { name: "Find Jobs" })).toHaveAttribute("href", "/applicant/jobs");
  fireEvent.keyDown(drawer, { key: "Escape" });
  expect(trigger).toHaveFocus();
  expect(screen.queryByRole("dialog")).toBeNull();
  fireEvent.click(trigger);
  media.matches = true;
  act(() => media.dispatchEvent(new Event("change")));
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(document.body.style.overflow).not.toBe("hidden");
});

it("preserves focus when a recruiter starts typing before the navigation frame", async () => {
  const frames = [];
  vi.stubGlobal("requestAnimationFrame", callback => frames.push(callback));
  const router = createMemoryRouter([{
    path: "/recruiter",
    element: <PortalLayout variant="recruiter" portalLabel="Recruiter" />,
    children: [
      { path: "jobs", element: <p>Your jobs</p> },
      { path: "jobs/new", element: <input aria-label="Job title" /> },
    ],
  }], { initialEntries: ["/recruiter/jobs"] });
  render(<AuthContext.Provider value={{ logout: vi.fn() }}><RouterProvider router={router} /></AuthContext.Provider>);
  expect(screen.getByRole("link", { name: "My Jobs" })).toHaveAttribute("aria-current", "page");
  await act(() => router.navigate("/recruiter/jobs/new"));
  const input = screen.getByLabelText("Job title");
  input.focus();
  expect(frames.length).toBeGreaterThan(0);
  frames.forEach(callback => callback());
  expect(input).toHaveFocus();
});
