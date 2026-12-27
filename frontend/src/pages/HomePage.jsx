import { SearchBar } from "../features/discovery/SearchBar.jsx";
import { createElement } from "react";
import { ArrowRight, ChevronDown, Files, Sparkles, UserRound } from "lucide-react";
import { Link } from "react-router-dom";
import { AUTH_STATUS } from "../app/authContextValue.js";
import { useAuth } from "../app/useAuth.js";
import { getPortalPathForRole } from "../utils/portal.js";
import "./HomePage.css";

const tools = [
  {
    icon: UserRound,
    title: "Professional profile",
    description: "Bring your skills, projects and experience together in one place.",
    question: "What should I include?",
    answer: "Start with your name, location and skills. Add a short headline, then link to your portfolio or a project you’re proud of.",
  },
  {
    icon: Files,
    title: "Resume library",
    description: "Keep a resume for each role and access earlier versions when you need them.",
    question: "Which files can I upload?",
    answer: "Upload a PDF or DOCX up to 5 MB. Give each resume a name and set the one you use most as your default.",
  },
  {
    icon: Sparkles,
    title: "AI profile autofill",
    description: "Turn a resume into suggested profile edits. You choose what to save.",
    question: "How does review work?",
    answer: "Choose a resume version and give consent to begin. Compare each suggestion with your profile, edit it and confirm only the fields you want to change.",
  },
];

export function HomePage() {
  const { isAuthenticated, user, status } = useAuth();
  const applicant = user?.role === "APPLICANT";
  const portal = getPortalPathForRole(user?.role);
  const waiting = status === AUTH_STATUS.INITIALIZING;
  const start = applicant ? "/applicant/profile" : isAuthenticated ? portal : "/register";
  const label = applicant ? "Edit my profile" : isAuthenticated ? "Open workspace" : "Create a profile";

  return (
    <div className="home public-width">
      <section className="home-hero" aria-labelledby="home-title">
        <div className="home-copy">
          <p className="nk-eyebrow">Job search</p>
          <h1 id="home-title">Make your <span>next move.</span></h1>
          <p className="home-intro">Explore open roles and build a profile that reflects your experience.</p>
          <SearchBar />
          <div className="home-actions" aria-busy={waiting}>
            {waiting ? <span role="status">Checking your session…</span> : <>
              <Link to={start} className="nk-btn nk-btn--primary nk-btn--lg">{label} <ArrowRight size={18} aria-hidden="true" /></Link>
              {(!isAuthenticated || applicant) &&
                <Link className="nk-btn nk-btn--secondary nk-btn--lg" to={applicant ? "/applicant/resumes" : "/#recruiters"}>
                  {applicant ? "My resumes" : "I'm hiring"}
                </Link>}
            </>}
          </div>
        </div>
        <img className="home-portrait" src="/images/applicant.webp" width="1120" height="1120"
          alt="" fetchPriority="high" onError={(event) => { event.currentTarget.hidden = true; }} />
      </section>

      <section className="home-applicants" id="applicants" tabIndex={-1} aria-labelledby="applicants-title">
        <h2 id="applicants-title">Build your applicant profile</h2>
        <ul className="home-tools">
          {tools.map(({ icon, title, description, question, answer }) => (
            <li key={title}>
              <div className="home-tool-head">
                <span>{createElement(icon, { size: 23, strokeWidth: 1.7, "aria-hidden": true })}</span>
                <h3>{title}</h3>
              </div>
              <p>{description}</p>
              <details>
                <summary>{question} <ChevronDown size={18} aria-hidden="true" /></summary>
                <p>{answer}</p>
              </details>
            </li>
          ))}
        </ul>
      </section>

      <div className="home-details">
        <section id="recruiters" tabIndex={-1}>
          <h2>For recruiters</h2>
          <p>Select Recruiter at registration and verify your email to open your workspace. Save drafts, publish jobs and manage listings from one place.</p>
          <Link to={isAuthenticated ? portal : "/register"}>
            {isAuthenticated ? "Open workspace" : "Register as a recruiter"} <ArrowRight aria-hidden="true" size={18} />
          </Link>
        </section>
        <section id="about" tabIndex={-1}>
          <h2>About Nakshatra</h2>
          <p>Nakshatra keeps your profile and resume versions together. Edit your details by hand or review suggestions from a resume before saving.</p>
        </section>
      </div>
    </div>
  );
}
