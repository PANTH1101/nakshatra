import { BriefcaseBusiness, Building2, MapPin } from "lucide-react";
import { employment, workplaces } from "../recruiter/jobs/jobModel.js";

export function ListingDate({ value, precise }) {
  return <time dateTime={value}>{new Date(value).toLocaleString(undefined, {
    dateStyle: "medium", timeStyle: precise ? "short" : undefined,
  })}</time>;
}

export function ListingHeader({ job, children }) {
  return <header className="listing-heading">
    <p className="listing-company">{job.companyDisplayName}</p>
    {children}
    <ul className="listing-meta" aria-label="Role details">
      {job.location && <li><MapPin aria-hidden="true" size={16} />{job.location}</li>}
      <li><Building2 aria-hidden="true" size={16} />{workplaces[job.workplaceType]}</li>
      <li><BriefcaseBusiness aria-hidden="true" size={16} />{employment[job.employmentType]}</li>
    </ul>
    <p className="listing-dates">
      <span>Posted <ListingDate value={job.publishedAt} /></span>
      {job.applicationDeadline && <span>Deadline <ListingDate value={job.applicationDeadline} /></span>}
    </p>
  </header>;
}
