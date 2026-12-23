import { Link } from "react-router-dom";
import { ArrowRight, ArrowUpRight } from "lucide-react";
import { Button } from "../components/index.js";
import "./HomePage.css";

export function HomePage() {
  return (
    <div>
      <section className="nk-hero">
        <div className="nk-container">
          <div className="nk-hero__inner">
            <p className="nk-eyebrow">Nakshatra Recruitment Platform</p>
            <h1 className="nk-hero__headline">
              Hiring, composed with quiet clarity.
            </h1>
            <p className="nk-hero__lead">
              A focused workspace connecting applicants and hiring teams through
              structured pipelines, transparent evaluation, and thoughtful AI assistance.
            </p>
            <div className="nk-hero__actions">
              <Link to="/jobs">
                <Button variant="primary" size="lg">
                  Explore Open Roles <ArrowRight size={16} aria-hidden="true" />
                </Button>
              </Link>
              <Link to="/recruiter">
                <Button variant="secondary" size="lg">
                  For Hiring Teams
                </Button>
              </Link>
            </div>
          </div>
        </div>
      </section>

      <section className="nk-editorial-section">
        <div className="nk-container nk-editorial-split">
          <div>
            <p className="nk-eyebrow">01 — Architecture</p>
            <h2 style={{ marginTop: "var(--space-3)" }}>
              Designed for both sides of the table.
            </h2>
          </div>

          <div className="nk-editorial-columns">
            <article className="nk-editorial-item">
              <span className="nk-editorial-item__num">01 / APPLICANTS</span>
              <h3 className="nk-editorial-item__title">Intentional job discovery</h3>
              <p className="nk-editorial-item__body">
                Maintain a structured profile and resume, track every application stage
                without guesswork, and prepare for interviews in one calm workspace.
              </p>
            </article>

            <article className="nk-editorial-item">
              <span className="nk-editorial-item__num">02 / RECRUITERS</span>
              <h3 className="nk-editorial-item__title">Disciplined hiring pipelines</h3>
              <p className="nk-editorial-item__body">
                Publish clear role specifications, review candidates in tabular clarity,
                coordinate interviews, and extend formal offers without clutter.
              </p>
            </article>
          </div>
        </div>
      </section>

      <section className="nk-portal-directory">
        <div className="nk-container">
          <p className="nk-eyebrow">02 — Workspaces</p>
          <h2 style={{ marginTop: "var(--space-3)" }}>Enter a portal</h2>

          <div className="nk-directory-list">
            <Link to="/applicant" className="nk-directory-row">
              <span className="nk-directory-row__name">Applicant Portal</span>
              <span className="nk-directory-row__desc">
                Job search, resume management, active applications, interviews, and offers.
              </span>
              <span className="nk-directory-row__action">
                Enter <ArrowUpRight size={14} aria-hidden="true" />
              </span>
            </Link>

            <Link to="/recruiter" className="nk-directory-row">
              <span className="nk-directory-row__name">Recruiter Portal</span>
              <span className="nk-directory-row__desc">
                Role publishing, candidate evaluation tables, scheduling, and analytics.
              </span>
              <span className="nk-directory-row__action">
                Enter <ArrowUpRight size={14} aria-hidden="true" />
              </span>
            </Link>

            <Link to="/admin" className="nk-directory-row">
              <span className="nk-directory-row__name">Admin Console</span>
              <span className="nk-directory-row__desc">
                Account governance, role oversight, moderation, and platform configuration.
              </span>
              <span className="nk-directory-row__action">
                Enter <ArrowUpRight size={14} aria-hidden="true" />
              </span>
            </Link>
          </div>
        </div>
      </section>
    </div>
  );
}
