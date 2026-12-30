import { useCallback } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { ArrowRight, FileCheck2 } from "lucide-react";
import { Alert, Button, EmptyState } from "../../components/index.js";
import { useAuth } from "../../app/useAuth.js";
import { RequestState } from "../applicant/applications/ApplicationState.jsx";
import { stamp } from "../interviews/time.js";
import { listOffers, offerPath } from "./api.js";
import { calendarDate, compensation, employment, statuses } from "./model.js";
import { useOffers } from "./useOffers.js";
import "../workspace.css";
import "./offers.css";

export function OfferState({ query, label = "Loading offer" }) {
  const { error, reload } = query;
  if (error?.status === 403) return <Alert variant="warning">Your account cannot access this offer.</Alert>;
  return <RequestState error={error} retry={reload} label={label}
    missing={<Alert variant="warning">This offer is unavailable. Access may have expired.</Alert>} />;
}

export function OfferBadge({ status }) {
  return <span className="offer-badge" data-status={status}>{statuses[status] ?? "Status unavailable"}</span>;
}

export function Deadline({ value }) {
  return value && <time dateTime={value}>{stamp(value)}</time>;
}

export function Terms({ terms }) {
  return <dl className="offer-terms">
    <div><dt>Compensation</dt><dd>{compensation(terms)}</dd></div>
    <div><dt>Employment type</dt><dd>{employment[terms.employmentType]}</dd></div>
    <div><dt>Joining date</dt><dd><time dateTime={terms.joiningDate}>{calendarDate(terms.joiningDate)}</time></dd></div>
    <div><dt>Work location</dt><dd>{terms.location}</dd></div>
    {terms.benefits?.length > 0 && <div><dt>Benefits</dt><dd><ul>{terms.benefits.map((value, i) =>
      <li key={i}>{value}</li>)}</ul></dd></div>}
    {terms.additionalTerms && <div><dt>Additional terms</dt><dd>{terms.additionalTerms}</dd></div>}
  </dl>;
}

export function OfferPages({ page, move }) {
  if (page.totalPages <= 1 && !page.page) return null;
  return <nav className="offer-pages" aria-label="Offer pages">
    <Button variant="secondary" disabled={!page.page} onClick={() => move(page.page - 1)}>Previous</Button>
    <span>Page {page.page + 1} of {Math.max(page.totalPages, 1)}</span>
    <Button variant="secondary" disabled={page.page >= 1000 || page.page + 1 >= page.totalPages}
      onClick={() => move(page.page + 1)}>Next</Button>
  </nav>;
}

export function OfferRows({ page, role, move, empty }) {
  return <>
    {page.items.length ? <ul className="offer-list">
      {page.items.map(item => <li key={item.id}>
        <Link to={offerPath(role,item.id)}>
          <span><strong>{item.title || "Job offer"}</strong><small>{item.company}</small></span>
          <OfferBadge status={item.status} />
          <span><small>Response deadline</small><Deadline value={item.expiresAt} /></span>
          <ArrowRight size={16} aria-hidden="true" />
        </Link>
      </li>)}
    </ul> : empty}
    <OfferPages page={page} move={move} />
  </>;
}

function Results({ role, page, status, move }) {
  const load = useCallback(signal => listOffers(role, { page, size: 10, status: status || undefined }, signal),
    [role, page, status]);
  const query = useOffers(load);
  return query.data ? <OfferRows role={role} page={query.data} move={move}
    empty={<EmptyState icon={FileCheck2} title={status || page ? "No offers match this view" : "No offers yet"} />} />
    : <OfferState query={query} label="Loading offers" />;
}

export function OfferList({ role }) {
  const [params, setParams] = useSearchParams();
  const { user } = useAuth();
  const requested = params.get("status");
  const status = Object.hasOwn(statuses,requested) ? requested : "";
  const raw = params.get("page");
  const page = /^\d+$/.test(raw ?? "") ? Math.min(Number(raw), 1000) : 0;
  function update(index, value) {
    const next = new URLSearchParams();
    if (index) next.set("page", index);
    if (value) next.set("status", value);
    setParams(next);
  }
  return <section className="offers-workspace workflow-workspace">
    <header className="workspace-hero"><span className="workspace-emblem"><FileCheck2 size={22} aria-hidden="true" /></span>
      <div><h1>Offers</h1></div></header>
    <label className="offer-filter">Offer status
      <select value={status} onChange={event => update(0,event.target.value)}>
        <option value="">All statuses</option>
        {Object.entries(statuses).map(([value,label]) => <option key={value} value={value}>{label}</option>)}
      </select>
    </label>
    <Results key={[user.userId,role,page,status].join("/")} role={role} page={page} status={status}
      move={index => update(index,status)} />
  </section>;
}
