import { useEffect, useState } from "react";
import { Check, ChevronDown, CircleCheck, Plus, Sparkles, Trash2, X } from "lucide-react";
import { useLocation } from "react-router-dom";
import { useAuth } from "../../../app/useAuth.js";
import { Alert, Button, Input, Spinner } from "../../../components/index.js";
import { collections, links, locationFields, personal } from "./profileModel.js";
import { AutofillSource } from "./AutofillSource.jsx";
import { useProfile } from "./useProfile.js";
import "./ProfilePage.css";

const icon = { size: 16, strokeWidth: 1.75, "aria-hidden": true };
const sections = [
  ["personal", "Personal"], ["location", "Location"], ["links", "Links"], ["skills", "Skills"],
  ["education", "Education"], ["workExperience", "Experience"], ["projects", "Projects"],
];

function SectionNavigation() {
  const [current, setCurrent] = useState("personal");
  useEffect(() => {
    const blocks = sections.map(([id]) => document.getElementById(id));
    // Match the scroll padding of the page and the margin of each section anchor.
    function sectionOffset() {
      const padding = Number.parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop) || 0;
      const margin = Number.parseFloat(getComputedStyle(blocks[0]).scrollMarginTop) || 0;
      return Math.ceil(padding + margin) + 1;
    }
    let top = sectionOffset();
    function track() {
      const atEnd = window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 2;
      const active = blocks.findLast((block) => block.getBoundingClientRect().top <= top);
      setCurrent(atEnd ? "projects" : active?.id ?? "personal");
    }
    function resize() {
      top = sectionOffset();
      track();
    }
    track();
    window.addEventListener("scroll", track, { passive: true });
    window.addEventListener("resize", resize);
    return () => {
      window.removeEventListener("scroll", track);
      window.removeEventListener("resize", resize);
    };
  }, []);
  return (
    <nav aria-label="Profile sections">
      {sections.map(([id, label]) => (
        <a key={id} href={"#" + id} aria-current={current === id ? "location" : undefined}>{label}</a>
      ))}
      <label className="profile-jump">
        <span>Jump to section</span>
        <select aria-label="Jump to section" value={current} onChange={(event) => {
          const section = document.getElementById(event.target.value);
          section?.focus({ preventScroll: true });
          section?.scrollIntoView();
        }}>
          {sections.map(([id, label]) => <option key={id} value={id}>{label}</option>)}
        </select>
        <ChevronDown {...icon} />
      </label>
    </nav>
  );
}

function Completion({ value, retry }) {
  if (!value) return <Spinner label="Checking profile completion" />;
  if (value.failed) return (
    <div className="nk-row nk-text-muted">
      Completion unavailable <Button variant="secondary" size="sm" onClick={retry}>Retry</Button>
    </div>
  );
  const next = { fullName: "your full name", location: "your location", skills: "a skill" }[value.missing[0]];
  return (
    <div className="profile-progress">
      <div className="profile-meter" role="progressbar" aria-label="Profile completion"
        aria-valuenow={value.percentage} style={{ "--progress": value.percentage + "%" }}>
        <strong>{value.percentage}%</strong>
      </div>
      <div>
        <strong>Profile completion</strong>
        <p>{next ? "Add " + next + " to improve your profile." : "All profile essentials complete."}</p>
      </div>
    </div>
  );
}

function Section({ id, title, hint, children }) {
  return (
    <section className="profile-section" tabIndex={-1} id={id} aria-labelledby={id + "-title"}>
      <div>
        <h2 id={id + "-title"}>{title}</h2>
        <p>{hint}</p>
      </div>
      <div className="profile-body">{children}</div>
    </section>
  );
}

function Fields({ fields, values, errors, change, prefix = "" }) {
  return (
    <div className="profile-grid">
      {fields.map(({ name, max, wide, ...props }) => (
        <Input key={name} {...props} name={prefix + name}
          className={wide ? "profile-wide" : ""}
          value={values[name] ?? ""}
          onChange={(event) => change(name, event.target.value || null)}
          error={errors[prefix + name]}
          hint={props.multiline ? (values[name]?.length || 0) + " / " + max : undefined}
        />
      ))}
    </div>
  );
}

function Skills({ profile }) {
  const { draft: { skills }, skill, edit, addSkill, errors } = profile;
  return (
    <Section id="skills" title="Skills" hint="Add the tools, languages and techniques you use.">
      <div className="profile-skill-input">
        <Input label="New skill" placeholder="e.g. Java" value={skill} error={errors.skills}
          onChange={(event) => edit("skill", event.target.value)}
          onKeyDown={(event) => {
            if (event.key === "Enter" && !event.nativeEvent.isComposing) {
              event.preventDefault();
              addSkill();
            }
          }} />
        <Button variant="secondary" onClick={addSkill}><Plus {...icon} /> Add skill</Button>
      </div>
      {skills.length ? (
        <ul className="profile-tags">
          {skills.map((name, index) => (
            <li key={index}>
              {name}
              <button type="button" aria-label={"Remove " + name}
                onClick={() => edit("skills", skills.filter((_, i) => i !== index))}>
                <X {...icon} />
              </button>
            </li>
          ))}
        </ul>
      ) : <p className="nk-text-muted">No skills added yet.</p>}
    </Section>
  );
}

