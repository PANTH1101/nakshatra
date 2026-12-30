import { render, screen, fireEvent, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { apiClient } from "../../services/apiClient.js";
import { AuthContext } from "../../app/authContextValue.js";
import { ApplicantInterviews, ApplicantRound } from "./ApplicantInterviews.jsx";
import { RoundsPanel } from "./RoundsPanel.jsx";

const original = apiClient.defaults.adapter;
const base = "/applicant/interviews";
const url = base+"/first";
const app = "/applicant/applications/candidate";
const user = { userId:"amy",role:"APPLICANT",roles:["APPLICANT"] };
const secret = "https://meet.example.invalid/code";
const start = new Date(Date.now()+3*86400000);
start.setUTCSeconds(0,0);
const item = {
  id:"first", jobId:"listing", applicationId:"candidate",companyDisplayName:"Fictional Studio",
  title:"Hardware Engineer",revision:4,startsAt:start.toISOString(),endsAt:new Date(+start+2700000).toISOString(),
  zoneId:"UTC",mode:"ONLINE",roundNumber:2,status:"SCHEDULED",allowedActions:["ACCEPTED","DECLINED","RESCHEDULE_REQUESTED"],
  events:[{ sequence:0,kind:"SCHEDULED",actorRole:"RECRUITER",occurredAt:start.toISOString() }],
};
const accepted = { ...item,status:"ACCEPTED",allowedActions:["CANCELLED","RESCHEDULE_REQUESTED"],meetingUrl:secret };
let current;
let send;
let reads;
let read;
beforeEach(()=>{
  current=item;
  reads=[];
  send=vi.fn();
  read=vi.fn(()=>current);
  apiClient.defaults.adapter=async req=>{
    const ok = data => ({ status:200, data:{ data },headers:{},config:req });
    if (req.method !== "get") return send(req,ok);
    reads.push(req.url);
    if (req.url.endsWith("/first") || req.url.endsWith("/second")) return ok(await read(req));
    return ok({ items:[current],page:0,totalPages:1,totalElements:1 });
  };
});
afterEach(()=>{ apiClient.defaults.adapter=original; });

function mount(path=url) {
  const router = createMemoryRouter([
    { path:base,element:<ApplicantInterviews/> },
    { path:base+"/:interviewId",element:<ApplicantRound/> },
    { path:app,element:<RoundsPanel role="applicant" detail={{id:item.applicationId,jobId:item.jobId}}/> },
  ],{ initialEntries:[path] });
  render(<AuthContext.Provider value={{user}}><RouterProvider router={router} /></AuthContext.Provider>);
  return router;
}
const button = name => screen.getByRole("button",{name});
const click = async name => fireEvent.click(await screen.findByRole("button",{name}));
const join = () => screen.queryByRole("link",{name:/Join on/});

it("links the application history to the current invitation and returns to the same application",async()=>{
  const router=mount(app);
  fireEvent.click(await screen.findByText("Review invitation"));
  await screen.findByRole("heading",{name:"Hardware Engineer"});
  expect(reads[0]).toBe("/api/v1"+app+"/interviews");
  fireEvent.click(screen.getByText("Back to application"));
  await waitFor(()=>expect(router.state.location.pathname).toBe(app));
});

it("keeps job filters recruiter-only and restores the applicant view",async()=>{
  const router=mount(base+"?jobId=private&view=ALL");
  await screen.findByText("Fictional Studio");
  expect(screen.queryByLabelText("Job")).toBeNull();
  fireEvent.click(button("Upcoming"));
  await screen.findByText("Review invitation");
  expect(router.state.location.search).not.toContain("jobId");
  fireEvent.click(screen.getByText("Review invitation"));
  fireEvent.click(await screen.findByText("Back to interviews"));
  await screen.findByText("Fictional Studio");
  expect(router.state.location.pathname).toBe(base);
});

it("only shows joining details on accepted detail and removes them on expiry or revocation",async()=>{
  current={ ...item,meetingUrl:secret };
  mount();
  await screen.findByText("Accept invitation");
  expect(join()).toBeNull();
  current=accepted;
  fireEvent.focus(window);
  await waitFor(()=>expect(join()).toHaveAttribute("href",secret));
  expect(join()).toHaveAttribute("referrerpolicy","no-referrer");
  expect(join().rel).toContain("noopener");
  read.mockRejectedValueOnce({response:{status:404}});
  window.dispatchEvent(new Event("focus"));
  await screen.findByText(/information is unavailable/);
  expect(join()).toBeNull();
});

it.each([
  ["PHONE","phoneInstructions","Start the call from reception"],
  ["IN_PERSON","venue","Floor 2, Building B"],
])("gates private %s details separately from public location",async(mode,key,text)=>{
  current={ ...item,mode,[key]:text,location:"Surat" };
  mount();
  await screen.findByText("Accept invitation");
  expect(screen.queryByText(text)).toBeNull();
  if (mode==="IN_PERSON") expect(screen.getByText("Surat")).toBeInTheDocument();
  current={ ...current,status:"ACCEPTED",allowedActions:["CANCELLED"] };
  window.dispatchEvent(new Event("focus"));
  expect(await screen.findByText(text)).toBeInTheDocument();
});

it("does not render unsafe joining targets or invent unavailable actions",async()=>{
  current={ ...accepted,allowedActions:[],meetingUrl:"javascript:alert(0)" };
  mount();
  await screen.findByText("Appointment");
  expect(join()).toBeNull();
  expect(screen.queryByText("Cancel interview")).toBeNull();
  expect(document.body.innerHTML).not.toContain("javascript:alert");
});

it.each([
  ["Accept invitation","response",{ response:"ACCEPTED" },"ACCEPTED"],
  ["Decline invitation","response",{ response:"DECLINED" },"DECLINED"],
  ["Cancel interview","cancel",{},"CANCELLED"],
])("confirms %s with the current revision exactly once",async(label,route,body,status)=>{
  if (route==="cancel") current=accepted;
  let release;
  const response = new Promise(resolve=>{release=resolve;});
  send.mockImplementationOnce(async (config,ok)=>{
    await response;
    current={ ...item,revision:5,status,allowedActions:[],meetingUrl:status==="ACCEPTED"?secret:null };
    return ok(current);
  });
  mount();
  await click(label);
  const dialog=screen.getByRole("dialog");
  if (route==="cancel") expect(dialog).toHaveTextContent(/application will remain|application will stay/i);
  const confirm=within(dialog).getByRole("button",{ name:/Confirm / });
  fireEvent.click(confirm);
  fireEvent.click(confirm);
  await waitFor(()=>expect(send).toHaveBeenCalledTimes(1));
  expect(send.mock.calls[0][0].url).toBe("/api/v1"+url+"/"+route);
  expect(JSON.parse(send.mock.calls[0][0].data)).toEqual({ ...body,expectedRevision:4 });
  if (route==="response") expect(join()).toBeNull();
  release();
  await waitFor(()=>expect(screen.queryByRole("dialog")).toBeNull());
  await waitFor(() => expect(Boolean(join())).toBe(status==="ACCEPTED"));
  expect(reads.filter(x=>x.endsWith("/first"))).toHaveLength(2);
  expect(send).toHaveBeenCalledTimes(1);
});

it("requests a time without replacing or leaking the accepted booking",async()=>{
  current=accepted;
  mount();
  await click("Request another time");
  expect(screen.getByText(/does not reserve/)).toBeVisible();
  const day=new Date(+start+86400000).toISOString().slice(0,10);
  fireEvent.change(screen.getByLabelText("Date"),{target:{value:day}});
  fireEvent.change(screen.getByLabelText("Time"),{target:{value:"14:00"}});
  fireEvent.change(screen.getByLabelText("Time zone"),{target:{value:"Asia/Kolkata"}});
  fireEvent.click(button("Review request"));
  expect(screen.getByRole("dialog")).toHaveTextContent(/reserved/);
  expect(send).not.toHaveBeenCalled();
  send.mockImplementationOnce((config,ok)=>{
    current={ ...accepted,revision:5,allowedActions:["CANCELLED"],proposal:{...item,
      startsAt:day+"T08:30Z",endsAt:day+"T09:15Z",zoneId:"Asia/Kolkata"},requestPending:true };
    return ok(current);
  });
  fireEvent.click(button("Send request"));
  await screen.findByText("Requested time");
  expect(join()).toHaveAttribute("href",secret);
  expect(screen.queryByText("Request another time")).toBeNull();
  const sent=send.mock.calls[0][0];
  expect(sent.url).toBe("/api/v1"+url+"/reschedule-request");
  expect(JSON.parse(sent.data)).toEqual({ expectedRevision:4,proposedStart:day+"T14:00+05:30",proposedZone:"Asia/Kolkata" });
});

it.each([409,0])("reconciles an uncertain acceptance (%i) through reads and requires a new decision",async status=>{
  send.mockImplementationOnce(()=>{
    current={ ...item,revision:5,events:[...item.events,{sequence:5,kind:"RESCHEDULED",actorRole:"RECRUITER",
      occurredAt:start.toISOString()}] };
    throw status ? {response:{status}} : new Error("Unconfirmed");
  });
  mount();
  await click("Accept invitation");
  await click("Confirm accept invitation");
  await screen.findByText(/replacement invitation/);
  expect(screen.getByRole("status")).toHaveTextContent(/latest|refresh/);
  expect(screen.getByText("Accept invitation")).toBeEnabled();
  expect(join()).toBeNull();
  expect(send).toHaveBeenCalledTimes(1);
  expect(reads).toEqual(["/api/v1"+url,"/api/v1"+app+"/interviews","/api/v1"+url,"/api/v1"+app+"/interviews"]);
});

it("a late detail cannot displace a different route",async()=>{
  let finish;
  read.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve;}));
  const router=mount();
  await waitFor(()=>expect(read).toHaveBeenCalledTimes(1));
  current={ ...item,id:"second",title:"Other interview" };
  await router.navigate(base+"/second");
  await screen.findByText("Other interview");
  expect(read.mock.calls[0][0].signal.aborted).toBe(true);
  finish(accepted);
  await waitFor(()=>expect(screen.getByText("Other interview")).toBeVisible());
  expect(join()).toBeNull();
});
