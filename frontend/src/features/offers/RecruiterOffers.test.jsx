import { useState } from "react";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthContext } from "../../app/authContextValue.js";
import { apiClient } from "../../services/apiClient.js";
import { RecruiterOffers, RecruiterOfferDetail, RecruiterOfferHistory } from "./RecruiterOffers.jsx";

const original = apiClient.defaults.adapter;
const placement = "/recruiter/jobs/job/applications/application";
const credentials = { user: { userId: "manager", role: "RECRUITER" } };
const summary = { id: "offer", applicationId: "application", jobId: "job", title: "Engineer",
  company: "Example", status: "PENDING", revision: 0, expiresAt: future(7) };
const terms = { amount: "1000.25", currency: "INR", salaryPeriod: "MONTHLY", employmentType: "FULL_TIME",
  joiningDate: "2030-03-10", location: "Surat", benefits: ["Health"], additionalTerms: "Private clause" };
const current = { summary, terms, applicationRevision: 2, applicationStatus: "SHORTLISTED", allowedActions: ["REPLACE","WITHDRAW"] };
const requests = [];
let history, detail, send, readError;
function future(days) { return new Date(Date.now() + days * 86400000).toISOString(); }
function page(items = []) { return { items, page: 0, totalPages: items.length ? 1 : 0, totalElements: items.length }; }
const ok = (data, status=200) => ({ status, data: { data } });
const fail = status => Promise.reject({ response: { status } });

beforeEach(() => {
  requests.length = 0;
  history = { canIssue:true, offers:page(), applicationRevision:2, defaultDeadline:future(7), latestDeadline:future(30) };
  detail = current;
  send = vi.fn();
  readError = null;
  apiClient.defaults.adapter = async config => {
    requests.push(config);
    if (config.method !== "get") return send(config);
    if (readError) return fail(readError);
    if (config.url.includes("/applications/")) return ok(history);
    if (config.url === "/api/v1/recruiter/offers") return ok(page([summary]));
    return ok(detail);
  };
});
afterEach(() => { apiClient.defaults.adapter = original; });

function Application() {
  const [editing,setEditing] = useState(false);
  return <RecruiterOfferHistory jobId="job" applicationId="application" editing={editing} setEditing={setEditing} />;
}

function show(path) {
  return render(<AuthContext.Provider value={credentials}><MemoryRouter initialEntries={[path]}>
    <Routes>
      <Route path="/recruiter/offers" element={<RecruiterOffers />} />
      <Route path="/recruiter/offers/:offerId" element={<RecruiterOfferDetail />} />
      <Route path={placement} element={<Application />} />
    </Routes>
  </MemoryRouter></AuthContext.Provider>);
}

async function click(name) { fireEvent.click(await screen.findByRole("button",{ name })); }
const fill = (label,value) => fireEvent.change(screen.getByLabelText(label),{ target:{ value } });
function fillTerms() {
  fill("Compensation amount","1000.25");
  fill("Currency code","INR");
  fill("Salary period","MONTHLY");
  fill("Employment type","FULL_TIME");
  fill("Joining date","2030-03-10");
  fill("Work location","Surat");
  fill("Benefits (optional, one per line)","Health");
  fill("Additional terms (optional)","Private clause");
}
async function review() { await click("Review offer"); }

it("uses server eligibility and explains an unresolved interview without showing the form", async () => {
  history = { ...history, canIssue:false, reason:"UNRESOLVED_INTERVIEW" };
  show(placement);
  expect(await screen.findByText(/Resolve any open interview/)).toBeVisible();
  expect(screen.queryByRole("button",{ name:"Create offer" })).not.toBeInTheDocument();
});

it("validates terms and the deadline before issuing only after explicit confirmation", async () => {
  send.mockResolvedValue(ok(current,201));
  show(placement);
  await click("Create offer");
  fillTerms();
  fill("Compensation amount","-2");
  await review();
  expect(screen.getByRole("alert")).toHaveTextContent("positive compensation");
  fill("Compensation amount","1000.25");
  fill("Custom response deadline (optional)","2000-01-02T09:00");
  await review();
  expect(screen.getByRole("alert")).toHaveTextContent("future deadline");
  fill("Custom response deadline (optional)","");
  await review();
  expect(send).not.toHaveBeenCalled();
  await click("Send offer");
  expect(await screen.findByRole("heading",{ name:"Offer terms" })).toBeVisible();
  expect(JSON.parse(send.mock.calls[0][0].data)).toEqual({ terms, expectedApplicationRevision:2 });
});

