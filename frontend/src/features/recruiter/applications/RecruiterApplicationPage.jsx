import { RecruiterOfferHistory } from "../../offers/RecruiterOffers.jsx";
import { RoundsPanel } from "../../interviews/RoundsPanel.jsx";
import { useCallback, useEffect, useRef, useState } from "react";
import { Link, useLocation, useParams } from "react-router-dom";
import { ArrowLeft, Download, UserRound } from "lucide-react";
import { Alert, Button, Modal } from "../../../components/index.js";
import { useAuth } from "../../../app/useAuth.js";
import { DateTime, RequestState, Status, Timeline } from "../../applicant/applications/ApplicationState.jsx";
import { ListingSnapshot, ProfileSnapshot } from "../../applicant/applications/Snapshots.jsx";
import { FileSummary } from "../../applicant/applications/ResumeChoice.jsx";
import { useAction, useApplication } from "../../applicant/applications/useApplication.js";
import { applicationListPath, changeApplicationStatus, downloadApplication, getApplication } from "./recruiterApplicationApi.js";
import "../../applicant/applications/applications.css";
import "./recruiterApplications.css";
import "../../workspace.css";

const decisions = {
  UNDER_REVIEW: ["Start review", "Move this application to Under review?"],
  SHORTLISTED: ["Shortlist", "Add this application to the shortlist?"],
  REJECTED: ["Reject", "Rejection is final. The applicant will see this status."],
};
const transitions = {
  SUBMITTED: ["UNDER_REVIEW", "REJECTED"],
  UNDER_REVIEW: ["SHORTLISTED", "REJECTED"],
  SHORTLISTED: ["REJECTED"],
};

function SubmittedResume({ detail, refresh }) {
  const { pending, run } = useAction();
  const [error, setError] = useState(null);
  const attachment = detail.attachment;
  return <section className="review-panel">
    <h2>Submitted resume</h2>
    {attachment?.state !== "AVAILABLE" ? <p>The submitted resume is no longer available.</p> : <>
      <FileSummary file={attachment} />
      <Button variant="secondary" isLoading={pending} aria-label="Download submitted resume" onClick={() => {
        setError(null);
        run(signal => downloadApplication(detail.jobId, detail.id, attachment, signal), () => {}, failure => {
          if (failure.status === 404) refresh("The submitted resume is unavailable. Access may have expired.");
          else setError(failure);
        });
      }}><Download size={16} aria-hidden="true" /> Download submitted resume</Button>
      {error && ([401, 403].includes(error.status) ? <RequestState error={error} /> :
        <Alert variant="danger">Couldn’t verify or download this file. Try again later.</Alert>)}
    </>}
  </section>;
}

function ReviewActions({ calendarBusy, detail, onUpdate, refresh }) {
  const { pending, run } = useAction();
  const [decision, setDecision] = useState(null);
  const allowed = transitions[detail.status] ?? [];
  function cancel() {
    if (!pending) setDecision(null);
  }
  function confirm() {
    run(signal => changeApplicationStatus(detail.jobId, detail, decision, signal), updated => {
      setDecision(null);
      onUpdate(updated);
    }, error => {
      setDecision(null);
      refresh(error.status === 409 ? "The application changed. Review its latest status before confirming a new decision."
        : [401, 403, 404].includes(error.status) ? "This decision could not be saved. Checking current access."
        : "We couldn’t confirm the decision. Check the refreshed status before trying again.");
    });
  }
  return <section className="review-panel workspace-accent">
    <h2>Review decision</h2>
    {allowed.length ? <div className="review-actions">
      {allowed.map(status => <Button key={status} variant={status === "REJECTED" ? "secondary" : "primary"}
        disabled={pending || calendarBusy} onClick={() => setDecision(status)}>{decisions[status][0]}</Button>)}
    </div> : <p>{["WITHDRAWN", "REJECTED", "HIRED"].includes(detail.status)
      ? "This application is final. Its status can no longer be changed."
      : "Review actions are unavailable for this status."}</p>}
    <Modal title={decision ? decisions[decision][0] + " application?" : ""} isOpen={Boolean(decision)}
      onClose={cancel} busy={pending}
      footer={<>
        <Button variant="secondary" disabled={pending} onClick={cancel}>Cancel</Button>
        <Button variant={decision === "REJECTED" ? "danger" : "primary"} isLoading={pending}
          aria-label="Confirm decision" onClick={confirm}>Confirm decision</Button>
      </>}>
      {decision === "REJECTED" && <Alert variant="warning">Rejecting this application cancels any open interview and withdraws any pending offer.</Alert>}
      {decision && <p>{decisions[decision][1]}</p>}
      {pending && <p role="status">Saving decision…</p>}
    </Modal>
  </section>;
}

