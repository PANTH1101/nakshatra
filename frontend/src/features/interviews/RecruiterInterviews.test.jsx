import { useState } from "react";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { beforeEach, afterEach, expect, it, vi } from "vitest";
import { createMemoryRouter, RouterProvider } from "react-router-dom";
import { apiClient } from "../../services/apiClient.js";
import { AuthContext } from "../../app/authContextValue.js";
import { RecruiterInterviews, RecruiterRound } from "./RecruiterInterviews.jsx";
import { RoundsPanel } from "./RoundsPanel.jsx";

const original = apiClient.defaults.adapter;
const route = "/recruiter/interviews";
const role = "RECRUITER";
const jobId = "12345678-0123-489a-abcd-012345678900";
const applicationId = "synthetic-app";
const parent = "/recruiter/jobs/"+jobId+"/applications/"+applicationId;
const next = new Date(Date.now()+72*3600000);
next.setUTCSeconds(0,0);
const row = {
  id:"round",jobId,applicationId,revision:3,title:"Product Engineer",fullName:"Maya Rao",
  companyDisplayName:"Example",roundNumber:2,status:"SCHEDULED",mode:"ONLINE",zoneId:"UTC",
  startsAt:next.toISOString(),endsAt:new Date(+next+2700000).toISOString(),
  events:[{ sequence:0,kind:"SCHEDULED",actorRole:role,occurredAt:next.toISOString() }],
  allowedActions:["RESCHEDULED","CANCELLED"],meetingUrl:"https://room.example.invalid/private",
};
const page = { items:[row],totalPages:1,totalElements:1,page:0 };
let requests;
let item;
let history;
let write;

beforeEach(() => {
  requests=[];
  item=row;
  history={ ...page, activeInterviewId:row.id, canSchedule:false, applicationRevision:2 };
  write=vi.fn();
  apiClient.defaults.adapter=async config => {
    const { method,url,params } = config;
    requests.push([method,url,params]);
    const ok = (data,status=200) => ({ status,data:{ success:true,data } });
    if (method!=="get") return write(config,ok);
    if (url.endsWith("/jobs")) return ok({ ...page,items:[{ id:jobId,title:"Product Engineer",status:"CLOSED" }] });
    if (url.endsWith("/interviews/round")) return ok(item);
    if (url.includes("/applications/")) return ok(history);
    return ok({ ...page,page:params.page,totalPages:2,totalElements:11 });
  };
});
afterEach(() => { apiClient.defaults.adapter=original; });

function Parent() {
  const [locked,setLocked] = useState(false);
  return <RoundsPanel role="recruiter" detail={{ id:applicationId,jobId }} locked={locked} setLocked={setLocked} />;
}

function mount(path) {
  const router=createMemoryRouter([
    { path:route,element:<RecruiterInterviews/> },
    { path:route+"/:interviewId",element:<RecruiterRound/> },
    { path:parent,element:<Parent /> },
  ],{ initialEntries:[path] });
  render(<AuthContext.Provider value={{user:{userId:"employer",role,roles:[role]}}}>
    <RouterProvider router={router}/></AuthContext.Provider>);
  return router;
}

const button = name => screen.getByRole("button",{ name });
function populate() {
  fireEvent.change(screen.getByLabelText("Date"),{ target:{ value:next.toISOString().slice(0,10) } });
  fireEvent.change(screen.getByLabelText("Time"),{ target:{ value:"14:30" } });
  fireEvent.change(screen.getByLabelText("Time zone"),{ target:{ value:"UTC" } });
  fireEvent.change(screen.getByLabelText(/Meeting URL/),{ target:{ value:"https://room.example.invalid/new" } });
}

it("restores the filtered agenda and scopes the job filter to this recruiter",async () => {
  const router=mount(route+"?view=ALL&status=SCHEDULED&jobId="+jobId);
  await screen.findByText("Maya Rao");
  expect(requests.some(([,url,params])=>url.endsWith("/interviews") && params.jobId===jobId && params.status==="SCHEDULED")).toBe(true);
  fireEvent.click(button("Next"));
  await screen.findByText("Page 2 of 2");
  const search = router.state.location.search;
  fireEvent.click(screen.getByText("Maya Rao"));
  fireEvent.click(await screen.findByText("Back to interviews"));
  await screen.findByText("Page 2 of 2");
  expect(router.state.location.search).toBe(search);
});

it("uses the active ID returned by eligibility and shows no scheduling control when disallowed",async () => {
  mount(parent);
  expect(await screen.findByRole("link",{ name:"View interview" })).toHaveAttribute("href",route+"/round");
  expect(screen.queryByText("Schedule interview")).toBeNull();
});

