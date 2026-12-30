import { Link } from "react-router-dom";
import { Alert, Button, Spinner } from "../../../components/index.js";

export function RequestState({ error, retry, label, missing }) {
  if (!error) return <p className="submission-loading" role="status"><Spinner label={label} /> {label}…</p>;
  if (error.status === 404 && missing) return missing;
  return <Alert variant="danger">
    {error.status === 401 ? <Link to="/login">Session expired. Sign in again</Link>
      : error.status === 403 ? "Your account cannot access this application workflow."
      : <>Couldn’t load this information. <Button size="sm" variant="secondary" onClick={retry}>Retry</Button></>}
  </Alert>;
}

export function DateTime({ value }) {
  return value && <time dateTime={value}>{new Date(value).toLocaleString(undefined, {
    dateStyle: "medium", timeStyle: "short",
  })}</time>;
}

const labels = {
  SUBMITTED: "Submitted", UNDER_REVIEW: "Under review", SHORTLISTED: "Shortlisted",
  REJECTED: "Rejected", WITHDRAWN: "Withdrawn", HIRED: "Hired",
};

export function Status({ value }) {
  return <span className="submission-status" data-state={value}>{labels[value] ?? "Status unavailable"}</span>;
}

export function Timeline({ events }) {
  return <section>
    <h2>Status history</h2>
    <ol className="submission-history">
      {events.map(event => <li key={event.sequence}>
        <Status value={event.toStatus} /><DateTime value={event.occurredAt} />
      </li>)}
    </ol>
  </section>;
}
