import { ApplicantOfferHistory } from "../../offers/ApplicantOffers.jsx";
import { RoundsPanel } from "../../interviews/RoundsPanel.jsx";
import { useAuth } from "../../../app/useAuth.js";
import { useCallback, useEffect, useState } from "react";
import { Link, useLocation, useParams, useNavigate } from "react-router-dom";
import { ArrowLeft, Download, FileText } from "lucide-react";
import { Alert, Button } from "../../../components/index.js";
import { application, downloadAttachment } from "./applicationApi.js";
import { useApplication, useAction } from "./useApplication.js";
import { DateTime, RequestState, Status, Timeline } from "./ApplicationState.jsx";
import { ListingSnapshot, ProfileSnapshot } from "./Snapshots.jsx";
import { FileSummary } from "./ResumeChoice.jsx";
import { Withdrawal } from "./Withdrawal.jsx";
import "./applications.css";
import "../../workspace.css";

function PrivateResume({ detail, refresh }) {
  const { pending, run } = useAction();
  const [error, setError] = useState(null);
  const file = detail.attachment;
  if (file?.state !== "AVAILABLE") return <p>The submitted resume is no longer available.</p>;
  function download() {
    setError(null);
    run(signal => downloadAttachment(detail.id, file, signal), () => {}, failure => {
      if (failure.status === 404) refresh("The submitted resume is unavailable. Access may have expired.");
      else setError(failure);
    });
  }
  return <>
    <FileSummary file={file} />
    <Button variant="secondary" onClick={download} isLoading={pending}>
      <Download size={16} aria-hidden="true" /> Download submitted resume
    </Button>
    {error && ([401, 403].includes(error.status) ? <RequestState error={error} /> :
      <Alert variant="danger">Couldn’t verify or download this file. Try again later.</Alert>)}
  </>;
}

function Detail({ id, submitted, page, status }) {
  const load = useCallback(signal => application(id, signal), [id]);
  const { data, error, reload } = useApplication(load);
  const [replacement, setReplacement] = useState(null);
  const [notice, setNotice] = useState(submitted ? "Application submitted successfully." : "");
  const detail = replacement ?? data;
  function refresh(text) {
    setNotice(text);
    setReplacement(null);
    reload();
  }
  const listParams = new URLSearchParams();
  if (page) listParams.set("page",page);
  if (status) listParams.set("status",status);
  return <>
    <Link className="workspace-back" to={"/applicant/applications" + (listParams.size ? "?" + listParams : "")}><ArrowLeft size={16} aria-hidden="true" /> My Applications</Link>
    {notice && <Alert variant={submitted || detail?.status === "WITHDRAWN" ? "success" : "info"}
      onClose={() => setNotice("")}>{notice}</Alert>}
    {!detail ? <RequestState label="Loading application" error={error} retry={reload}
      missing={<Alert variant="warning">This application is unavailable or its history has expired.</Alert>} /> :
      <>
        <header className="workspace-hero">
          <span className="workspace-emblem"><FileText size={22} aria-hidden="true" /></span>
          <div>
            <p>{detail.jobSnapshot?.companyDisplayName}</p>
            <h1>{detail.jobSnapshot?.title || "Application details"}</h1>
            <div className="submission-actions">
              <Status value={detail.status} /><p>Submitted <DateTime value={detail.submittedAt} /></p>
            </div>
          </div>
        </header>
        <div className="submission-layout workspace-split">
          <div className="workspace-stack">
            <section className="workspace-card"><h2>Job at submission</h2>
              {detail.jobSnapshot ? <ListingSnapshot job={detail.jobSnapshot} /> : <p>Listing details unavailable.</p>}
            </section>
            <section className="workspace-card"><h2>Submitted profile</h2><ProfileSnapshot profile={detail.applicantSnapshot} /></section>
          </div>
          <aside className="workspace-stack" aria-label="Application activity">
            {["SHORTLISTED","WITHDRAWN","REJECTED","HIRED"].includes(detail.status) &&
              <RoundsPanel key={detail.revision} role="applicant" detail={detail} />}
            {["SHORTLISTED","WITHDRAWN","REJECTED","HIRED"].includes(detail.status) &&
              <ApplicantOfferHistory key={detail.revision} id={detail.id} />}
            <Timeline events={detail.history} />
            <section className="workspace-card">
              <h2>Submitted resume</h2>
              <PrivateResume detail={detail} refresh={refresh} />
            </section>
            <Withdrawal detail={detail} refresh={refresh} updated={result => {
              setReplacement(result);
              setNotice("Application withdrawn.");
            }} />
          </aside>
        </div>
      </>}
  </>;
}

export function ApplicationPage() {
  const { applicationId } = useParams();
  const { user } = useAuth();
  const { state, pathname } = useLocation();
  const navigate = useNavigate();
  const submitted = state?.submitted === applicationId;
  useEffect(() => {
    if (submitted) navigate(pathname, { replace: true, state: null });
  }, [navigate, pathname, submitted]);
  return <div className="submission-page workflow-workspace workspace-receipt">
    <Detail key={[user.userId, applicationId].join("/")} id={applicationId} submitted={submitted}
      page={Number.isInteger(state?.page) ? state.page : 0} status={state?.status} />
  </div>;
}
