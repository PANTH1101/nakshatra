import { useCallback, useState } from "react";
import { ArrowLeft } from "lucide-react";
import { Link, useLocation, useNavigate, useParams } from "react-router-dom";
import { Button } from "../../../components/index.js";
import { useAuth } from "../../../app/useAuth.js";
import { JobConfirmation, JobDate, JobFeedback, JobLoading, JobStatus } from "./JobControls.jsx";
import { JobEditor } from "./JobEditor.jsx";
import { changeStatus, getJob, jobsPath } from "./jobApi.js";
import { employment, workplaces, periods } from "./jobModel.js";
import { useJobMutation, useJobs } from "./useJobs.js";
import { applicationListPath } from "../applications/recruiterApplicationApi.js";
import "./jobs.css";

export function JobPage({ edit = false }) {
  const { jobId } = useParams();
  const { search } = useLocation();
  const { user } = useAuth();
  return <div className="jobs">
    <Link className="job-back" to={jobsPath + search}><ArrowLeft size={16} aria-hidden="true" /> Your jobs</Link>
    {jobId ? <ExistingJob key={[user.userId, jobId, edit].join("/")} id={jobId} edit={edit} />
      : <JobEditor key={user.userId} />}
  </div>;
}

function ExistingJob({ id, edit }) {
  const load = useCallback(signal => getJob(id, signal), [id]);
  const { data, error, reload } = useJobs(load);
  if (!data) return <JobLoading error={error} reload={reload} />;
  if (edit && data.status !== "CLOSED") return <JobEditor initial={data} reload={reload} />;
  return <JobDetail job={data} reload={reload} />;
}

function JobDetail({ job, reload }) {
  const { search } = useLocation();
  const navigate = useNavigate();
  const { run, busy, error } = useJobMutation();
  const [closing, setClosing] = useState(false);
  const salary = job.salary;
  const facts = [
    ["Employment type", employment[job.employmentType]],
    ["Workplace type", workplaces[job.workplaceType]],
    ["Location", job.location],
    ["Vacancies", job.vacancies],
    ["Minimum experience (months)", job.minExperienceMonths],
    ["Maximum experience (months)", job.maxExperienceMonths],
    ["Salary", salary && [salary.currency, salary.min.toLocaleString(), "–", salary.max.toLocaleString(), periods[salary.period]].join(" ")],
    ["Published", <JobDate value={job.publishedAt} key="published" />],
    ["Application deadline", <JobDate value={job.applicationDeadline} time fallback="No deadline" key="deadline" />],
    ["Closed", job.closedAt && <JobDate value={job.closedAt} key="closed" />],
  ];

  function close() {
    run(async () => {
      try {
        await changeStatus(job, "close");
        navigate(jobsPath + search, { replace: true, state: { notice: "Job closed." } });
      } finally {
        setClosing(false);
      }
    });
  }

  return <article>
    <header className="jobs-heading">
      <div><JobStatus job={job} /><h1>{job.title}</h1><p>{job.companyDisplayName}</p></div>
      <div className="job-actions">
        {job.status !== "DRAFT" && <Link className="nk-btn nk-btn--secondary nk-btn--sm"
          to={applicationListPath(job.id)}>View applications</Link>}
        {job.status === "PUBLISHED" && <Button variant="secondary" disabled={busy || error?.status === 409}
          onClick={() => setClosing(true)}>Close</Button>}
        {job.status !== "CLOSED" && <Link className="nk-btn nk-btn--primary nk-btn--md" to={jobsPath + "/" + job.id + "/edit" + search}>Edit job</Link>}
      </div>
    </header>
    <JobFeedback error={error} reload={reload} />
    <dl className="job-facts">
      {facts.map(([label, value]) => value != null && <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
    </dl>
    {job.requiredSkills?.length > 0 && <section className="job-copy">
      <h2>Required skills</h2>
      <ul className="job-skills">{job.requiredSkills.map(skill => <li key={skill}>{skill}</li>)}</ul>
    </section>}
    {[["Job description", job.description], ["Responsibilities", job.responsibilities], ["Qualifications", job.qualifications]]
      .map(([label, value]) => value && <section key={label} className="job-copy"><h2>{label}</h2><p>{value}</p></section>)}
    <JobConfirmation action={closing && "close"} title={job.title} cancel={() => setClosing(false)} busy={busy} confirm={close} />
  </article>;
}