function ReceivedApplication({ jobId, id, search }) {
  const load = useCallback(signal => getApplication(jobId, id, signal), [jobId, id]);
  const { data, error, reload } = useApplication(load);
  const [replacement, setReplacement] = useState(null);
  const [notice, setNotice] = useState(null);
  const title = useRef(null);
  const detail = replacement ?? data;
  const [scheduling, setScheduling] = useState(false);
  const [offerEditing, setOfferEditing] = useState(false);

  useEffect(() => {
    if (notice) title.current?.focus({ preventScroll: true });
  }, [notice]);

  function refresh(message) {
    setNotice({ message, variant: "info" });
    setReplacement(null);
    reload();
  }

  return <article className="submission-page recruiter-applications workflow-workspace">
    <Link className="review-back workspace-back" to={applicationListPath(jobId) + search}>
      <ArrowLeft size={16} aria-hidden="true" /> Received applications
    </Link>
    <header className="workspace-hero">
      <span className="workspace-emblem"><UserRound size={22} aria-hidden="true" /></span>
      <div>
        <h1 ref={title} tabIndex={-1}>{detail?.applicantSnapshot?.fullName || "Application details"}</h1>
        {detail && <>
          <p>{[detail.jobSnapshot?.title, detail.jobSnapshot?.companyDisplayName].filter(Boolean).join(" · ")}</p>
          <div className="review-meta">
            <Status value={detail.status} />
            <span>Submitted <DateTime value={detail.submittedAt} /></span>
            {detail.updatedAt && <span>Updated <DateTime value={detail.updatedAt} /></span>}
          </div>
        </>}
      </div>
    </header>
    {notice && <Alert variant={notice.variant} onClose={() => setNotice(null)}>{notice.message}</Alert>}
    {!detail ? <RequestState label="Loading application" error={error} retry={reload}
      missing={<Alert variant="warning">This application is unavailable or its history has expired.</Alert>} /> :
      <div className="review-detail workspace-split">
        <div className="review-column">
          <section className="review-panel"><h2>Submitted profile</h2>
            <ProfileSnapshot profile={detail.applicantSnapshot} />
          </section>
          <section className="review-panel"><h2>Job at submission</h2>
            {detail.jobSnapshot ? <ListingSnapshot job={detail.jobSnapshot} /> : <p>Listing details unavailable.</p>}
          </section>
        </div>
        <aside className="review-column" aria-label="Review and application activity">
          <ReviewActions calendarBusy={scheduling || offerEditing} detail={detail} refresh={refresh} onUpdate={updated => {
            setReplacement(updated);
            setNotice({ message: "Application status updated.", variant: "success" });
          }} />
          {["SHORTLISTED","REJECTED","WITHDRAWN","HIRED"].includes(detail.status) &&
            <RoundsPanel key={detail.revision} role="recruiter" detail={detail} locked={scheduling} setLocked={setScheduling} />}
          {["SHORTLISTED","REJECTED","WITHDRAWN","HIRED"].includes(detail.status) &&
            <RecruiterOfferHistory key={detail.revision} jobId={detail.jobId} applicationId={detail.id}
              disabled={scheduling} editing={offerEditing} setEditing={setOfferEditing} />}
          <SubmittedResume key={detail.revision} detail={detail} refresh={refresh} />
          <Timeline events={detail.history} />
        </aside>
      </div>}
  </article>;
}

export function RecruiterApplicationPage() {
  const { user } = useAuth();
  const { jobId, applicationId } = useParams();
  const { search } = useLocation();
  return <ReceivedApplication key={[user.userId, jobId, applicationId].join("/")} jobId={jobId}
    id={applicationId} search={search} />;
}
