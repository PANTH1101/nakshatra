import { useCallback, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ArrowLeft, FileCheck2 } from "lucide-react";
import { Alert } from "../../components/index.js";
import { useAuth } from "../../app/useAuth.js";
import { applicationPath, getOffer, offerPath } from "./api.js";
import { Deadline, OfferBadge, OfferState, Terms } from "./OfferViews.jsx";
import { useOffers } from "./useOffers.js";

const reasons = { RECRUITER: "Withdrawn by the recruiter.", REPLACED: "Replaced by another offer.",
  APPLICATION_ENDED: "Withdrawn when the application ended.", LISTING_CLOSED: "Withdrawn when the listing closed." };

function Detail({ role, id, actions, refreshApplication }) {
  const navigate = useNavigate();
  const Actions = actions;
  const [editing,setEditing] = useState(false);
  const [notice,setNotice] = useState("");
  const [denial,setDenial] = useState(null);
  const [hiredApplication,setHiredApplication] = useState(null);
  const load = useCallback(signal => getOffer(role,id,signal),[role,id]);
  const query = useOffers(load,editing);
  const item = query.data;
  function refresh(message) {
    setEditing(false);
    setNotice(message);
    query.reload();
  }
  function success(result, message) {
    if (result.summary.id !== id) {
      navigate(offerPath(role,result.summary.id), { replace: true });
      return;
    }
    if (refreshApplication && result.applicationStatus === "HIRED") setHiredApplication(result.summary.applicationId);
    refresh(message);
  }
  return <section className="offers-workspace workflow-workspace">
    <Link className="workspace-back" to={offerPath(role)}><ArrowLeft size={16} aria-hidden="true" /> Offers</Link>
    {notice && <Alert variant="info">{notice}</Alert>}
    {hiredApplication && refreshApplication(hiredApplication)}
    {denial || !item ? <OfferState query={denial ? { error:denial } : query} /> : <>
      <header className="workspace-hero"><span className="workspace-emblem"><FileCheck2 size={22} aria-hidden="true" /></span>
        <div><p>{item.summary.company}</p><h1>{item.summary.title || "Job offer"}</h1>
          <OfferBadge status={item.summary.status} /></div>
      </header>
      <div className="offer-columns">
        <section className="workspace-card offer-section"><h2>Offer terms</h2><Terms terms={item.terms} /></section>
        <aside className="workspace-card offer-section">
          <h2>Response</h2>
          <p>Deadline <Deadline value={item.summary.expiresAt} /></p>
          {item.resolvedAt && <p>Resolved <Deadline value={item.resolvedAt} /></p>}
          {reasons[item.reason] && <p>{reasons[item.reason]}</p>}
          <Actions item={item} setEditing={setEditing} success={success} refresh={refresh}
            denied={error => { setEditing(false); setDenial(error); }} />
          <Link to={applicationPath(role,item.summary)}>View application</Link>
        </aside>
      </div>
    </>}
  </section>;
}

export function OfferDetail(props) {
  const { offerId } = useParams();
  const { user } = useAuth();
  return <Detail key={[user.userId,props.role,offerId].join("/")} id={offerId} {...props} />;
}
