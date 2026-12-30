import { useCallback, useState } from "react";
import { Link, useLocation, useSearchParams } from "react-router-dom";
import { ArrowLeft, CalendarDays } from "lucide-react";
import { useAuth } from "../../app/useAuth.js";
import { Button } from "../../components/index.js";
import { listJobs } from "../recruiter/jobs/jobApi.js";
import { useApplication } from "../applicant/applications/useApplication.js";
import { query, statuses } from "./model.js";
import { agenda } from "./api.js";
import { Loading, Rounds } from "./Shared.jsx";
import { useInterviews } from "./useInterviews.js";

function JobFilter({ value, change }) {
  const [page,setPage] = useState(0);
  const load = useCallback(signal => listJobs(undefined,page,signal),[page]);
  const jobs = useApplication(load);
  if (!jobs.data) return <Loading query={jobs} label="Loading jobs" />;
  const choices = jobs.data.items.filter(job => job.status !== "DRAFT");
  return <div className="iv-jobs">
    <label>Job<select value={value || ""} onChange={e => change({ jobId:e.target.value })}>
      <option value="">All jobs</option>
      {value && !choices.some(job => job.id === value) && <option value={value}>Selected job</option>}
      {choices.map(job => <option key={job.id} value={job.id}>{job.title} · {job.status.toLowerCase()} · {job.id.slice(0,8)}</option>)}
    </select></label>
    {jobs.data.totalPages > 1 && <div className="iv-buttons">
      <Button variant="ghost" disabled={!page} onClick={() => setPage(page-1)}>Previous jobs</Button>
      <Button variant="ghost" disabled={page+1>=jobs.data.totalPages} onClick={() => setPage(page+1)}>More jobs</Button>
    </div>}
  </div>;
}

function Calendar({ role, filter, change, search }) {
  const { view,status,jobId,page,size } = filter;
  const load = useCallback(signal => agenda(role,{ view,status,jobId,page,size },signal),[role,view,status,jobId,page,size]);
  const result = useInterviews(load);
  const recruiter = role === "recruiter";
  return <article className="iv">
    <header className="iv-head">
      <div><h1>Interviews</h1><p>Times shown in {Intl.DateTimeFormat().resolvedOptions().timeZone}.</p></div>
      {recruiter && <Link className="iv-link" to="/recruiter/jobs"><ArrowLeft size={16} aria-hidden="true"/> My jobs</Link>}
    </header>
    <section aria-label="Interview filters" className="iv-controls">
      <div className="iv-views">{[["UPCOMING","Upcoming"],["PAST","Past"],["ALL","All"]].map(([v,label]) =>
        <button key={v} aria-pressed={view===v} onClick={() => change({ view:v })}>
          {v==="UPCOMING" && <CalendarDays size={17} aria-hidden="true" />}{label}</button>)}</div>
      {recruiter && <JobFilter value={jobId} change={change} />}
      <label>Status<select value={status || ""} onChange={e => change({ status:e.target.value })}>
        <option value="">All statuses</option>
        {Object.entries(statuses).map(([key,title]) => <option value={key} key={key}>{title}</option>)}
      </select></label>
    </section>
    {result.data ? <>
      <p aria-live="polite">{result.data.totalElements} {result.data.totalElements===1?"interview":"interviews"}</p>
      <Rounds page={result.data} role={role} move={next => change({ page:next })} state={{ agenda:search }} />
    </> : <Loading query={result} />}
  </article>;
}

export function Agenda({ role }) {
  const { user } = useAuth();
  const { search } = useLocation();
  const [params, setParams] = useSearchParams();
  const filter = query(params,role==="recruiter");
  function change(values) {
    const next = { ...filter,page:0,...values };
    const enabled = Object.entries(next).filter(([k,v]) => v && k !== "size");
    setParams(new URLSearchParams(enabled));
  }
  return <Calendar key={[user.userId,role,search].join("/")} role={role} filter={filter} search={search} change={change} />;
}
