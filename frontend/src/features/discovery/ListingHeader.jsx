import { BriefcaseBusiness, Building2, MapPin } from "lucide-react";
import { employment, workplaces } from "../recruiter/jobs/jobModel.js";

export function ListingDate({ value, precise }) {
  return <time dateTime={value}>{new Date(value).toLocaleString(undefined, {
    dateStyle: "medium", timeStyle: precise ? "short" : undefined,
  })}</time>;
}

function CompanyMark({ name }) {
  const words = name.trim().split(/\s+/u);
  const initials = words.slice(0, 2).map(word => Array.from(word)[0]).join("").toUpperCase();
  const tone = name.codePointAt(0) % 5;
  return <span className={"company-mark company-mark--" + tone} aria-hidden="true">{initials}</span>;
}

export function ListingHeader({ job, children, summary = false }) {
  const company = <p className="listing-company">{job.companyDisplayName}</p>;
  return <header className="listing-heading">
    {summary && job.companyDisplayName && <CompanyMark name={job.companyDisplayName} />}
    <div className="listing-identity">
      {!summary && <div className="listing-employer">
        {job.companyDisplayName && <CompanyMark name={job.companyDisplayName} />}
        {company}
      </div>}
      {children}
      {summary && company}
    </div>
    <ul className="listing-meta" aria-label="Role details">
      {job.location && <li><MapPin aria-hidden="true" size={16} /><span>{job.location.replace(/^\s*•\s*/u, "")}</span></li>}
      <li><Building2 aria-hidden="true" size={16} />{workplaces[job.workplaceType]}</li>
      <li><BriefcaseBusiness aria-hidden="true" size={16} />{employment[job.employmentType]}</li>
    </ul>
    {summary && <p className="listing-dates">
      <span>Posted <ListingDate value={job.publishedAt} /></span>
      {job.applicationDeadline && <span>Deadline <ListingDate value={job.applicationDeadline} /></span>}
    </p>}
  </header>;
}