it("uses the server revision, retains invalid fields, and switches to the confirmed detail",async () => {
  history={ ...page, items:[],totalElements:0,canSchedule:true,applicationRevision:9 };
  write.mockRejectedValueOnce({ response:{ status:400 } });
  write.mockImplementationOnce((config,ok) => {
    expect(config.method).toBe("post");
    expect(JSON.parse(config.data)).toMatchObject({ expectedApplicationRevision:9,mode:"ONLINE",zoneId:"UTC",durationMinutes:45 });
    item={ ...row,revision:0 };
    return ok(item,201);
  });
  const router=mount(parent);
  fireEvent.click(await screen.findByText("Schedule interview"));
  populate();
  fireEvent.click(button("Review invitation"));
  fireEvent.click(button("Schedule interview"));
  await screen.findByText(/entries|kept|retained/i);
  fireEvent.click(button("Edit"));
  expect(screen.getByLabelText(/Meeting URL/)).toHaveValue("https://room.example.invalid/new");
  fireEvent.click(button("Review invitation"));
  fireEvent.click(button("Schedule interview"));
  await waitFor(() => expect(router.state.location.pathname).toBe(route+"/round"));
  expect(write).toHaveBeenCalledTimes(2);
});

it.each([409,0])("reconciles an unconfirmed decision (%s) by detail and parent GET without replay",async status => {
  mount(route+"/round");
  write.mockImplementationOnce(config => {
    expect(JSON.parse(config.data)).toEqual({ expectedRevision:3 });
    item={ ...row,revision:4,status:"CANCELLED",allowedActions:[],meetingUrl:null };
    return Promise.reject(status ? { response:{ status } } : new Error("Disconnected"));
  });
  fireEvent.click(await screen.findByText("Cancel interview"));
  const confirm = button("Confirm cancel interview");
  fireEvent.click(confirm);
  fireEvent.click(confirm);
  await screen.findByText("Cancelled");
  expect(write).toHaveBeenCalledTimes(1);
  expect(requests.filter(([m,url])=>m==="get" && url.includes("/applications/"))).toHaveLength(2);
  expect(screen.queryByRole("link",{ name:/Join on/ })).toBeNull();
  expect(screen.getByRole("status")).toHaveTextContent(/refresh|latest/);
});

it("prefills a request but replaces only after reviewing the new slot and joining details",async () => {
  item={ ...row,proposal:{ ...row,startsAt:new Date(+next+3600000).toISOString(),endsAt:new Date(+next+6300000).toISOString() },
    allowedActions:["RESCHEDULED","RESCHEDULE_DECLINED"] };
  mount(route+"/round");
  fireEvent.click(await screen.findByText("Replace invitation"));
  expect(screen.getByLabelText("Time")).toHaveValue(item.proposal.startsAt.slice(11,16));
  fireEvent.change(screen.getByLabelText("Mode"),{ target:{ value:"PHONE" } });
  fireEvent.change(screen.getByLabelText(/Phone instructions/),{ target:{ value:"Call reception" } });
  fireEvent.click(button("Review invitation"));
  expect(write).not.toHaveBeenCalled();
  write.mockRejectedValueOnce({ response:{ status:409 } });
  fireEvent.click(button("Replace invitation"));
  await waitFor(()=>expect(write).toHaveBeenCalledTimes(1));
  const { data,url }=write.mock.calls[0][0];
  expect(url).toMatch(/\/reschedule$/);
  expect(JSON.parse(data)).toMatchObject({ expectedRevision:3,phoneInstructions:"Call reception",mode:"PHONE" });
  expect(JSON.parse(data)).not.toHaveProperty("meetingUrl");
});

it.each(["RESCHEDULE_DECLINED","COMPLETED","NO_SHOW","CANCELLED"])("uses only allowed decision %s",async action => {
  item={ ...row,allowedActions:[action] };
  mount(route+"/round");
  const { decisions }=await import("./model.js");
  const [title,path,,values]=decisions[action];
  fireEvent.click(await screen.findByText(title));
  fireEvent.click(button("Confirm "+title.toLowerCase()));
  await waitFor(()=>expect(write).toHaveBeenCalledTimes(1));
  expect(write.mock.calls[0][0].url).toBe("/api/v1"+route+"/round/"+path);
  expect(JSON.parse(write.mock.calls[0][0].data)).toEqual({ expectedRevision:3,...values });
});

it.each([401,403,404,500])("denies unavailable private detail on HTTP %s",async status => {
  apiClient.defaults.adapter=async()=>{throw { response:{status} };};
  mount(route+"/round");
  await screen.findByRole("alert");
  expect(screen.queryByText("Cancel interview")).toBeNull();
});
