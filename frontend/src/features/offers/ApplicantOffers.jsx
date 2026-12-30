import { useCallback, useState } from "react";
import { Link } from "react-router-dom";
import { Alert, Button, Modal } from "../../components/index.js";
import { application } from "../applicant/applications/applicationApi.js";
import { useApplication } from "../applicant/applications/useApplication.js";
import { Status } from "../applicant/applications/ApplicationState.jsx";
import { applicantHistory, decide } from "./api.js";
import { OfferDetail } from "./OfferDetail.jsx";
import { OfferList, OfferRows, OfferState } from "./OfferViews.jsx";
import { useOfferAction, useOffers } from "./useOffers.js";

function ApplicantActions({ item, setEditing, success, refresh, denied }) {
  const [action,setAction] = useState(null);
  const write = useOfferAction({ success: result => success(result,action === "accept"
    ? "Offer accepted. Your application is now Hired." : "Offer declined."), refresh, denied });
  function open(verb) {
    write.clear();
    setAction(verb);
    setEditing(true);
  }
  function close() {
    if (write.pending) return;
    write.clear();
    setAction(null);
    setEditing(false);
  }
  const allowed = item.allowedActions;
  const active = action && allowed.includes(action.toUpperCase());
  return <>
    {allowed.length > 0 && <div className="offer-actions">
      {allowed.includes("ACCEPT") && <Button disabled={Boolean(active)} onClick={() => open("accept")}>Accept offer</Button>}
      {allowed.includes("DECLINE") && <Button disabled={Boolean(active)} variant="secondary" onClick={() => open("decline")}>Decline offer</Button>}
    </div>}
    {active && <Modal isOpen title={action === "accept" ? "Accept offer?" : "Decline offer?"}
      onClose={close} busy={write.pending} footer={<>
        <Button disabled={write.pending} variant="secondary" onClick={close}>Cancel</Button>
        <Button variant={action === "decline" ? "danger" : "primary"} isLoading={write.pending}
          onClick={() => write.submit(signal => decide("applicant",item,action,{},signal))}>
          {action === "accept" ? "Confirm acceptance" : "Confirm decline"}
        </Button>
      </>}>
      <p>{action === "accept" ? "Accepting this offer changes your application status to Hired. This decision is final."
        : "Declining ends this offer. Your application stays shortlisted."}</p>
      {write.error && <Alert variant="danger">{write.error}</Alert>}
    </Modal>}
  </>;
}

function ApplicationReceipt({ id }) {
  const load = useCallback(signal => application(id,signal),[id]);
  const query = useApplication(load);
  return query.data ? <p role="status">Application status <Status value={query.data.status} /></p>
    : <OfferState query={query} label="Refreshing application" />;
}

const refreshApplication = id => <ApplicationReceipt key={id} id={id} />;
export function ApplicantOffers() { return <OfferList role="applicant" />; }
export function ApplicantOfferDetail() {
  return <OfferDetail role="applicant" actions={ApplicantActions} refreshApplication={refreshApplication} />;
}

function History({ id, page, move }) {
  const load = useCallback(signal => applicantHistory(id,page,signal),[id,page]);
  const query = useOffers(load);
  if (!query.data) return <OfferState query={query} label="Loading offer history" />;
  return <OfferRows page={query.data} role="applicant" move={move} empty={<p>No offers for this application yet.</p>} />;
}

export function ApplicantOfferHistory({ id }) {
  const [page, move] = useState(0);
  return <section className="workspace-card offer-section"><h2>Offers</h2>
    <History key={id + "/" + page} id={id} page={page} move={move} />
    <Link to="/applicant/offers">View all offers</Link>
  </section>;
}
