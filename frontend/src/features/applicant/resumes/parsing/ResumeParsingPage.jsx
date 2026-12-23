import { useEffect, useRef, useState } from "react";
import { Link, Navigate, useLocation, useNavigate, useParams } from "react-router-dom";
import { ArrowLeft, Sparkles } from "lucide-react";
import { useAuth } from "../../../../app/useAuth.js";
import { Alert, Button, Modal } from "../../../../components/index.js";
import { getProfile } from "../../profile/profileApi.js";
import { getResume } from "../resumeApi.js";
import { confirmParse, discardParse, getDisclosure, getParse, startParse } from "./parsingApi.js";
import { canExtract, extractionUrl, failureMessage, isActive, rememberJob, requestMessage } from "./parsingModel.js";
import { ReviewDraft } from "./ReviewDraft.jsx";
import { useParsingJob } from "./useParsingJob.js";
import "../ResumePage.css";
import "../../profile/ProfilePage.css";
import "./ResumeParsingPage.css";

const library = "/applicant/resumes";

function useLifetime() {
  const lifetime = useRef(null);
  useEffect(() => {
    const controller = new AbortController();
    lifetime.current = controller;
    return () => controller.abort();
  }, []);
  return lifetime;
}

function Consent({ source, userId, fromAutofill }) {
  const { resumeId, versionId } = source;
  const navigate = useNavigate();
  const lifetime = useLifetime();
  const pending = useRef(false);
  const [disclosure, setDisclosure] = useState(null);
  const [checked, setChecked] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [disabled, setDisabled] = useState(false);
  const [cycle, setCycle] = useState(0);

  useEffect(() => {
    const { signal } = lifetime.current;
    getDisclosure({ resumeId, versionId }, signal).then((result) => {
      if (!signal.aborted) setDisclosure(result);
    }, (problem) => {
      if (!signal.aborted) setError(requestMessage(problem));
    });
  }, [resumeId, versionId, cycle, lifetime]);

  function reloadDisclosure() {
    setDisclosure(null);
    setChecked(false);
    setError("");
    setCycle((value) => value + 1);
  }

  async function submit(event) {
    event.preventDefault();
    if (!disclosure?.consentVersion || !checked || disabled || pending.current) return;
    pending.current = true;
    setBusy(true);
    setError("");
    const { signal } = lifetime.current;
    try {
      const job = await startParse(source, disclosure.consentVersion, signal);
      if (signal.aborted) return;
      rememberJob(userId, { ...source, parseId: job.id }, job.status);
      navigate(extractionUrl(resumeId, versionId, job.id), {
        replace: true, state: fromAutofill ? { fromProfileAutofill: true } : undefined,
      });
    } catch (problem) {
      if (signal.aborted) return;
      if (problem.response?.status === 400) {
        setNotice("The consent could not be accepted. Review the current disclosure and consent again.");
        reloadDisclosure();
      } else if (problem.response?.status === 409) {
        setDisabled(true);
        setError("AI extraction is currently disabled. Your resume is still available in My Resumes.");
      } else {
        setError(requestMessage(problem));
      }
    } finally {
      pending.current = false;
      if (!signal.aborted) setBusy(false);
    }
  }

  return (
    <form className="parse-panel" onSubmit={submit}>
      <h2>Consent to AI extraction</h2>
      {notice && <Alert variant="warning">{notice}</Alert>}
      {error && <Alert variant="danger">{error}</Alert>}
      {!disclosure && !error && <p role="status">Loading disclosure…</p>}
      {!disclosure && error && <Button variant="secondary" onClick={reloadDisclosure}>Retry disclosure</Button>}
      {disclosure && <>
        <p className="parse-disclosure">{disclosure.text}</p>
        <label className="parse-check">
          <input type="checkbox" checked={checked} disabled={busy || disabled}
            onChange={(event) => setChecked(event.target.checked)} />
          I consent to sending this version’s extracted text to Google Gemini.
        </label>
        <Button type="submit" disabled={!checked || disabled} isLoading={busy}>
          <Sparkles size={16} aria-hidden="true" /> {busy ? "Starting extraction…" : "Start extraction"}
        </Button>
      </>}
    </form>
  );
}

