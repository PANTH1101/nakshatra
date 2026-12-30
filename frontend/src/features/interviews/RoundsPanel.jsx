import { useCallback, useMemo, useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { CalendarPlus } from "lucide-react";
import { Button } from "../../components/index.js";
import { RequestState } from "../applicant/applications/ApplicationState.jsx";
import { booking, rounds, invite, interview } from "./api.js";
import { Notice, Loading, Rounds, Interval, Badge } from "./Shared.jsx";
import { useDecision, useInterviews } from "./useInterviews.js";
import { TimeFields } from "./TimeFields.jsx";

function Active({ role, id, state }) {
  const load = useCallback(signal => interview(role,id,signal),[role,id]);
  const query = useInterviews(load);
  return <div className="iv-current">
    {query.data ? <><Badge item={query.data} /><Interval slot={query.data} /></> : <Loading query={query} />}
    <Link className="iv-link" state={state} to={booking(role,id)}>View interview</Link>
  </div>;
}

function History({ role, parent, page, move, setPage, state, context, locked, setLocked, announce }) {
  const navigate = useNavigate();
  const { pending, submit, error, denied } = useDecision(message => {
    announce(message);
    setPage(0);
    setLocked(false);
    refresh();
  }, result => navigate(booking(role, result.id), { state:{ ...state, scheduled:true } }));
  const load = useCallback(signal => rounds(role,parent,page,signal),[role,parent,page]);
  const query = useInterviews(load, pending || locked);
  const { data, reload:refresh } = query;
  if (denied) return <RequestState error={denied} />;
  if (!data) return <Loading query={query} label="Loading interview rounds" />;
  const active = role === "recruiter" ? data.activeInterviewId : null;
  return <>
    {role === "applicant" && data.totalElements === 0 && <p>No interviews for this application yet.</p>}
    {active && <Active role={role} id={active} key={active} state={state} />}
    {data.canSchedule && role === "recruiter" && (locked ?
      <TimeFields pending={pending} error={error} close={() => setLocked(false)}
        submit={fields => submit(signal => invite(parent, data.applicationRevision, fields, signal))} /> :
      <Button onClick={() => setLocked(true)}><CalendarPlus size={18} aria-hidden="true"/> Schedule interview</Button>)}
    {role==="recruiter" && !active && !data.canSchedule && <p>
      {data.reason === "NOT_SHORTLISTED" ? "Shortlist this applicant to schedule an interview." : "Scheduling is unavailable for this application."}
    </p>}
    {!locked && (data.totalElements>0 || page>0) && <div>
      <h3>{role === "applicant" ? "Invitations and history" : "Interview history"}</h3>
      <Rounds page={data} role={role} move={move} state={state} compact />
    </div>}
    {locked && <p className="iv-caption">{context}</p>}
  </>;
}

export function RoundsPanel({ role, detail, locked = false, setLocked }) {
  const [page,setPage] = useState(0);
  const [message,announce] = useState("");
  const location = useLocation();
  const parent = useMemo(() => ({ jobId:detail.jobId, applicationId:detail.id }), [detail.jobId, detail.id]);
  const state = { fromApplication:true, parentSearch:location.search, page:location.state?.page };
  return <section className="iv iv-parent">
    <h2>Interviews</h2>
    <Notice message={message} />
    <History key={page} role={role} parent={parent} page={page} move={setPage} setPage={setPage}
      state={state} context={detail.jobSnapshot?.title} locked={locked} setLocked={setLocked} announce={announce} />
  </section>;
}
