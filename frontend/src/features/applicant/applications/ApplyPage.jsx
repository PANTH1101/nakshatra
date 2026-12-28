import { useEffect, useRef, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ArrowLeft, ArrowRight, Check, FileText, LockKeyhole, UserRound } from "lucide-react";
import { useAuth } from "../../../app/useAuth.js";
import { Alert, Button } from "../../../components/index.js";
import { useDiscovery } from "../../discovery/useDiscovery.js";
import { getProfile } from "../profile/profileApi.js";
import { listResumes } from "../resumes/resumeApi.js";
import { submitApplication } from "./applicationApi.js";
import { useAction, useApplication, useApplicationEntry } from "./useApplication.js";
import { DuplicateApplicationLink } from "./ApplicationEntry.jsx";
import { RequestState } from "./ApplicationState.jsx";
import { FileSummary, ResumeLibrary } from "./ResumeChoice.jsx";
import { ProfileSnapshot } from "./Snapshots.jsx";
import "./applications.css";
import "../../workspace.css";

async function prerequisites(signal) {
  const [profile, library] = await Promise.all([
    getProfile(signal).catch(error => {
      if (error.response?.status === 404) return null;
      throw error;
    }),
    listResumes(signal),
  ]);
  return { profile, resumes: library.filter(resume => !resume.deletionPending) };
}

function Privacy() {
  return <section className="submission-notice">
    <h2 className="workspace-label"><LockKeyhole size={18} aria-hidden="true" /> What happens when you submit?</h2>
    <p>This preview shows your current information. On submission, Nakshatra captures the saved profile details
      shown here and the job listing, and attaches an independent private copy of this resume for the recruiter.
      The file may contain contact details or other personal information.</p>
    <p>Later profile and resume changes won’t update this application. Withdrawal is final and doesn’t immediately
      erase your data. Under the retention policy, access to your profile snapshot and resume ends 90 days after
      the first rejection, withdrawal or job closure, or 365 days after submission, whichever comes first.
      Limited history remains for up to two years.</p>
  </section>;
}

function isDuplicate(failure) {
  return failure.status === 409 && /already applied/i.test(failure.message);
}

function submissionProblem({ status, message }) {
  if (status === 409) {
    if (isDuplicate({ status, message })) return "You’ve already applied to this job.";
    if (/no longer accepting/i.test(message)) return "This job has closed or its deadline has passed.";
    if (/profile/i.test(message)) return "Complete your profile with a valid full name before applying.";
    if (/resume/i.test(message)) return "That version changed. Reload and choose a resume version again.";
    return "The job or your details changed. Check My Applications and review the listing again.";
  }
  if (status === 404) return "The job or the selected resume version is no longer available. Reload to choose again.";
  if (status === 400) return "Check your profile and select an available resume version.";
  if (status === 503) return "Resume storage is unavailable. Check My Applications before trying again.";
  return "We couldn’t confirm submission. Check My Applications before trying again.";
}

