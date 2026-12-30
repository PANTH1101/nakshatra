import { useEffect, useRef } from "react";
import { Link } from "react-router-dom";
import { ArrowRight, CalendarClock, CheckCircle, Clock, XCircle } from "lucide-react";
import { Alert, Button } from "../../components/index.js";
import { RequestState } from "../applicant/applications/ApplicationState.jsx";
import { booking } from "./api.js";
import { modes, statuses } from "./model.js";
import { here, stamp, formatTime, lengthOf } from "./time.js";
import "./interviews.css";

export function Loading({ query, label = "Loading interviews" }) {
  return <RequestState label={label} error={query.error} retry={query.reload}
    missing={<Alert variant="warning">This interview information is unavailable. Access may have expired.</Alert>} />;
}

export function Notice({ message }) {
  const ref = useRef(null);
  useEffect(() => { if (message) ref.current?.focus(); }, [message]);
  return message && <p className="iv-notice" tabIndex={-1} role="status" ref={ref}>{message}</p>;
}

export function Badge({ item }) {
  const Icon = item.awaitingOutcome || item.requestPending ? CalendarClock :
    ["ACCEPTED", "COMPLETED"].includes(item.status) ? CheckCircle :
      item.status === "SCHEDULED" ? Clock : XCircle;
  return <span className="iv-status"><Icon size={15} aria-hidden="true" />
    {item.awaitingOutcome ? "Awaiting outcome" : statuses[item.status]}
    {item.requestPending && <strong>Time change requested</strong>}
  </span>;
}

export function Interval({ slot, organizer = true }) {
  return <div className="iv-time">
    <time dateTime={slot.startsAt}>{stamp(slot.startsAt)} – {formatTime(slot.endsAt)}</time>
    <span>{here} · {lengthOf(slot)} min</span>
    {organizer && slot.zoneId !== here && <span>{slot.zoneId} · {stamp(slot.startsAt,slot.zoneId)} – {stamp(slot.endsAt,slot.zoneId)}</span>}
  </div>;
}

export function Pages({ page, move }) {
  if (page.totalPages <= 1 && !page.page) return null;
  return <nav className="iv-pages" aria-label="Interview pages">
    <Button variant="secondary" disabled={!page.page} onClick={() => move(page.page - 1)}>Previous</Button>
    <span>Page {page.page + 1} of {page.totalPages}</span>
    <Button variant="secondary" disabled={page.page >= 1000 || page.page + 1 >= page.totalPages}
      onClick={() => move(page.page + 1)}>Next</Button>
  </nav>;
}

export function Rounds({ page, role, move, state, compact = false }) {
  return <>
    {page.items.length ? <ol className={"iv-rounds" + (compact ? " iv-compact" : "")}>
      {page.items.map(item => <li key={item.id}>
        <Link to={booking(role,item.id)} state={state} className="iv-row">
          <span className="iv-person">
            <strong>{role === "recruiter" ? item.fullName : item.companyDisplayName}</strong>
            <span>{item.title}</span>
            <span>Round {item.roundNumber}{item.roundLabel && " · " + item.roundLabel} · {modes[item.mode]}</span>
          </span>
          <Interval slot={item} />
          <Badge item={item} />
          <span className="iv-link">{role === "applicant" && item.status === "SCHEDULED" ? "Review invitation" : "View interview"}
            <ArrowRight size={16} aria-hidden="true" /></span>
        </Link>
      </li>)}
    </ol> : <div className="iv-empty"><CalendarClock aria-hidden="true" size={23}/>
      {compact ? "No rounds to display." : "No interviews in this view."}</div>}
    <Pages page={page} move={move} />
  </>;
}