it("does not allow double dispatch and keeps terms after a validation error", async () => {
  let rejected;
  send.mockImplementation(() => new Promise((resolve,reject) => { rejected = reject; }));
  show(placement);
  await click("Create offer");
  fillTerms();
  await review();
  const action = screen.getByRole("button",{ name:"Send offer" });
  fireEvent.click(action);
  fireEvent.click(action);
  await waitFor(() => expect(send).toHaveBeenCalledTimes(1));
  rejected({ response:{ status:400 } });
  expect(await screen.findByRole("alert")).toHaveTextContent("server rejected");
  await click("Back to terms");
  expect(screen.getByLabelText("Compensation amount")).toHaveValue("1000.25");
});

it("withdraws using both revisions and refreshes a stale response without replay", async () => {
  send.mockImplementation(() => {
    detail = { ...current, summary:{ ...summary,status:"EXPIRED" }, allowedActions:[] };
    return fail(409);
  });
  show("/recruiter/offers/offer");
  await click("Withdraw offer");
  expect(screen.getByRole("dialog")).toHaveTextContent("application remains shortlisted");
  await click("Confirm withdrawal");
  expect(await screen.findByText(/application changed/)).toBeVisible();
  expect(await screen.findByText("Expired")).toBeVisible();
  expect(screen.queryByRole("button",{ name:"Withdraw offer" })).not.toBeInTheDocument();
  expect(JSON.parse(send.mock.calls[0][0].data)).toEqual({ expectedRevision:0,expectedApplicationRevision:2 });
  expect(send).toHaveBeenCalledTimes(1);
  expect(requests.filter(r => r.method === "get")).toHaveLength(2);
});

it("requires fresh complete terms for replacement and handles an ambiguous write via GET", async () => {
  send.mockImplementation(() => Promise.reject(new Error("network")));
  show("/recruiter/offers/offer");
  await click("Replace offer");
  expect(within(screen.getByRole("dialog")).getByLabelText("Work location")).toHaveValue("");
  fillTerms();
  await review();
  fireEvent.click(within(screen.getByRole("dialog")).getByRole("button",{ name:"Replace offer" }));
  expect(await screen.findByText(/couldn’t confirm/)).toBeVisible();
  expect(send).toHaveBeenCalledTimes(1);
  expect(requests.filter(r => r.method === "get")).toHaveLength(2);
});

it("renders a sanitized missing response without offer terms", async () => {
  readError = 404;
  show("/recruiter/offers/offer");
  expect(await screen.findByText(/offer is unavailable/)).toBeVisible();
  expect(screen.queryByText("Private clause")).not.toBeInTheDocument();
});

it("lists summaries without loading private terms", async () => {
  show("/recruiter/offers");
  expect(await screen.findByRole("link",{ name:/Engineer/ })).toHaveAttribute("href","/recruiter/offers/offer");
  expect(screen.queryByText("Private clause")).not.toBeInTheDocument();
  expect(requests.map(r => r.url)).toEqual(["/api/v1/recruiter/offers"]);
});

it("withdraws and displays the server response on a fresh GET", async () => {
  send.mockImplementation(() => {
    detail = { ...current, summary:{ ...summary,status:"WITHDRAWN",revision:1 }, reason:"RECRUITER", allowedActions:[] };
    return ok(detail);
  });
  show("/recruiter/offers/offer");
  await click("Withdraw offer");
  await click("Confirm withdrawal");
  expect(await screen.findByText("Withdrawn by the recruiter.")).toBeVisible();
  expect(screen.queryByRole("button",{ name:"Replace offer" })).not.toBeInTheDocument();
});

it("opens the new record after a successful replacement", async () => {
  send.mockImplementation(() => {
    detail = { ...current, summary:{ ...summary,id:"replacement" } };
    return ok(detail);
  });
  show("/recruiter/offers/offer");
  await click("Replace offer");
  fillTerms();
  await review();
  fireEvent.click(within(screen.getByRole("dialog")).getByRole("button",{ name:"Replace offer" }));
  await waitFor(() => expect(requests.some(r => r.method === "get" && r.url.endsWith("/offers/replacement"))).toBe(true));
  expect(send).toHaveBeenCalledTimes(1);
});

it("supports keyboard dismissal and restores focus without sending", async () => {
  show(placement);
  const open = await screen.findByRole("button",{ name:"Create offer" });
  open.focus();
  fireEvent.click(open);
  expect(screen.getByRole("dialog")).toHaveFocus();
  fireEvent.keyDown(document,{ key:"Escape" });
  expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  expect(open).toHaveFocus();
  expect(send).not.toHaveBeenCalled();
});
