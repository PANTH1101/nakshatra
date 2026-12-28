import { useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ArrowLeft, ArrowRight, FileText } from "lucide-react";
import { Alert, Button } from "../../../components/index.js";
import { useDiscovery } from "../../discovery/useDiscovery.js";
import { getProfile } from "../profile/profileApi.js";
import { listResumes } from "../resumes/resumeApi.js";
import { submitApplication } from "./applicationApi.js";
import { useAction, useApplication } from "./useApplication.js";
import { RequestState } from "./ApplicationState.jsx";
import { FileSummary, ResumeLibrary } from "./ResumeChoice.jsx";
import { ProfileSnapshot } from "./Snapshots.jsx";
import "./applications.css";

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
    <h2>What happens when you submit?</h2>
    <p>This preview shows your current information. On submission, Nakshatra captures the saved profile details
      shown here and the job listing, and attaches an independent private copy of this resume for the recruiter.
      The file may contain contact details or other personal information.</p>
    <p>Later profile and resume changes won’t update this application. Withdrawal is final and doesn’t immediately
      erase your data. Under the retention policy, access to your profile snapshot and resume ends 90 days after
      the first rejection, withdrawal or job closure, or 365 days after submission, whichever comes first.
      Limited history remains for up to two years.</p>
  </section>;
}

function submissionProblem({ status, message }) {
  if (status === 409) {
    if (/already applied/i.test(message)) return "You’ve already applied to this job. Check My Applications for your submission.";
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
    {failure && (failure.status === 401 || failure.status === 403
      ? <RequestState error={failure} />
      : <Alert variant="danger">
        <p>{submissionProblem(failure)}</p>
        <div className="submission-actions">
          <Link to="/applicant/applications">My Applications</Link>
          {!/already applied|no longer accepting/i.test(failure.message) &&
            <Button size="sm" variant="secondary" onClick={refresh}>Reload and review</Button>}
        </div>
      </Alert>)}
    {!review ? <>
      <section>
        <h2>Applicant profile</h2>
        {ready ? <p>{profile.fullName} · {profileLink}</p>
          : <p role="status">Save your full name in My Profile before applying. {profileLink}</p>}
      </section>
      <section>
        <h2>Choose your resume</h2>
        <ResumeLibrary resumes={resumes} selected={choice} select={resume => setChoice({ resume })}
          choose={version => setChoice({ resume, version })} refresh={refresh} />
      </section>
      <div className="submission-actions">
        <Button disabled={!ready || !version} onClick={() => setReview(true)}>Review application <ArrowRight size={16} /></Button>
        {filesLink}
      </div>
    </> : <>
      <section>
        <h2>Selected resume</h2>
        <p>{resume.displayName}</p>
        <FileSummary file={version} />
      </section>
      <section>
        <h2>Profile shared with the recruiter</h2>
        <ProfileSnapshot profile={profile} />
      </section>
      <Privacy />
      <div className="submission-actions">
        {!failure && <Button onClick={submit} isLoading={pending}>
          {pending ? "Submitting application…" : "Submit application"}
        </Button>}
        {!failure && <Button disabled={pending} variant="secondary" onClick={() => setReview(false)}>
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
    <Link to={"/applicant/jobs/" + jobId}><ArrowLeft size={16} /> Back to job</Link>
    <header><p>{data.companyDisplayName}</p><h1>{data.title}</h1></header>
    <Preparation job={data} />
  </>;
}

export function ApplyPage() {
  const { jobId } = useParams();
  return <div className="submission-page">
    <p className="submission-context"><FileText size={17} aria-hidden="true" /> Job application</p>
    <Apply jobId={jobId} key={jobId} />
  </div>;
}
