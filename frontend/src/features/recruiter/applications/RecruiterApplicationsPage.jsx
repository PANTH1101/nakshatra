import { useCallback } from "react";
import { Link, Navigate, useLocation, useParams, useSearchParams } from "react-router-dom";
import { ArrowLeft, ArrowRight, ChevronLeft, ChevronRight, Inbox, UserRound } from "lucide-react";
import { Alert } from "../../../components/index.js";
import { useAuth } from "../../../app/useAuth.js";
import { DateTime, RequestState, Status } from "../../applicant/applications/ApplicationState.jsx";
import { useApplication } from "../../applicant/applications/useApplication.js";
import { getJob, jobsPath } from "../jobs/jobApi.js";
import { applicationListPath, listApplications } from "./recruiterApplicationApi.js";
import "../../applicant/applications/applications.css";
import "./recruiterApplications.css";
import "../../workspace.css";

const statuses = {
  SUBMITTED: "Submitted",
  UNDER_REVIEW: "Under review",
  SHORTLISTED: "Shortlisted",
  REJECTED: "Rejected",
  WITHDRAWN: "Withdrawn",
  HIRED: "Hired",
};
const lastSupportedPage = 1000;

export function RecruiterApplicationsPage() {
  const { jobId } = useParams();
  const { user } = useAuth();
  const [params] = useSearchParams();
  const rawPage = params.get("page");
  const page = /^\d+$/.test(rawPage ?? "") ? Math.min(Number(rawPage), lastSupportedPage) : 0;
  const rawStatus = params.get("status");
  const status = Object.hasOwn(statuses, rawStatus) ? rawStatus : undefined;
  return <ReceivedApplications key={[user.userId, jobId, status, page].join("/")}
    jobId={jobId} status={status} page={page} />;
}

function ReceivedApplications({ jobId, page, status }) {
  const { search } = useLocation();
  const path = applicationListPath(jobId);
  const load = useCallback(async signal => {
    const [job, applications] = await Promise.all([getJob(jobId, signal), listApplications(jobId, page, status, signal)]);
    return { job, applications };
  }, [jobId, page, status]);
  const { data, error, reload } = useApplication(load);

  function pageUrl(index, filter = status) {
    const query = new URLSearchParams();
    if (filter) query.set("status", filter);
    if (index) query.set("page", index);
    return path + (query.size ? "?" + query : "");
  }

  const applications = data?.applications;
  if (applications && !applications.items.length && page > 0) {
    return <Navigate replace to={pageUrl(Math.max(0, applications.totalPages - 1))} />;
  }

  return <div className="submission-page recruiter-applications workflow-workspace">
    <Link className="review-back workspace-back" to={jobsPath + "/" + encodeURIComponent(jobId)}>
      <ArrowLeft size={16} aria-hidden="true" /> Back to job
    </Link>
    <header className="workspace-hero">
      <span className="workspace-emblem"><Inbox size={22} aria-hidden="true" /></span>
      <div>
        <h1>Received applications</h1>
        {data && <p>{[data.job.title, data.job.companyDisplayName].filter(Boolean).join(" · ")}
          {data.job.status === "CLOSED" && " · Closed listing"}</p>}
      </div>
    </header>
    {!data ? <RequestState label="Loading applications" error={error} retry={reload}
      missing={<Alert variant="warning">This listing is unavailable or you don’t have access to it.</Alert>} /> : <div className="workspace-sheet">
      <nav className="review-filters workspace-filters" aria-label="Filter applications by status">
        <Link to={pageUrl(0, "")} aria-current={!status ? "page" : undefined}>All</Link>
        {Object.entries(statuses).map(([value, label]) => <Link key={value} to={pageUrl(0, value)}
          aria-current={status === value ? "page" : undefined}>{label}</Link>)}
      </nav>
      {applications.items.length === 0 ? <section className="review-panel review-empty">
        <h2>{status ? "No applications with this status" : "No applications yet"}</h2>
        {status && <Link to={pageUrl(0, "")}>Show all applications</Link>}
      </section> : <>
        <p className="review-count" role="status">{applications.totalElements} {applications.totalElements === 1
          ? "application" : "applications"}{status && " matching this status"}</p>
        <ul className="review-list" aria-label="Received applications">
          {applications.items.map(item => <li key={item.id}>
            <Link className="review-row" to={path + "/" + encodeURIComponent(item.id) + search}>
              <div className="review-identity">
                <span className="workspace-row-icon"><UserRound size={18} aria-hidden="true" /></span>
                <div><strong>{item.fullName || "Applicant details unavailable"}</strong>
                  <span>{item.title || "Submitted listing"}</span></div>
              </div>
              <Status value={item.status} />
              <span>Submitted <DateTime value={item.submittedAt} /></span>
              <ArrowRight size={18} aria-hidden="true" />
            </Link>
          </li>)}
        </ul>
        {applications.totalPages > 1 && <nav className="review-pages" aria-label="Application pages">
          {page > 0 && <Link to={pageUrl(page - 1)}><ChevronLeft size={16} aria-hidden="true" /> Previous</Link>}
          <span>Page {applications.page + 1} of {applications.totalPages}</span>
          {page + 1 < applications.totalPages && page < lastSupportedPage &&
            <Link to={pageUrl(page + 1)}>Next <ChevronRight size={16} aria-hidden="true" /></Link>}
        </nav>}
      </>}
    </div>}
  </div>;
}
