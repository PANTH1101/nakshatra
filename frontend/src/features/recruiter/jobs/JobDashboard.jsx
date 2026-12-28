import { useCallback, useState } from "react";
import { Link, Navigate, useLocation, useSearchParams } from "react-router-dom";
import { BriefcaseBusiness, ChevronLeft, ChevronRight, Plus } from "lucide-react";
import { Alert, Button } from "../../../components/index.js";
import { useAuth } from "../../../app/useAuth.js";
import { changeStatus, getJob, jobsPath, listJobs } from "./jobApi.js";
import { employment, workplaces, statuses, editorValues, prepareJob } from "./jobModel.js";
import { JobActions, JobConfirmation, JobDate, JobFeedback, JobLoading, JobStatus } from "./JobControls.jsx";
import { useJobs, useJobMutation } from "./useJobs.js";
import { applicationListPath } from "../applications/recruiterApplicationApi.js";
import "./jobs.css";
import "../../workspace.css";

export function JobDashboard() {
  const [params] = useSearchParams();
  const { user } = useAuth();
  const status = Object.hasOwn(statuses, params.get("status")) ? params.get("status") : undefined;
  const page = Math.max(0, Math.min(1000, Math.floor(Number(params.get("page"))) || 0));
  return <JobList key={[user.userId, status, page].join("/")} status={status} page={page} />;
}

function JobList({ status, page }) {
  const { search, state } = useLocation();
  const load = useCallback(signal => listJobs(status, page, signal), [status, page]);
  const { data, error, reload } = useJobs(load);
  const { busy, error: failure, setError, run } = useJobMutation();
  const [pending, setPending] = useState(null);
  const [notice, setNotice] = useState(state?.notice);
  const [incomplete, setIncomplete] = useState(null);
  const filter = status ? "?status=" + status : "";
  const pageUrl = index => jobsPath + filter + (index ? (filter ? "&" : "?") + "page=" + index : "");
  const blocked = failure?.status === 409;
  function refresh() {
    setError(null);
    setIncomplete(null);
    reload();
  }

  function ask(action, job) {
    setNotice(null);
    setIncomplete(null);
    setError(null);
    if (action !== "publish") {
      setPending({ action, job });
      return;
    }
    // The paged summary omits the description and other publication fields.
    run(async () => {
      const detail = await getJob(job.id);
      if (detail.status !== "DRAFT" || detail.revision !== job.revision) {
        setError({ status: 409, message: "This draft has changed. Reload before publishing." });
        return;
      }
      const { errors } = prepareJob(editorValues(detail), detail, true);
      if (Object.keys(errors).length) {
        setIncomplete({ job, errors });
        return;
      }
      setPending({ action, job: detail });
    });
  }

  function confirm() {
    run(async () => {
      try {
        await changeStatus(pending.job, pending.action);
        setNotice({ publish: "Job published.", close: "Job closed.", delete: "Draft deleted." }[pending.action]);
        reload();
      } finally {
        setPending(null);
      }
    });
  }

  if (data && !data.items.length && page > 0) {
    return <Navigate replace to={pageUrl(Math.max(0, data.totalPages - 1))} state={{ notice }} />;
  }
  return <div className="jobs workflow-workspace recruiter-jobs-workspace">
    <header className="workspace-hero">
      <span className="workspace-emblem"><BriefcaseBusiness size={22} aria-hidden="true" /></span>
      <div>
        <h1>Your jobs</h1>
        <p>Manage drafts, published listings and closed roles.</p>
      </div>
      <Link className="nk-btn nk-btn--primary nk-btn--md" to={jobsPath + "/new" + search}>
        <Plus size={18} aria-hidden="true" />Create job
      </Link>
    </header>
    <div className="workspace-sheet">
      <nav className="jobs-filters workspace-filters" aria-label="Filter by status">
        {Object.entries({ ALL: "All", ...statuses }).map(([key, label]) =>
          <Link key={key} aria-current={(status || "ALL") === key ? "page" : undefined}
            to={jobsPath + (key === "ALL" ? "" : "?status=" + key)}>{label}</Link>)}
      </nav>
      {notice && <Alert variant="success" onClose={() => setNotice(null)}>{notice}</Alert>}
      <JobFeedback error={failure} reload={refresh} />
      {incomplete && <Alert variant="warning" title="Complete the draft before publishing" onClose={() => setIncomplete(null)}>
        {Object.values(incomplete.errors).join(" ")}{" "}
        <Link to={jobsPath + "/" + incomplete.job.id + "/edit" + search}>Edit draft</Link>
      </Alert>}
      {!data ? <JobLoading error={error} reload={refresh} /> : data.items.length === 0 ?
        <div className="jobs-empty">
          <BriefcaseBusiness size={32} aria-hidden="true" />
          <h2>{status ? "No " + statuses[status].toLowerCase() + " jobs" : "Create your first job"}</h2>
          {status ? <Link to={jobsPath}>Show all jobs</Link> : <p>Start with a title. Only published jobs can appear in search.</p>}
        </div> :
        <>
          <div className="jobs-grid jobs-columns" aria-hidden="true">
            <span>Job</span><span>Status</span><span>Published</span><span>Deadline</span><span>Actions</span>
          </div>
          <ul className="jobs-list" aria-label="Job listings" aria-busy={busy}>
            {data.items.map(job => <li key={job.id} className="jobs-grid">
              <div>
                <h2><Link to={jobsPath + "/" + job.id + search}>{job.title}</Link></h2>
                {job.companyDisplayName && <p>{job.companyDisplayName}</p>}
                <small>{[employment[job.employmentType], workplaces[job.workplaceType], job.location].filter(Boolean).join(" · ")}</small>
              </div>
              <JobStatus job={job} />
              <div className="job-date"><span>Published</span><JobDate value={job.publishedAt} /></div>
              <div className="job-date"><span>Deadline</span><JobDate value={job.applicationDeadline} fallback="No deadline" /></div>
              <div className="job-application-actions">
                {job.status !== "DRAFT" && <Link className="nk-btn nk-btn--secondary nk-btn--sm"
                    to={applicationListPath(job.id)}>View applications</Link>}
                <JobActions job={job} onAction={ask} disabled={busy || blocked} />
              </div>
            </li>)}
          </ul>
          <nav className="jobs-pages" aria-label="Job pages">
            <span>{data.totalElements} {data.totalElements === 1 ? "job" : "jobs"}</span>
            {page > 0 && <Link to={pageUrl(page - 1)}><ChevronLeft size={16} aria-hidden="true" />Previous</Link>}
            <span>Page {page + 1} of {data.totalPages}</span>
            {page + 1 < data.totalPages && page < 1000 && <Link to={pageUrl(page + 1)}>Next<ChevronRight size={16} aria-hidden="true" /></Link>}
          </nav>
        </>}
    </div>
    <JobConfirmation action={pending?.action} title={pending?.job.title} busy={busy}
      cancel={() => setPending(null)} confirm={confirm} />
  </div>;
}
