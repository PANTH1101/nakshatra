import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthContext } from "../../app/authContextValue.js";
import { apiClient } from "../../services/apiClient.js";
import { ApplicantOfferDetail, ApplicantOfferHistory, ApplicantOffers } from "./ApplicantOffers.jsx";
import { calendarDate, compensation } from "./model.js";
import { stamp } from "../interviews/time.js";

const original = apiClient.defaults.adapter;
const root = "/applicant/offers";
const applicationId = "application";
const expiries = new Date(Date.now()+7*86400000).toISOString();
const summary = { id:"offer", applicationId, jobId:"job", title:"Engineer", company:"Example",
  status:"PENDING", revision:0, expiresAt:expiries };
const terms = { amount:"1000.25", currency:"INR", salaryPeriod:"ANNUAL", employmentType:"FULL_TIME",
  joiningDate:"2030-03-10", location:"Surat", benefits:["Health"], additionalTerms:"Private clause" };
const initial = { summary, terms, applicationStatus:"SHORTLISTED", applicationRevision:2, allowedActions:["ACCEPT","DECLINE"] };
const asPage = items => ({ items, page:0, totalPages:items.length ? 1 : 0, totalElements:items.length });
const ok = data => ({ status:200, data:{data} });
let item, rows, send, calls, getError;

beforeEach(() => {
  item = initial;
  rows = [summary];
  send = vi.fn();
  calls = [];
  getError = null;
  apiClient.defaults.adapter = async config => {
    calls.push(config);
    if (config.method !== "get") return send(config);
    if (getError) throw { response:{ status:getError } };
    if (config.url.endsWith("/offers/offer")) return ok(item);
    if (config.url.endsWith("/applications/application")) return ok({ status:"HIRED", revision:3 });
    return ok(asPage(rows));
  };
});
afterEach(() => { apiClient.defaults.adapter = original; });
function show(path) {
  render(<AuthContext.Provider value={{ user:{ userId:"candidate",role:"APPLICANT" } }}>
    <MemoryRouter initialEntries={[path]}><Routes>
      <Route path={root} element={<ApplicantOffers/>}/>
      <Route path={root+"/:offerId"} element={<ApplicantOfferDetail/>}/>
      <Route path="/history" element={<ApplicantOfferHistory id={applicationId}/>}/>
    </Routes></MemoryRouter>
  </AuthContext.Provider>);
}
async function open(name) { fireEvent.click(await screen.findByRole("button",{ name })); }
function decision(status, applicationStatus, applicationRevision) {
  return { ...item, summary: { ...summary,status,revision:1 }, applicationStatus, applicationRevision, allowedActions:[] };
}

it("formats compensation, calendar dates and local deadlines", async () => {
  expect(compensation(terms,"en-US")).toMatch(/INR\s1,000.25 per year/);
  expect(calendarDate("2030-03-10","en-US")).toBe("Mar 10, 2030");
  expect(stamp("2030-03-10T09:30:00Z","Asia/Kolkata")).toContain("GMT+05:30");
  show(root+"/offer");
  expect(await screen.findByText("Private clause")).toBeVisible();
  expect(screen.getByText("Health")).toBeVisible();
  expect(screen.getByText(stamp(expiries))).toHaveAttribute("datetime",expiries);
});

it("confirms acceptance once and GETs the offer and hired application", async () => {
  let finish;
  send.mockImplementation(() => new Promise(resolve => { finish = resolve; }));
  show(root+"/offer");
  await open("Accept offer");
  expect(screen.getByRole("dialog")).toHaveTextContent(/application status to Hired/);
  expect(send).not.toHaveBeenCalled();
  const confirm = within(screen.getByRole("dialog")).getByRole("button",{ name:"Confirm acceptance" });
  fireEvent.click(confirm);
  fireEvent.click(confirm);
  await waitFor(() => expect(send).toHaveBeenCalledTimes(1));
  expect(JSON.parse(send.mock.calls[0][0].data)).toEqual({ expectedRevision:0,expectedApplicationRevision:2 });
  item = decision("ACCEPTED","HIRED",3);
  finish(ok(item));
  expect(await screen.findByText("Offer accepted. Your application is now Hired.")).toBeVisible();
  expect(await screen.findByText("Hired")).toBeVisible();
  expect(await screen.findByText("Accepted")).toBeVisible();
  expect(calls.filter(c => c.method === "get").map(c => c.url)).toEqual(
    expect.arrayContaining(["/api/v1/applicant/offers/offer","/api/v1/applicant/applications/application"]));
  expect(screen.queryByRole("button",{ name:"Accept offer" })).not.toBeInTheDocument();
});

it("confirms decline without changing the application status", async () => {
  send.mockImplementation(() => { item = decision("DECLINED","SHORTLISTED",2); return ok(item); });
  show(root+"/offer");
  await open("Decline offer");
  await open("Confirm decline");
  expect(await screen.findByText("Declined")).toBeVisible();
  expect(calls.some(r => r.url.endsWith("/applications/application"))).toBe(false);
});

it.each([409, 0])("reloads after an unconfirmed decision (%s) without retrying a write", async status => {
  send.mockImplementation(() => {
    item = { ...initial, summary:{ ...summary,status:"EXPIRED" }, allowedActions:[] };
    throw status ? { response:{ status } } : new Error("offline");
  });
  show(root+"/offer");
  await open("Accept offer");
  await open("Confirm acceptance");
  expect(await screen.findByText("Expired")).toBeVisible();
  expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  expect(screen.queryByRole("button",{ name:"Accept offer" })).not.toBeInTheDocument();
  expect(calls.filter(r => r.method==="get")).toHaveLength(2);
  expect(send).toHaveBeenCalledTimes(1);
});

it("uses owner-scoped application history and links without reading terms", async () => {
  show("/history");
  expect(await screen.findByRole("link",{ name:/Engineer/ })).toHaveAttribute("href",root+"/offer");
  expect(screen.queryByText("Private clause")).not.toBeInTheDocument();
  expect(calls[0].url).toBe("/api/v1/applicant/applications/application/offers");
});

it("shows a loading status before an empty result without private information", async () => {
  let finish;
  apiClient.defaults.adapter = () => new Promise(resolve => { finish = resolve; });
  show(root);
  expect(screen.getByLabelText("Loading offers")).toBeVisible();
  await waitFor(() => expect(finish).toBeTypeOf("function"));
  finish(ok(asPage([])));
  expect(await screen.findByText("No offers yet")).toBeVisible();
});

it.each([401,403,404,500])("renders the %s read failure without exposing private terms", async status => {
  getError = status;
  show(root+"/offer");
  const message = { 401:/Session expired/,403:/cannot access/,404:/offer is unavailable/,500:/Couldn’t load/ }[status];
  expect(await screen.findByText(message)).toBeVisible();
  expect(screen.queryByText("Private clause")).not.toBeInTheDocument();
});
