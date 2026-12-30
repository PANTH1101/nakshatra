import { useCallback, useState } from "react";
import { Link, useLocation, useParams } from "react-router-dom";
import { ArrowLeft, ArrowUpRight, CalendarDays, CircleCheck, FileText } from "lucide-react";
import { useAuth } from "../../app/useAuth.js";
import { Alert, Button, Modal } from "../../components/index.js";
import { RequestState } from "../applicant/applications/ApplicationState.jsx";
import { useInterviews, useDecision } from "./useInterviews.js";
import { parentPath, interview, rounds, decide } from "./api.js";
import { modes, events, decisions, joiningLink } from "./model.js";
import { Interval, Badge, Loading, Notice } from "./Shared.jsx";
import { TimeFields } from "./TimeFields.jsx";
import { stamp } from "./time.js";

function Joining({ item, manager }) {
  const link = joiningLink(item.meetingUrl);
  if (!item.status || !["SCHEDULED","ACCEPTED"].includes(item.status)) return null;
  const channel = item.mode === "ONLINE" ? link : item.mode === "PHONE" ? item.phoneInstructions : item.venue;
  const show = channel && (manager || item.status === "ACCEPTED");
  return <div className="iv-join">
    <h3>{modes[item.mode]} interview</h3>
    {item.mode==="IN_PERSON" && item.location && <p>{item.location}</p>}
    {show ? link ? <a className="iv-link" href={link.href} target="_blank" rel="noopener noreferrer" referrerPolicy="no-referrer">
      Join on {link.hostname} <ArrowUpRight size={17} aria-hidden="true" /></a> : <p>{channel}</p> :
      <p>{item.status==="SCHEDULED" && !manager ? "Joining details are available after acceptance." : "Joining details are unavailable."}</p>}
  </div>;
}

function Activity({ history }) {
  return <section className="iv-log"><h2>Interview history</h2>
    <ol>{history.map(event => <li key={event.sequence}>
      <CircleCheck size={17} aria-hidden="true" />
      <div><strong>{events[event.kind]}</strong>
        <p>{event.actorRole.toLowerCase()} · <time dateTime={event.occurredAt}>{stamp(event.occurredAt)}</time></p>
        {event.slot && <Interval slot={event.slot} />}
      </div>
    </li>)}</ol>
  </section>;
}

function Actions({ item, role, submit, pending, error }) {
  const [choice,setChoice] = useState(null);
  const allowed = item.allowedActions.filter(key => Object.hasOwn(decisions,key));
  const current = allowed.includes(choice) ? decisions[choice] : null;
  function close() {
    if (!pending) setChoice(null);
  }
  if (current && ["RESCHEDULED","RESCHEDULE_REQUESTED"].includes(choice)) {
    return <TimeFields item={item} request={choice==="RESCHEDULE_REQUESTED"} close={close} error={error}
      pending={pending} submit={fields => submit(signal => decide(role,item,current[1],fields,signal))} />;
  }
  if (!allowed.length) return <p>{item.status==="EXPIRED" ? "The invitation expired at the start time."
    : item.status==="ACCEPTED" ? "This time is confirmed. No decision is due." : "No decisions are available."}</p>;
  return <>
    <div className="iv-options">
      {allowed.map(key => <Button key={key} variant={["RESCHEDULED","ACCEPTED","COMPLETED"].includes(key) ? "primary" : "secondary"}
        disabled={pending} onClick={() => setChoice(key)}>{decisions[key][0]}</Button>)}
    </div>
    <Modal title={current ? current[0] + "?" : ""} isOpen={Boolean(current)} onClose={close} busy={pending}
      footer={<>
        <Button variant="secondary" disabled={pending} onClick={close}>Go back</Button>
        <Button isLoading={pending} variant={choice==="CANCELLED" ? "danger" : "primary"} onClick={() =>
          submit(signal => decide(role,item,current[1],current[3] || {},signal))}>Confirm {current?.[0].toLowerCase()}</Button>
      </>}>
      {current && <div className="iv iv-confirm"><strong>{item.title}</strong><Interval slot={item} />
        <p>{choice === "CANCELLED" && role === "applicant"
          ? "This cancels your accepted appointment. Your application will stay submitted. To withdraw it, use your application page."
          : current[2]}</p>
        {error && <Alert variant="danger">{error}</Alert>}
      </div>}
    </Modal>
  </>;
}

function Review({ role, id }) {
  const { state } = useLocation();
  const manager = role === "recruiter";
  const [notice, announce] = useState(state?.scheduled ? "Interview scheduled." : "");
  const [version, bump] = useState(0);
  const load = useCallback(async signal => {
    const result = await interview(role,id,signal);
    if (result.id !== id) throw new Error("Incorrect interview");
    // Keep eligibility fresh, including recovery after a stale or ambiguous write.
    await rounds(role,result,0,signal);
    return result;
  },[role,id]);
  function reload(message) {
    announce(message);
    bump(v => v+1);
    query.reload();
  }
  const decision = useDecision(reload, () => reload("Interview updated."));
  const query = useInterviews(load,decision.pending);
  const item = query.data;
  const back = "/" + role + "/interviews" + (/^\?/.test(state?.agenda) ? state.agenda : "");
  const parent = item && parentPath(role,item) +
    (manager && /^\?/.test(state?.parentSearch) ? state.parentSearch : "");
  const previous = state?.fromApplication && item;
  return <article className="iv">
    <Link className="iv-link" to={previous ? parent : back} state={{ page:state?.page }}>
      <ArrowLeft size={16} aria-hidden="true" /> {previous ? "Back to application" : "Back to interviews"}</Link>
    <Notice message={notice} />
    {decision.denied ? <RequestState error={decision.denied} /> : !item ? <Loading query={query} label="Loading interview" /> :
      <>
        <header className="iv-head">
          <div><p>{item.companyDisplayName} · Round {item.roundNumber}{item.roundLabel && " · " + item.roundLabel}</p>
            <h1>{manager ? item.fullName : item.title}</h1>
            {manager && <p>{item.title}</p>}
          </div>
          <Badge item={item} />
        </header>
        <div className="iv-split">
          <section className="iv-panel">
            <h2><CalendarDays size={21} aria-hidden="true" /> Appointment</h2>
            <Interval slot={item} />
            <Joining item={item} manager={manager} />
            {item.proposal && <div className="iv-compare"><strong>Requested time</strong><Interval slot={item.proposal} />
              <p>The original appointment remains reserved until the recruiter replaces it.</p></div>}
            {!manager && item.status === "SCHEDULED" && item.events.some(event => event.kind === "RESCHEDULED") &&
              <p className="iv-notice">This is a replacement invitation. Please accept the new time to confirm it.</p>}
            {!manager && item.status === "ACCEPTED" && <p>Cancelling the interview and withdrawing the application are separate decisions.</p>}
            <Actions key={item.revision + "/" + version} item={item} role={role} {...decision} />
            <Link className="iv-link" state={{ page:state?.page }} to={parent}>
              <FileText size={17} aria-hidden="true" /> View application</Link>
          </section>
          <Activity history={item.events} />
        </div>
      </>}
  </article>;
}

export function Appointment({ role }) {
  const { user } = useAuth();
  const { interviewId } = useParams();
  return <Review role={role} key={[role,user.userId,interviewId].join("/")} id={interviewId} />;
}
