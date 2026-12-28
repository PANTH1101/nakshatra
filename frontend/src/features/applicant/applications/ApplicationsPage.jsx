import { useCallback } from "react";
import { ArrowUpRight, ClipboardList } from "lucide-react";
import { Link, useSearchParams } from "react-router-dom";
import { EmptyState } from "../../../components/index.js";
import { applications } from "./applicationApi.js";
import { useApplication } from "./useApplication.js";
import { DateTime, RequestState, Status } from "./ApplicationState.jsx";
import "./applications.css";

function Results({ page }) {
  const load = useCallback(signal => applications(page, signal), [page]);
  const { data, error, reload } = useApplication(load);
  if (!data) return <RequestState label={page ? "Loading page " + (page + 1) : "Loading applications"}
    error={error} retry={reload} />;
  if (!data.items.length) return <EmptyState icon={ClipboardList}
    title={page ? "No applications on this page" : "No applications yet"}
    description={page ? "Your application history may have changed." : "Applications you submit will appear here."}
    action={page ? <Link to="/applicant/applications">Return to the first page</Link> :
      <Link className="nk-btn nk-btn--primary nk-btn--md" to="/applicant/jobs">Find Jobs</Link>} />;
  return <>
    <ul className="submission-list">
      {data.items.map(row => <li key={row.id}>
        <Link to={row.id} state={{ page: data.page }}>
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
      {data.page > 0 ? <Link to={"?page=" + (data.page - 1)}>Previous</Link> : <button disabled>Previous</button>}
      <span aria-current="page">Page {data.page + 1} of {data.totalPages}</span>
      {data.page + 1 < data.totalPages && data.page < 1000 ?
        <Link to={"?page=" + (data.page + 1)}>Next</Link> : <button disabled>Next</button>}
    </nav>}
  </>;
}

export function ApplicationsPage() {
  const [params] = useSearchParams();
  const raw = params.get("page");
  const page = /^\d+$/.test(raw) && Number(raw) <= 1000 ? Number(raw) : 0;
  return <div className="submission-page">
    <header><h1>My Applications</h1><p>Review your submissions and track their status.</p></header>
    <Results key={page} page={page} />
  </div>;
}
