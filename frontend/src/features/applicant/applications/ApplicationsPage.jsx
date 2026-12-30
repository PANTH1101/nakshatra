import { useCallback } from "react";
import { ArrowUpRight, ClipboardList } from "lucide-react";
import { Link, useSearchParams } from "react-router-dom";
import { EmptyState } from "../../../components/index.js";
import { applications } from "./applicationApi.js";
import { useApplication } from "./useApplication.js";
import { DateTime, RequestState, Status } from "./ApplicationState.jsx";
import "./applications.css";

const statuses = { SUBMITTED: "Submitted", UNDER_REVIEW: "Under review", SHORTLISTED: "Shortlisted",
  HIRED: "Hired", REJECTED: "Rejected", WITHDRAWN: "Withdrawn" };

function pageURL(page, status) {
  const params = new URLSearchParams();
  if (page) params.set("page",page);
  if (status) params.set("status",status);
  return "/applicant/applications" + (params.size ? "?" + params : "");
}

function Results({ page, status }) {
  const load = useCallback(signal => applications(page, signal, status), [page, status]);
  const { data, error, reload } = useApplication(load);
  if (!data) return <RequestState label={page ? "Loading page " + (page + 1) : "Loading applications"}
    error={error} retry={reload} />;
  if (!data.items.length) return <EmptyState icon={ClipboardList}
    title={page ? "No applications on this page" : status ? "No applications with this status" : "No applications yet"}
    description={page ? "Your application history may have changed." : "Applications you submit will appear here."}
    action={page ? <Link to={pageURL(0,status)}>Return to the first page</Link> : status ?
      <Link to="/applicant/applications">Show all applications</Link> :
      <Link className="nk-btn nk-btn--primary nk-btn--md" to="/applicant/jobs">Find Jobs</Link>} />;
  return <>
    <ul className="submission-list">
      {data.items.map(row => <li key={row.id}>
        <Link to={row.id} state={{ page: data.page, status }}>
          <div>
            <p>{row.companyDisplayName}</p>
            <h2>{row.title}</h2>
            <p>Submitted <DateTime value={row.submittedAt} /></p>
          </div>
          <Status value={row.status} /><ArrowUpRight size={18} aria-hidden="true" />
        </Link>
      </li>)}
    </ul>
    {data.totalPages > 1 && <nav className="submission-paging" aria-label="Application pages">
      {data.page > 0 ? <Link to={pageURL(data.page - 1,status)}>Previous</Link> : <button disabled>Previous</button>}
      <span aria-current="page">Page {data.page + 1} of {data.totalPages}</span>
      {data.page + 1 < data.totalPages && data.page < 1000 ?
        <Link to={pageURL(data.page + 1,status)}>Next</Link> : <button disabled>Next</button>}
    </nav>}
  </>;
}

export function ApplicationsPage() {
  const [params,setParams] = useSearchParams();
  const status = Object.hasOwn(statuses,params.get("status")) ? params.get("status") : "";
  const raw = params.get("page");
  const page = /^\d+$/.test(raw) && Number(raw) <= 1000 ? Number(raw) : 0;
  return <div className="submission-page">
    <header><h1>My Applications</h1><p>Review your submissions and track their status.</p></header>
    <label>Application status <select value={status} onChange={event =>
      setParams(event.target.value ? { status:event.target.value } : {})}>
      <option value="">All statuses</option>
      {Object.entries(statuses).map(([value,label]) => <option value={value} key={value}>{label}</option>)}
    </select></label>
    <Results key={page + "/" + status} page={page} status={status} />
  </div>;
}