function Preparation({ job }) {
  const navigate = useNavigate();
  const { data, error, reload } = useApplication(prerequisites);
  const [choice, setChoice] = useState({});
  const [review, setReview] = useState(false);
  const [failure, setFailure] = useState(null);
  const { pending, run } = useAction();
  const stepHeading = useRef(null);
  const focusStep = useRef(false);

  useEffect(() => {
    if (focusStep.current && stepHeading.current) {
      stepHeading.current.focus();
      focusStep.current = false;
    }
  }, [review]);

  function changeStep(next) {
    focusStep.current = true;
    setReview(next);
  }

  function refresh() {
    setFailure(null);
    setChoice({});
    setReview(false);
    reload();
  }
  if (!data) return <RequestState label="Checking profile and resumes" error={error} retry={reload} />;
  const { profile, resumes } = data;
  const ready = !!profile?.fullName?.trim();
  const { resume, version } = choice;
  const profileLink = <Link to="/applicant/profile" state={{ applyJob: job.id }}>Edit profile</Link>;
  const filesLink = <Link to="/applicant/resumes" state={{ applyJob: job.id }}>My Resumes</Link>;
  function submit() {
    run(() => submitApplication(job.id, resume.id, version.id), id => {
      navigate("/applicant/applications/" + id, { replace: true, state: { submitted: id } });
    }, setFailure);
  }
  return <>
    <ol className="workspace-steps" aria-label="Application progress">
      <li aria-current={!review ? "step" : undefined}>
        <span aria-hidden="true">{review ? <Check size={14} /> : "1"}</span> Choose resume
      </li>
      <li aria-current={review ? "step" : undefined}>
        <span aria-hidden="true">2</span> Review and submit
      </li>
    </ol>
    {failure && (failure.status === 401 || failure.status === 403
      ? <RequestState error={failure} />
      : <Alert variant="danger">
        <p>{submissionProblem(failure)}</p>
        <div className="submission-actions">
          {isDuplicate(failure) ? <DuplicateApplicationLink jobId={job.id} />
            : <Link to="/applicant/applications">My Applications</Link>}
          {!isDuplicate(failure) && !/no longer accepting/i.test(failure.message) &&
            <Button size="sm" variant="secondary" onClick={refresh}>Reload and review</Button>}
        </div>
      </Alert>)}
    {!review ? <div className="workspace-split workspace-prepare">
      <section className="workspace-card">
        <h2 ref={stepHeading} tabIndex={-1}>Choose your resume</h2>
        <p>Select the exact version you want to send to the recruiter.</p>
        <ResumeLibrary resumes={resumes} selected={choice} select={resume => setChoice({ resume })}
          choose={version => setChoice({ resume, version })} refresh={refresh} />
        <div className="submission-actions">
          <Button disabled={!ready || !version} onClick={() => changeStep(true)}>
            Review application <ArrowRight size={16} aria-hidden="true" />
          </Button>
          {filesLink}
        </div>
      </section>
      <section className="workspace-card workspace-accent">
        <h2 className="workspace-label"><UserRound size={18} aria-hidden="true" /> Applicant profile</h2>
        {ready ? <p className="workspace-person">{profile.fullName}</p>
          : <p role="status">Save your full name in My Profile before applying.</p>}
        {profileLink}
      </section>
    </div> : <>
      <div className="workspace-split">
        <section className="workspace-card">
          <h2 ref={stepHeading} tabIndex={-1}>Profile shared with the recruiter</h2>
          <ProfileSnapshot profile={profile} />
        </section>
        <section className="workspace-card workspace-accent">
          <h2 className="workspace-label"><FileText size={18} aria-hidden="true" /> Selected resume</h2>
          <p>{resume.displayName}</p>
          <FileSummary file={version} />
        </section>
      </div>
      <Privacy />
      <div className="submission-actions workspace-submit">
        {!failure && <Button onClick={submit} isLoading={pending}>
          {pending ? "Submitting application…" : "Submit application"}
        </Button>}
        {!failure && <Button disabled={pending} variant="secondary" onClick={() => changeStep(false)}>
          Change selection
        </Button>}
        {profileLink}{filesLink}
      </div>
      {pending && <p role="status">Waiting for submission confirmation…</p>}
    </>}
  </>;
}

function Apply({ jobId }) {
  const { data, status, retry } = useDiscovery({ id: jobId });
  if (!data || status != null) return <RequestState label="Loading job" error={status == null ? null : { status }}
    retry={retry} missing={<Alert>The job has closed, expired or is unavailable. <Link to="/applicant/jobs">Find jobs</Link></Alert>} />;
  return <>
    <Link className="workspace-back" to={"/applicant/jobs/" + jobId}>
      <ArrowLeft size={16} aria-hidden="true" /> Back to job
    </Link>
    <header className="workspace-hero">
      <span className="workspace-emblem"><FileText size={22} aria-hidden="true" /></span>
      <div><p>{data.companyDisplayName}</p><h1>{data.title}</h1></div>
    </header>
    <Preparation job={data} />
  </>;
}

function ApplicationGate({ jobId }) {
  const { data, error, reload } = useApplicationEntry(jobId);
  if (!data) return <RequestState label="Checking application status" error={error} retry={reload} />;
  if (data.applicationId) return <Alert>
    You’ve already applied to this job. <Link to={"/applicant/applications/" + data.applicationId}>View application</Link>
  </Alert>;
  return <Apply jobId={jobId} />;
}

export function ApplyPage() {
  const { jobId } = useParams();
  const { user } = useAuth();
  return <div className="submission-page workflow-workspace">
    <ApplicationGate jobId={jobId} key={user.userId + "/" + jobId} />
  </div>;
}
