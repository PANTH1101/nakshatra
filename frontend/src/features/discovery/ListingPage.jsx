import { createElement } from "react";
import { ArrowLeft, CalendarClock, CalendarDays, ChartNoAxesColumn, Users, Wallet } from "lucide-react";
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
import "./ListingPage.css";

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
  const format = new Intl.NumberFormat(currency === "INR" ? "en-IN" : undefined, { maximumFractionDigits: 2 });
  const range = min === max ? format.format(min) : format.format(min) + " – " + format.format(max);
  return [currency, range, periods[period]].join(" ");
}

// Keep employer text literal. Only consecutive lines with explicit list markers become lists.
function ListingText({ body }) {
  const blocks = [];
  for (const line of body.split(/\r?\n/)) {
    const bullet = line.match(/^\s*(?:[•‣]|[-*]\s+)\s*(\S.*)$/u);
    const type = bullet ? "list" : "paragraph";
    if (blocks.at(-1)?.type !== type) blocks.push({ type, lines: [] });
    blocks.at(-1).lines.push(bullet ? bullet[1] : line);
  }

  return blocks.map(({ type, lines }, index) => {
    if (type === "list") return <ul className="listing-bullets" key={index}>
      {lines.map((line, i) => <li key={i}>{line}</li>)}
    </ul>;
    const paragraph = lines.join("\n");
    return paragraph.trim() && <p key={index}>{paragraph}</p>;
  });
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
    [ChartNoAxesColumn, "Experience", experience(job)],
    [Wallet, "Salary", job.salary && <span className="listing-pay" key="salary">{pay(job.salary)}</span>],
    [Users, "Vacancies", job.vacancies],
    [CalendarDays, "Posted", <ListingDate value={job.publishedAt} key="posted" />],
    [CalendarClock, "Application deadline", job.applicationDeadline && <ListingDate value={job.applicationDeadline} precise key="deadline" />],
  ].filter(([, , value]) => value != null);
  return <article className="listing-detail">
    <ListingHeader job={job}><h1>{job.title}</h1></ListingHeader>
    <div className="listing-content">
      <div className="listing-copy">
        {[["Job description", job.description], ["Responsibilities", job.responsibilities],
          ["Qualifications", job.qualifications]].map(([label, body]) => body && <section key={label}>
          <h2>{label}</h2>
          <ListingText body={body} />
        </section>)}
        {job.requiredSkills?.length > 0 && <section>
          <h2>Required skills</h2>
          <ul className="listing-skills">{job.requiredSkills.map(skill => <li key={skill}>{skill}</li>)}</ul>
        </section>}
      </div>
      <aside aria-label="Listing information">
        <h2>Job overview</h2>
        <dl>
          {facts.map(([icon, label, value]) => <div key={label}>
            <dt>
              {createElement(icon, { size: 19, strokeWidth: 1.75, "aria-hidden": true })}
              {label}
            </dt>
            <dd>{value}</dd>
          </div>)}
        </dl>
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
  return <div className={"discovery listing-page" + (applicant ? "" : " public-width")}>
    <Link className="listing-back" to={back}><ArrowLeft size={17} aria-hidden="true" />Back to results</Link>
    <Listing key={jobId} id={jobId} back={back} />
  </div>;
}