const terminal = {
  EXPIRED: ["Draft expired", "Start a new extraction to review this resume version again."],
  CONFIRMED: ["Profile updated", "Your selected changes are saved."],
  DISCARDED: ["Draft discarded", "The proposed changes were cleared."],
};

function Job({ source, userId, fromAutofill }) {
  const status = useParsingJob(source, userId);
  const { job } = status;
  const ready = job?.status === "READY_FOR_REVIEW";
  const lifetime = useLifetime();
  const pending = useRef(false);
  const [busy, setBusy] = useState(false);
  const [discarding, setDiscarding] = useState(false);
  const [profile, setProfile] = useState(null);
  const [profileError, setProfileError] = useState("");
  const [profileCycle, setProfileCycle] = useState(0);
  const [mutationError, setMutationError] = useState("");
  const [conflict, setConflict] = useState(false);

  useEffect(() => {
    if (!ready) return;
    const load = new AbortController();
    getProfile(load.signal).then((value) => {
      if (!load.signal.aborted) setProfile(value);
    }, (problem) => {
      if (!load.signal.aborted) setProfileError(requestMessage(problem));
    });
    return () => load.abort();
  }, [ready, profileCycle]);

  async function change(task, result, reviewConflict = false) {
    if (pending.current) return;
    const { signal } = lifetime.current;
    pending.current = true;
    setBusy(true);
    setMutationError("");
    try {
      await task(signal);
      if (signal.aborted) return;
      setProfile(null);
      setDiscarding(false);
      status.settle(result);
    } catch (problem) {
      if (signal.aborted) return;
      if ([404, 409].includes(problem.response?.status)) {
        try {
          const latest = await getParse(source, signal);
          if (signal.aborted) return;
          if (Object.hasOwn(terminal, latest.status) || latest.status === "FAILED") {
            setProfile(null);
            setDiscarding(false);
            if (latest.status === "FAILED") status.checkStatus();
            else status.settle(latest.status);
            return;
          }
          if (reviewConflict && problem.response.status === 409) {
            setConflict(true);
            return;
          }
        } catch (lookup) {
          if (signal.aborted) return;
          if (lookup.response?.status === 404) {
            setProfile(null);
            setDiscarding(false);
            status.checkStatus();
          }
        }
      }
      setMutationError(requestMessage(problem));
    } finally {
      pending.current = false;
      if (!signal.aborted) setBusy(false);
    }
  }

  const active = isActive(job?.status);
  const final = job?.status && Object.hasOwn(terminal, job.status) ? terminal[job.status] : null;
  if (fromAutofill && job?.status === "CONFIRMED") {
    return <Navigate to="/applicant/profile" replace state={{ profileImported: true }} />;
  }
  return <>
    {status.error && <Alert variant="danger">
      <p>{status.error}</p><Button variant="secondary" size="sm" onClick={status.checkStatus}>Check status again</Button>
    </Alert>}
    {!job && !status.error && <p role="status">Loading extraction status…</p>}
    {active && <section className="parse-panel" aria-labelledby="parse-progress">
      <h2 id="parse-progress">Extraction status</h2>
      <p role="status">{job.status === "QUEUED" ? "Your resume is queued for extraction." : "Reading your resume and preparing a draft…"}</p>
      <p className="parse-muted">You can return to this job from My Resumes in this tab.</p>
      <Button variant="secondary" disabled={busy} onClick={() => setDiscarding(true)}>Discard extraction</Button>
    </section>}
    {ready && !profile && <>
      {profileError ? <Alert variant="danger"><p>{profileError}</p>
        <Button variant="secondary" onClick={() => { setProfileError(""); setProfileCycle((value) => value + 1); }}>Retry profile</Button>
      </Alert> : <p role="status">Loading your current profile…</p>}
      <Button variant="secondary" disabled={busy} onClick={() => setDiscarding(true)}>Discard draft</Button>
    </>}
    {ready && profile && <ReviewDraft key={source.parseId} job={job} current={profile}
      confirm={(payload) => change((signal) => confirmParse(source, payload, signal), "CONFIRMED", true)}
      discard={() => setDiscarding(true)} busy={busy} conflict={conflict} serverError={discarding ? "" : mutationError} />}
    {job?.status === "FAILED" && <Alert variant="danger" title="Extraction failed">{failureMessage(job.failureCode)}</Alert>}
    {final && <Alert variant={job.status === "CONFIRMED" ? "success" : "info"} title={final[0]}>
      <p>{final[1]}</p>
      {job.status === "CONFIRMED" && <Link to="/applicant/profile">View updated profile</Link>}
    </Alert>}
    {discarding && <Modal isOpen title="Discard this extraction?" busy={busy}
      onClose={() => { if (!pending.current) { setDiscarding(false); setMutationError(""); } }}
      footer={<>
        <Button variant="secondary" disabled={busy} onClick={() => { setDiscarding(false); setMutationError(""); }}>Keep extraction</Button>
        <Button variant="danger" isLoading={busy} onClick={() => change((signal) => discardParse(source, signal), "DISCARDED")}>Discard extraction</Button>
      </>}>
      <p>Any proposed values and edits for this job will be cleared.</p>
      {mutationError && <Alert variant="danger">{mutationError}</Alert>}
    </Modal>}
  </>;
}

