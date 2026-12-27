import { useEffect, useRef, useState } from "react";
import { Link, useBlocker, useLocation, useNavigate } from "react-router-dom";
import { Alert, Button } from "../../../components/index.js";
import { JobConfirmation, JobFeedback, JobStatus } from "./JobControls.jsx";
import { JobFields } from "./JobFields.jsx";
import { changeStatus, jobsPath, saveJob } from "./jobApi.js";
import { editorValues, prepareJob } from "./jobModel.js";
import { useJobMutation } from "./useJobs.js";

function useUnsavedChanges(dirty, busy) {
  const leaving = useRef(false);
  useBlocker(({ currentLocation, nextLocation }) =>
    !leaving.current && currentLocation.pathname !== nextLocation.pathname && nextLocation.pathname !== "/login"
    && (busy || (dirty && !window.confirm("Discard your unsaved job changes?"))));
  useEffect(() => {
    if (!dirty && !busy) return;
    function warn(event) {
      event.preventDefault();
      event.returnValue = true;
    }
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [dirty, busy]);
  return leaving;
}

function serverFields(error) {
  const errors = {};
  for (const [field, message] of Object.entries(error?.fieldErrors ?? {})) {
    const key = field.startsWith("requiredSkills") ? "skill" : field.replace(/^salary\./, "");
    errors[key] = message;
  }
  return errors;
}

export function JobEditor({ initial, reload }) {
  const { search, state } = useLocation();
  const navigate = useNavigate();
  const [job, setJob] = useState(initial);
  const [values, setValues] = useState(() => editorValues(initial));
  const [errors, setErrors] = useState({});
  const [notice, setNotice] = useState(state?.notice);
  const [pending, setPending] = useState(null);
  const { busy, error, run, setError } = useJobMutation();
  const dirty = JSON.stringify(values) !== JSON.stringify(editorValues(job));
  const leaving = useUnsavedChanges(dirty, busy);
  const draft = !job || job.status === "DRAFT";
  const conflict = error?.status === 409;
  const list = jobsPath + search;

  function edit(change) {
    setNotice(null);
    if (!conflict) setError(null);
    setValues(current => ({ ...current, ...change }));
    setErrors(current => {
      const next = { ...current };
      for (const key of Object.keys(change)) delete next[key];
      return next;
    });
  }

  function submit(publish) {
    if (busy || conflict || pending) return;
    setNotice(null);
    setError(null);
    const { fields, errors } = prepareJob(values, job, publish);
    setErrors(errors);
    if (Object.keys(errors).length) {
      requestAnimationFrame(() => document.querySelector(".job-editor [aria-invalid=true]")?.focus());
      return;
    }
    if (publish) setPending(fields);
    else write(fields, false);
  }

  function write(fields, publish) {
    run(async () => {
      let saved = job;
      try {
        if (dirty || !job) {
          saved = await saveJob(job, fields);
          setJob(saved);
          setValues(editorValues(saved));
        }
        if (publish) {
          try {
            await changeStatus(saved, "publish");
          } catch (cause) {
            if (saved !== job) setNotice("Draft saved. Check the listing before trying to publish again.");
            throw cause;
          }
          leaving.current = true;
          navigate(list, { replace: true, state: { notice: "Job published." } });
        } else if (!job) {
          leaving.current = true;
          navigate(jobsPath + "/" + saved.id + "/edit" + search, { replace: true, state: { notice: "Draft saved." } });
        } else {
          setNotice(draft ? "Draft saved." : "Changes saved.");
        }
      } finally {
        setPending(null);
      }
    });
  }

  function refresh() {
    if (dirty && !window.confirm("Reload the latest job and discard unsaved changes?")) return;
    if (!initial && job) {
      leaving.current = true;
      navigate(jobsPath + "/" + job.id + "/edit" + search, { replace: true });
    } else reload();
  }

  const issues = { ...serverFields(error), ...errors };
  return <>
    <header className="jobs-heading">
      <div>
        <h1>{job ? "Edit job" : "Create job"}</h1>
        <p>{draft ? "Save a draft at any time. Complete the listing before publishing." : "Update the information candidates see."}</p>
      </div>
      {job && <JobStatus job={job} />}
    </header>
    <form className="job-editor" noValidate onSubmit={event => { event.preventDefault(); submit(false); }}>
      {notice && <Alert variant="success" onClose={() => setNotice(null)}>{notice}</Alert>}
      <JobFeedback error={error} reload={conflict ? refresh : undefined}>
        {conflict && dirty && <p>Reloading will discard your unsaved changes.</p>}
        {error?.fieldErrors && Object.values(error.fieldErrors).join(" ")}
      </JobFeedback>
      {!!Object.keys(errors).length && <Alert variant="danger">
        Check the highlighted fields before {draft ? "saving or publishing" : "saving changes"}.
      </Alert>}
      <fieldset disabled={busy}>
        <JobFields job={job} values={values} errors={issues} edit={edit} setErrors={setErrors} />
      </fieldset>
      <footer className="job-save">
        <Link to={list}>Cancel</Link>
        <span role="status">{busy ? "Saving…" : dirty ? "Unsaved changes" : ""}</span>
        <Button type="submit" variant={draft ? "secondary" : "primary"} disabled={busy || conflict || (!!job && !dirty)}>
          {draft ? "Save draft" : "Save changes"}
        </Button>
        {draft && <Button onClick={() => submit(true)} disabled={busy || conflict}>Publish</Button>}
      </footer>
    </form>
    <JobConfirmation action={pending && "publish"} title={pending?.title} saving={dirty}
      busy={busy} cancel={() => setPending(null)} confirm={() => write(pending, true)} />
  </>;
}
