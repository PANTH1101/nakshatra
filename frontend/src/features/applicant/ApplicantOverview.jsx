import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { ArrowRight, CalendarDays, Check, CircleDashed, FileText, Files, Sparkles, UserRound } from "lucide-react";
import { useAuth } from "../../app/useAuth.js";
import { Spinner } from "../../components/index.js";
import { getProfile, getProfileCompletion } from "./profile/profileApi.js";
import { listResumes } from "./resumes/resumeApi.js";
import { uploadDate } from "./resumes/resumeFiles.js";
import "./ApplicantOverview.css";

const essentials = { fullName: "Full name", location: "Location", skills: "Skills" };

async function readProfile(signal) {
  try {
    return await getProfile(signal);
  } catch (error) {
    if (error.response?.status === 404) return null;
    throw error;
  }
}

// Only read metadata here. Profile initialization and file downloads belong to the editors.
function useSummary(read) {
  const [result, setResult] = useState({ loading: true });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    async function load() {
      if (signal.aborted) return;
      try {
        const value = await read(signal);
        if (!signal.aborted) setResult({ value });
      } catch {
        if (!signal.aborted) setResult({ failed: true });
      }
    }
    queueMicrotask(load);
    return () => controller.abort();
  }, [read, attempt]);

  function retry() {
    setResult({ loading: true });
    setAttempt((count) => count + 1);
  }
  return { ...result, retry };
}

function Unavailable({ retry, label }) {
  return <div className="overview-message" role="status">
    <p>Couldn’t load {label}.</p>
    <button className="nk-btn nk-btn--secondary nk-btn--sm" type="button" onClick={retry}>Retry</button>
  </div>;
}

function ProfileSummary() {
  const { value, loading, failed, retry } = useSummary(getProfileCompletion);
  if (loading) return <Spinner label="Loading profile completion" />;
  if (failed) return <Unavailable label="profile completion" retry={retry} />;

  return (
    <div className="overview-progress">
      <div className="overview-ring" role="progressbar" aria-label="Profile completion"
        aria-valuenow={value.percentage} style={{ "--completion": value.percentage + "%" }}>
        <strong>{value.percentage}%</strong>
        <span>Complete</span>
      </div>
      <ul>
        {Object.entries(essentials).map(([key, label]) => {
          const missing = value.missing.includes(key);
          return (
            <li key={key}>
              {missing ? <CircleDashed size={18} aria-hidden="true" /> : <Check size={18} aria-hidden="true" />}
              <span className="nk-sr-only">{missing ? "Missing: " : "Added: "}</span>
              {label}
            </li>
          );
        })}
      </ul>
    </div>
  );
}

function ResumeSummary() {
  const { value, loading, failed, retry } = useSummary(listResumes);
  if (loading) return <Spinner label="Loading your resumes" />;
  if (failed) return <Unavailable label="your resumes" retry={retry} />;

  const files = value.filter((file) => !file.deletionPending);
  if (!files.length) return <p className="overview-message">No resumes yet. Upload a PDF or DOCX to start your library.</p>;

  const featured = files.find((file) => file.preferred) ?? files[0];
  return (
    <div className="overview-resume">
      <p>{files.length} {files.length === 1 ? "saved resume" : "saved resumes"}</p>
      <div>
        <FileText aria-hidden="true" size={30} strokeWidth={1.5} />
        <div>
          <strong>{featured.displayName}</strong>
          <small>{featured.preferred ? "Default resume" : "Saved resume"}
            {featured.updatedAt && <> · Updated <time dateTime={featured.updatedAt}>{uploadDate(featured.updatedAt)}</time></>}
          </small>
        </div>
      </div>
    </div>
  );
}

function Overview() {
  const profile = useSummary(readProfile);
  const firstName = profile.value?.fullName?.trim().split(/\s+/)[0];
  const isNew = profile.value === null;
  const date = new Date();
  return (
    <div className="applicant-overview">
      <header className="overview-welcome">
        <div>
          <p><CalendarDays size={16} aria-hidden="true" />
            {date.toLocaleDateString(undefined, { dateStyle: "full" })}
          </p>
          <h1>{firstName ? <>Welcome back, <bdi>{firstName}</bdi>.</> : "Your workspace"}</h1>
          <Link className="nk-btn nk-btn--primary nk-btn--md" to="/applicant/profile" state={{ openAutofill: true }}>
            <Sparkles aria-hidden="true" size={17} /> Autofill from resume
          </Link>
        </div>
        <img src="/images/summit.webp" width="1484" height="530" alt=""
          onError={(event) => { event.currentTarget.hidden = true; }} />
      </header>

      <div className="overview-panels">
        <section aria-labelledby="overview-profile">
          <h2 id="overview-profile"><UserRound aria-hidden="true" /> My Profile</h2>
          {profile.failed ? <Unavailable label="your profile" retry={profile.retry} />
            : profile.loading ? <Spinner label="Loading profile" />
            : isNew ? <p className="overview-message">Start with your name, location and skills, or import details from a resume.</p>
            : <ProfileSummary />}
          <Link to="/applicant/profile">{isNew ? "Create my profile" : "Edit my profile"} <ArrowRight aria-hidden="true" size={18} /></Link>
        </section>
        <section aria-labelledby="overview-resumes">
          <h2 id="overview-resumes"><Files aria-hidden="true" /> My Resumes</h2>
          <ResumeSummary />
          <Link to="/applicant/resumes">Manage resumes <ArrowRight aria-hidden="true" size={18} /></Link>
        </section>
      </div>
    </div>
  );
}

export function ApplicantOverview() {
  const { user } = useAuth();
  return <Overview key={user.userId} />;
}