function Collection({ group, profile }) {
  const { key, title, item, fields, hint } = group;
  const rows = profile.draft[key];
  function remove(index) {
    if (window.confirm("Remove this " + item + " entry from your draft?")) {
      profile.edit(key, rows.filter((_, i) => i !== index));
    }
  }
  function add() {
    profile.edit(key, [...rows, {}]);
    requestAnimationFrame(() => document.getElementById(key)?.querySelector("article:last-of-type input")?.focus());
  }
  return (
    <Section id={key} title={title} hint={hint}>
      {!rows.length && <p className="nk-text-muted">No {title.toLowerCase()} added yet.</p>}
      {rows.map((row, index) => (
        <article key={index} className="profile-entry">
          <div className="profile-entry-heading">
            <h3>{title} {index + 1}</h3>
            <Button variant="ghost" size="sm" onClick={() => remove(index)}
              aria-label={"Remove " + item + " " + (index + 1)}>
              <Trash2 {...icon} /> Remove
            </Button>
          </div>
          <Fields fields={fields} values={row} errors={profile.errors} prefix={key + "[" + index + "]."}
            change={(name, value) => profile.edit(key, rows.map((entry, i) =>
              i === index ? { ...entry, [name]: value } : entry), key + "[" + index + "]." + name)} />
        </article>
      ))}
      <Button variant="secondary" disabled={rows.length >= 50} onClick={add}>
        <Plus {...icon} /> Add {item}
      </Button>
    </Section>
  );
}

function ProfileEditor({ userId }) {
  const profile = useProfile();
  const { draft, phase, message, errors, edit, saving, dirty } = profile;
  const location = useLocation();
  const [autofill, setAutofill] = useState(location.state?.openAutofill === true);
  const [imported, setImported] = useState(location.state?.profileImported === true);
  if (!draft) return (
    <div className="profile nk-stack">
      <h1>My Profile</h1>
      {message ? (
        <Alert variant="danger" title="Couldn’t load your profile">
          <p>{message}</p><Button variant="secondary" onClick={profile.retry}>Retry</Button>
        </Alert>
      ) : (
        <div className="nk-row" role="status">
          <Spinner /> {phase === "initializing" ? "Setting up your profile…" : "Loading your profile…"}
        </div>
      )}
    </div>
  );

  const status = saving ? "Saving…" : dirty ? "Unsaved changes" : phase === "saved" ? "Changes saved" : "Up to date";
  const common = { values: draft, change: edit, errors };
  const populated = Object.values(draft).some((value) => Array.isArray(value) ? value.length > 0 : Boolean(value?.trim()));
  return (
    <>
      <form className="profile" onSubmit={profile.save} noValidate>
        <header className="profile-heading">
          <div>
            <h1>My Profile</h1>
            <p>Manage your personal details, skills and experience.</p>
          </div>
          <div className="profile-actions">
            <span role="status">{!dirty && <CircleCheck {...icon} />}{status}</span>
            <Button type="submit" disabled={!dirty} isLoading={saving}>
              {!saving && <Check {...icon} />} {phase === "failed" && !Object.keys(errors).length ? "Retry save" : "Save changes"}
            </Button>
          </div>
          {message && <Alert variant="danger">{message}</Alert>}
        </header>
        {imported && <Alert variant="success" onClose={() => setImported(false)}>Selected resume details were added to your profile.</Alert>}
        <section className="profile-autofill" aria-labelledby="profile-autofill-title">
          <img src="/images/profile-import.webp" alt="" width="540" height="360" />
          <div>
            <h2 id="profile-autofill-title">{populated ? "Update from a resume" : "Start with your resume"}</h2>
            <p>{populated ? "Review updated information from a resume and choose what to import."
              : "Use a PDF or DOCX resume to fill in your profile faster. You choose what gets saved."}</p>
            {dirty && <p id="autofill-edit-warning">Save your manual edits or undo them to use Autofill.</p>}
          </div>
          <Button variant="primary" disabled={saving || dirty} aria-describedby={dirty ? "autofill-edit-warning" : undefined}
            onClick={() => setAutofill(true)}><Sparkles {...icon} /> Autofill Profile with AI</Button>
        </section>
        <div className="profile-editor">
          <div className="profile-rail">
            <Completion value={profile.completion} retry={profile.refreshCompletion} />
            <SectionNavigation />
          </div>
          <fieldset disabled={saving}>
            <Section id="personal" title="Personal information" hint="Introduce yourself and tell employers what you do.">
              <Fields fields={personal} {...common} />
            </Section>
            <Section id="location" title="Location" hint="Where are you based?">
              <Fields fields={locationFields} {...common} />
            </Section>
            <Section id="links" title="Professional links" hint="Connect your public profiles and portfolio.">
              <Fields fields={links} {...common} />
            </Section>
            <Skills profile={profile} />
            {collections.map((group) => <Collection key={group.key} group={group} profile={profile} />)}
          </fieldset>
        </div>
      </form>
      {autofill && <AutofillSource userId={userId} close={() => setAutofill(false)} />}
    </>
  );
}

export function ProfilePage() {
  const { user } = useAuth();
  return <ProfileEditor key={user.userId} userId={user.userId} />;
}