function Extraction({ source, userId, fromAutofill }) {
  const { resumeId, versionId, parseId } = source;
  const [detail, setDetail] = useState(null);
  const [error, setError] = useState("");
  const [cycle, setCycle] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    getResume(resumeId, controller.signal).then((response) => {
      if (!controller.signal.aborted) setDetail(response);
    }, (problem) => {
      if (!controller.signal.aborted) setError(requestMessage(problem));
    });
    return () => controller.abort();
  }, [resumeId, cycle]);

  const version = detail?.versions.find((entry) => entry.id === versionId);
  const eligible = canExtract(version) && !detail.resume.deletionPending;
  return <div className="parse-page">
    <Link className="parse-back" to={fromAutofill ? "/applicant/profile" : library}>
      <ArrowLeft size={16} aria-hidden="true" /> {fromAutofill ? "My Profile" : "My Resumes"}
    </Link>
    <header className="parse-heading">
      <h1>{parseId ? "Review resume extraction" : "Extract with AI"}</h1>
      {version && <div className="parse-source">
        <strong>{detail.resume.displayName}</strong>
        <span>Version {version.versionNumber} · {version.originalFilename}</span>
      </div>}
    </header>
    {error && <Alert variant="danger"><p>{error}</p>
      <Button variant="secondary" onClick={() => { setError(""); setCycle((value) => value + 1); }}>Retry resume</Button>
    </Alert>}
    {!detail && !error && <p role="status">Loading resume version…</p>}
    {detail && !eligible && <Alert variant="warning">This resume version is unavailable for AI extraction.</Alert>}
    {eligible && (parseId ? <Job source={source} userId={userId} fromAutofill={fromAutofill} />
      : <Consent source={source} userId={userId} fromAutofill={fromAutofill} />)}
  </div>;
}

export function ResumeParsingPage() {
  const { user } = useAuth();
  const location = useLocation();
  const { resumeId, versionId, parseId } = useParams();
  return <Extraction key={[user.userId, resumeId, versionId, parseId].join(":")}
    source={{ resumeId, versionId, parseId }} userId={user.userId}
    fromAutofill={location.state?.fromProfileAutofill === true} />;
}
