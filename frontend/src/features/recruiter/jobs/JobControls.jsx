import { useEffect, useRef } from "react";
import { Link, useLocation } from "react-router-dom";
import { Alert, Button, Modal, Spinner } from "../../../components/index.js";
import { jobsPath } from "./jobApi.js";
import { useElapsedDeadline } from "./useJobs.js";
import { statuses } from "./jobModel.js";

export function JobStatus({ job }) {
  const elapsed = useElapsedDeadline(job);
  return <span className="job-state">
    <span className={"job-status job-status--" + job.status}>{statuses[job.status]}</span>
    {elapsed && <small>Deadline passed</small>}
  </span>;
}

export function JobDate({ value, fallback = "—", time = false }) {
  if (!value) return fallback;
  return <time dateTime={value}>{new Date(value).toLocaleString(undefined, {
    dateStyle: "medium", timeStyle: time ? "short" : undefined,
  })}</time>;
}

export function JobFeedback({ error, reload, children }) {
  const message = useRef(null);
  useEffect(() => {
    if (error) message.current?.focus();
  }, [error]);
  if (!error) return null;
  return <div ref={message} tabIndex={-1}>
    <Alert variant="danger">
      {error.message}
      {children}
      {reload && <Button variant="secondary" size="sm" onClick={reload}>
        {error.status === 409 ? "Reload latest" : "Retry"}
      </Button>}
    </Alert>
  </div>;
}

export function JobLoading({ error, reload }) {
  return error
    ? <JobFeedback error={error} reload={reload} />
    : <Spinner label="Loading jobs" />;
}

export function JobActions({ job, onAction, disabled }) {
  const { search } = useLocation();
  const url = jobsPath + "/" + job.id;
  return <div className="job-actions">
    {job.status === "DRAFT" ? <>
      <Link to={url + "/edit" + search}>Edit</Link>
      <Button size="sm" variant="secondary" disabled={disabled} onClick={() => onAction("publish", job)}>Publish</Button>
      <Button size="sm" variant="ghost" disabled={disabled} className="job-delete" onClick={() => onAction("delete", job)}>Delete</Button>
    </> : <>
      <Link to={url + search}>View</Link>
      {job.status === "PUBLISHED" && <>
        <Link to={url + "/edit" + search}>Edit</Link>
        <Button size="sm" variant="secondary" disabled={disabled} onClick={() => onAction("close", job)}>Close</Button>
      </>}
    </>}
  </div>;
}

const confirmations = {
  publish: ["Publish job", "This job will be publicly discoverable when eligible."],
  close: ["Close job", "Closing removes this listing from public discovery and prevents future applications. It cannot be reopened."],
  delete: ["Delete draft", "This permanently deletes the draft and all its details. This cannot be undone."],
};

export function JobConfirmation({ action, title, saving, busy, cancel, confirm }) {
  if (!action) return null;
  const [label, explanation] = confirmations[action];
  return <Modal isOpen title={label + "?"} onClose={busy ? undefined : cancel} busy={busy}
    footer={<>
      <Button variant="secondary" disabled={busy} onClick={cancel}>Cancel</Button>
      <Button variant={action === "publish" ? "primary" : "danger"} isLoading={busy} onClick={confirm}>{label}</Button>
    </>}>
    <strong className="job-confirm-title">{title}</strong>
    {saving && <p>Your changes will be saved as a draft before publishing.</p>}
    <p>{explanation}</p>
  </Modal>;
}
