import { ArrowLeft } from "lucide-react";
import { Link, useLocation, useParams } from "react-router-dom";
import { Alert, Button, Spinner } from "../../components/index.js";
import { AUTH_STATUS } from "../../app/authContextValue.js";
import { useAuth } from "../../app/useAuth.js";
import { ApplicationEntry } from "../applicant/applications/ApplicationEntry.jsx";
import { periods } from "../recruiter/jobs/jobModel.js";
import { parseSearch, queryString } from "./discoveryApi.js";
import { useDiscovery } from "./useDiscovery.js";
import { ListingHeader, ListingDate } from "./ListingHeader.jsx";
import "./discovery.css";

function months(value) {
  if (value === 0) return "0 months";
  const years = Math.floor(value / 12);
  const remainder = value % 12;
  return [
    years && years + (years === 1 ? " year" : " years"),
    remainder && remainder + (remainder === 1 ? " month" : " months"),
  ].filter(Boolean).join(" ");
}

function experience({ minExperienceMonths: min, maxExperienceMonths: max }) {
  if (min == null && max == null) return null;
  if (min == null || (min === 0 && max > 0)) return "Up to " + months(max);
  if (max == null) return "At least " + months(min);
  return min === max ? months(min) : months(min) + " – " + months(max);
}

function pay({ min, max, currency, period }) {
  const format = new Intl.NumberFormat(undefined, { maximumFractionDigits: 2 });
  return [currency, min === max ? format.format(min) : format.format(min) + " – " + format.format(max), periods[period]].join(" ");
}

function Listing({ id, back }) {
  const { user, status } = useAuth();
  const { data: job, status: error, retry } = useDiscovery({ id });
  if (error === 404) return <section className="discovery-message" role="status">
    <h1>This job is unavailable</h1>
    <p>The listing may have closed or reached its application deadline.</p>
    <Link to={back}>Browse other jobs</Link>
  </section>;
  if (error != null) return <Alert variant="danger" title="Couldn’t load this job">
    <p>Please try again or return to the listings.</p><Button variant="secondary" onClick={retry}>Retry</Button>
  </Alert>;
  if (!job) return <div className="discovery-message" role="status"><Spinner label="Loading job" /> Loading job…</div>;

  const facts = [
    ["Experience", experience(job)],
    ["Salary", job.salary && pay(job.salary)],
    ["Vacancies", job.vacancies],
    ["Application deadline", job.applicationDeadline && <ListingDate value={job.applicationDeadline} precise key="deadline" />],
  ].filter(([, value]) => value != null);
  return <article className="listing-detail">
    <ListingHeader job={job}><h1>{job.title}</h1></ListingHeader>
    <div className="listing-content">
      <div>
        {[["Job description", job.description], ["Responsibilities", job.responsibilities],
          ["Qualifications", job.qualifications]].map(([label, body]) => body && <section key={label}>
          <h2>{label}</h2><p>{body}</p>
        </section>)}
        {job.requiredSkills?.length > 0 && <section>
          <h2>Required skills</h2>
          <ul className="listing-skills">{job.requiredSkills.map(skill => <li key={skill}>{skill}</li>)}</ul>
        </section>}
      </div>
      <aside aria-label="Listing information">
        {facts.length > 0 && <dl>{facts.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>}
        {user?.role === "APPLICANT" && <ApplicationEntry key={user.userId} jobId={id} />}
        {status === AUTH_STATUS.UNAUTHENTICATED && <Link className="nk-btn nk-btn--primary nk-btn--md" to="/login"
          state={{ from: { pathname: `/applicant/jobs/${id}/apply` } }}>
          Sign in to apply
        </Link>}
      </aside>
    </div>
  </article>;
}

export function ListingPage() {
  const { jobId } = useParams();
  const { pathname, search } = useLocation();
  const applicant = pathname.startsWith("/applicant/");
  const back = (applicant ? "/applicant/jobs" : "/jobs") + queryString(parseSearch(search).values);
  return <div className={"discovery" + (applicant ? "" : " public-width")}>
    <Link className="listing-back" to={back}><ArrowLeft size={17} aria-hidden="true" />Back to results</Link>
    <Listing key={jobId} id={jobId} back={back} />
  </div>;
}
