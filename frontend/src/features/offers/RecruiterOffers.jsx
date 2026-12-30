import { useCallback, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Alert, Button, Modal } from "../../components/index.js";
import { decide, issue, offerPath, recruiterHistory } from "./api.js";
import { OfferDetail } from "./OfferDetail.jsx";
import { OfferForm } from "./OfferForm.jsx";
import { OfferList, OfferRows, OfferState } from "./OfferViews.jsx";
import { issueReasons } from "./model.js";
import { useOfferAction, useOffers } from "./useOffers.js";

function RecruiterActions({ item, setEditing, success, refresh, denied }) {
  const [action, setAction] = useState(null);
  const write = useOfferAction({ success: next => success(next,"Offer withdrawn."), refresh, denied });
  function close() {
    setAction(null);
    setEditing(false);
    write.clear();
  }
  function open(next) {
    setAction(next);
    setEditing(true);
    write.clear();
  }
  const allowed = item.allowedActions;
  const chosen = allowed.includes(action?.toUpperCase()) && action;
  return <>
    <div className="offer-actions">
      {allowed.includes("REPLACE") && <Button onClick={() => open("replace")}>Replace offer</Button>}
      {allowed.includes("WITHDRAW") && <Button variant="secondary" onClick={() => open("withdraw")}>Withdraw offer</Button>}
    </div>
    {chosen === "replace" && <OfferForm replace pending={write.pending} error={write.error} close={close}
      clear={write.clear} submit={fields => write.submit(signal => decide("recruiter",item,chosen,fields,signal))} />}
    {chosen === "withdraw" && <Modal isOpen title="Withdraw offer?" busy={write.pending}
      onClose={() => { if (!write.pending) close(); }} footer={<>
        <Button variant="secondary" onClick={close} disabled={write.pending}>Keep offer</Button>
        <Button variant="danger" isLoading={write.pending}
          onClick={() => write.submit(signal => decide("recruiter",item,chosen,{},signal))}>Confirm withdrawal</Button>
      </>}>
      <p>The applicant can no longer respond to this offer. The application remains shortlisted.</p>
      {write.error && <Alert variant="danger">{write.error}</Alert>}
    </Modal>}
  </>;
}

export function RecruiterOffers() { return <OfferList role="recruiter" />; }
export function RecruiterOfferDetail() { return <OfferDetail role="recruiter" actions={RecruiterActions} />; }

function History({ parent, page, move, disabled, editing, setEditing }) {
  const navigate = useNavigate();
  const [notice,setNotice] = useState("");
  const [denial,setDenial] = useState(null);
  const load = useCallback(signal => recruiterHistory(parent,page,signal),[parent,page]);
  const query = useOffers(load,editing || disabled);
  const write = useOfferAction({
    success: result => navigate(offerPath("recruiter",result.summary.id)),
    refresh: message => { setEditing(false); setNotice(message); query.reload(); },
    denied: error => { setEditing(false); setDenial(error); },
  });
  const data = query.data;
  return <>
    {notice && <Alert variant="info">{notice}</Alert>}
    {denial || !data ? <OfferState query={denial ? { error:denial } : query} label="Loading offer history" /> : <>
      {data.canIssue ? <div><Button disabled={disabled} onClick={() => { write.clear(); setEditing(true); }}>Create offer</Button></div>
        : <p>{issueReasons[data.reason] ?? "An offer can’t be created for this application."}</p>}
      <OfferRows page={data.offers} role="recruiter" move={move} empty={<p>No offers for this application yet.</p>} />
      {editing && data.canIssue && <OfferForm defaultDeadline={data.defaultDeadline} latestDeadline={data.latestDeadline}
        pending={write.pending} error={write.error} clear={write.clear} close={() => setEditing(false)}
        submit={fields => write.submit(signal => issue(parent,data.applicationRevision,fields,signal))} />}
    </>}
  </>;
}

export function RecruiterOfferHistory({ jobId, applicationId, disabled, editing, setEditing }) {
  const [page, setPage] = useState(0);
  const [parent] = useState({ jobId, applicationId });
  return <section className="workspace-card offer-section"><h2>Offers</h2>
    <History key={page} parent={parent} page={page} move={setPage} disabled={disabled} editing={editing} setEditing={setEditing} />
  </section>;
}
