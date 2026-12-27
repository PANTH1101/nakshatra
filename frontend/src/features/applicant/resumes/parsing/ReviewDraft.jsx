import { useEffect, useState } from "react";
import { useBlocker } from "react-router-dom";
import { Alert, Button, Input, Modal } from "../../../../components/index.js";
import { skillError } from "../../profile/profileModel.js";
import { buildConfirmation, newExtractedFields, plural, reviewValues, scalars } from "./parsingModel.js";

function Selection({ checked, change, name }) {
  return <label className="parse-check narrow"><input type="checkbox" checked={checked}
    onChange={(event) => change(event.target.checked)} /> {name}</label>;
}

function CollectionEditor({ group, rows, current, edit, errors }) {
  const [skill, setSkill] = useState("");
  const [issue, setIssue] = useState("");
  const isSkills = group.key === "skills";
  const limit = isSkills ? 100 : 50;
  const fields = group.fields ?? [];
  const addLabel = isSkills ? "Add skill" : "Add " + group.item;
  const removable = (index) => rows.filter((_, i) => i !== index);

  function add(event) {
    event?.preventDefault();
    if (!isSkills) { edit([...rows, {}]); return; }
    const error = skillError(skill, rows);
    if (error) { setIssue(error); return; }
    edit([...rows, skill.trim()]);
    setSkill("");
    setIssue("");
  }

  function copyCurrent() {
    const matches = (item) => isSkills
      ? rows.some((row) => row.toLowerCase() === item.toLowerCase())
      : rows.some((row) => fields.every(({ name }) => (row[name] ?? "") === (item[name] ?? "")));
    const additions = current.filter((item) => !matches(item));
    if (rows.length + additions.length > limit) {
      setIssue("Remove entries before adding your current profile values.");
      return;
    }
    setIssue("");
    edit([...rows, ...additions]);
  }

  return <div className="parse-edit">
    {isSkills ? (
      <>
        {rows.length > 0 && <ul className="profile-tags">{rows.map((row, index) => (
          <li key={index}>{row}
            <button type="button" aria-label={"Remove " + row} onClick={() => edit(removable(index))}>×</button>
          </li>
        ))}</ul>}
        <Input label="New skill" value={skill} error={issue || errors.skills}
          onChange={(event) => { setSkill(event.target.value); setIssue(""); }}
          onKeyDown={(event) => {
            if (event.key === "Enter" && !event.nativeEvent.isComposing) add(event);
          }} />
      </>
    ) : rows.map((row, index) => (
      <fieldset key={index} className="parse-entry">
        <legend>{group.title} {index + 1}</legend>
        <div className="parse-fields">{fields.map(({ name, label, multiline, type, required }) => (
          <Input key={name} label={label} required={required} type={type} multiline={multiline}
            value={row[name] ?? ""} error={errors[group.key + "[" + index + "]." + name]}
            onChange={(event) => edit(rows.map((item, i) => i === index ? { ...item, [name]: event.target.value } : item))} />
        ))}</div>
        <Button variant="ghost" size="sm" onClick={() => edit(removable(index))}
          aria-label={"Remove " + group.item + " " + (index + 1)}>Remove</Button>
      </fieldset>
    ))}
    {!rows.length && <p className="parse-muted">No proposed entries.</p>}
    {issue && !isSkills && <Alert variant="danger">{issue}</Alert>}
    <div className="parse-actions">
      <Button variant="secondary" size="sm" disabled={rows.length >= limit} onClick={() => add()}>{addLabel}</Button>
      {current.length > 0 && <Button variant="ghost" size="sm" onClick={copyCurrent}>Add current entries</Button>}
    </div>
  </div>;
}

function CurrentCollection({ rows, fields }) {
  if (!rows.length) return <p className="parse-muted">No current entries.</p>;
  return <ul className="parse-current-list">{rows.map((row, index) => (
    <li key={index}>{fields ? (
      <dl>{fields.filter(({ name }) => row[name]).map(({ name, label }) => (
        <div key={name}><dt>{label}</dt><dd>{row[name]}</dd></div>
      ))}</dl>
    ) : row}</li>
  ))}</ul>;
}

const warningLabels = {
  FULL_NAME: "Full name", PHONE_NUMBER: "Phone number", LOCATION: "Location", SUMMARY: "Professional summary",
  LINKEDIN_URL: "LinkedIn URL", GITHUB_URL: "GitHub URL", PORTFOLIO_URL: "Portfolio URL", SKILLS: "Skills",
  INSTITUTION: "Education entry", DEGREE: "Degree", FIELD_OF_STUDY: "Field of study",
  EDUCATION_START_DATE: "Education start date", EDUCATION_END_DATE: "Education end date",
  EMPLOYER: "Work experience entry", TITLE: "Job title", WORK_DESCRIPTION: "Work description",
  WORK_START_DATE: "Work start date", WORK_END_DATE: "Work end date", PROJECT_NAME: "Project entry",
  PROJECT_DESCRIPTION: "Project description", PROJECT_URL: "Project URL",
};
const warningActions = {
  FIELD_OMITTED: "Left blank because the extracted value did not meet profile requirements.",
  ENTRY_OMITTED: "One or more entries could not be imported. You can add the correct details below.",
  HTTPS_ADDED: "HTTPS was added to an extracted link. Check that it points to the intended page.",
  PHONE_EXTENSION_OMITTED: "The base number was kept and the extension was omitted. Review the number before importing.",
};

function CandidateWarnings({ warnings = [] }) {
  const messages = new Set(warnings.flatMap(({ field, action }) =>
    Object.hasOwn(warningLabels, field) && Object.hasOwn(warningActions, action)
      ? [warningLabels[field] + " — " + warningActions[action]] : [],
  ));
  if (!messages.size) return null;
  return <Alert variant="warning" title="Review extraction adjustments">
    <ul>{[...messages].map((message) => <li key={message}>{message}</li>)}</ul>
  </Alert>;
}

export function ReviewDraft({ job, current, confirm, discard, busy, conflict, serverError }) {
  const [draft, setDraft] = useState(() => reviewValues(job.candidateDraft));
  const [selected, setSelected] = useState({});
  const [dirty, setDirty] = useState(false);
  const [errors, setErrors] = useState({});
  const [clear, setClear] = useState(null);
  const selectedCount = Object.values(selected).filter(Boolean).length;
  const unselectedNew = newExtractedFields(reviewValues(job.candidateDraft), draft, current)
    .filter((name) => !selected[name]);
  const guard = dirty || selectedCount > 0;

  useBlocker(({ nextLocation }) => nextLocation.pathname !== "/login" &&
    (busy || (guard && !window.confirm("Leave this review and discard your unsaved edits?"))));
  useEffect(() => {
    if (!guard && !busy) return;
    function warn(event) { event.preventDefault(); event.returnValue = true; }
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [guard, busy]);

  function edit(key, value) {
    setDirty(true);
    setDraft((previous) => ({ ...previous, [key]: value }));
    setErrors((previous) => Object.fromEntries(
      Object.entries(previous).filter(([name]) => name !== key && !name.startsWith(key + "[")),
    ));
  }

  function select(key, value) {
    setSelected((previous) => ({ ...previous, [key]: value }));
    if (!value) setErrors((previous) => Object.fromEntries(
      Object.entries(previous).filter(([name]) => name !== key && !name.startsWith(key + "[")),
    ));
  }

  function submit(event) {
    event.preventDefault();
    if (!selectedCount || busy || conflict) return;
    const { data, errors: issues } = buildConfirmation(draft, selected, job.profileRevision);
    setErrors(issues);
    if (Object.keys(issues).length) {
      const form = event.currentTarget;
      requestAnimationFrame(() => form.querySelector('[aria-invalid="true"]')?.focus());
      return;
    }
    const emptyGroups = plural.filter(({ key }) => selected[key] && !draft[key].length);
    if (emptyGroups.length) {
      setClear({ data, titles: emptyGroups.map(({ title }) => title) });
      return;
    }
    confirm(data);
  }

  return (
    <form noValidate className="parse-review" onSubmit={submit}>
      <p>Select the fields you want to update. You can edit each proposed value before saving.</p>
      <CandidateWarnings warnings={job.candidateDraft.warnings} />
      {unselectedNew.length > 0 && <div className="parse-actions">
        <Button variant="secondary" disabled={busy || conflict}
          onClick={() => setSelected((previous) => ({
            ...previous, ...Object.fromEntries(unselectedNew.map((name) => [name, true])),
          }))}>Select new information</Button>
        <span className="parse-muted">Only selects valid suggestions for empty profile fields and sections.</span>
      </div>}
      {conflict && <Alert variant="warning" title="Your profile changed">
        Your edits are still here. This draft was prepared against an older profile. Discard it and start a new extraction to apply changes.
      </Alert>}
      {serverError && <Alert variant="danger">{serverError}</Alert>}
      <nav className="draft-navigation" aria-label="Review navigation">
        <label htmlFor="review-jump">Review by section</label>
        <select id="review-jump" value="" onChange={(event) => {
          const heading = document.getElementById("parse-" + event.target.value);
          heading?.focus({ preventScroll: true });
          heading?.scrollIntoView?.({ block: "start" });
        }}>
          <option value="" disabled>Jump to a field</option>
          {scalars.map(({ name, label }) => <option key={name} value={name}>{label}</option>)}
          {plural.map(({ key, title }) => <option key={key} value={key}>{title}</option>)}
        </select>
        <button type="button" className="review-jump-end" onClick={() => {
          const actions = document.getElementById("review-actions");
          actions.focus({ preventScroll: true });
          actions.scrollIntoView?.({ block: "end" });
        }}>Review actions</button>
      </nav>
      <fieldset disabled={busy} className="parse-sections">
        <legend className="parse-hidden">Profile fields</legend>
        {scalars.map(({ name, label, type, multiline }) => (
          <section key={name} className="parse-section" aria-labelledby={"parse-" + name}>
            <div className="parse-section-heading">
              <h2 tabIndex={-1} id={"parse-" + name}>{label}</h2>
              <Selection checked={Boolean(selected[name])} change={(checked) => select(name, checked)} name={"Update " + label} />
            </div>
            <div className="parse-compare">
              <div className="parse-current"><h3>Current profile</h3><p>{current[name] || "No current value."}</p></div>
              <Input label={"Proposed " + label} value={draft[name]} type={type} multiline={multiline}
                error={errors[name]} onChange={(event) => edit(name, event.target.value)} />
            </div>
          </section>
        ))}
        {plural.map((group) => (
          <section key={group.key} className="parse-section" aria-labelledby={"parse-" + group.key}>
            <div className="parse-section-heading">
              <h2 tabIndex={-1} id={"parse-" + group.key}>{group.title}</h2>
              <Selection checked={Boolean(selected[group.key])} change={(checked) => select(group.key, checked)} name={"Replace " + group.title} />
            </div>
            <p className="parse-muted">Selecting this section replaces every current entry. Add current entries to combine them with your draft.</p>
            <div className="parse-compare">
              <div className="parse-current"><h3>Current profile</h3>
                <CurrentCollection rows={current[group.key] ?? []} fields={group.fields} /></div>
              <div><h3>Proposed entries</h3>
                <CollectionEditor group={group} rows={draft[group.key]} current={current[group.key] ?? []}
                  edit={(value) => edit(group.key, value)} errors={errors} />
              </div>
            </div>
          </section>
        ))}
      </fieldset>
      <div className="parse-review-bar" id="review-actions" tabIndex={-1} role="group" aria-label="Confirmation controls">
        <span className="parse-muted review-count" role="status">{selectedCount} selected</span>
        <Button variant="ghost" disabled={busy} onClick={discard}>Discard draft</Button>
        <Button type="submit" isLoading={busy} disabled={!selectedCount || conflict}>Confirm selected fields{selectedCount ? " (" + selectedCount + ")" : ""}</Button>
      </div>
      {clear && <Modal isOpen title="Clear selected collections?" onClose={() => setClear(null)} footer={<>
        <Button variant="secondary" onClick={() => setClear(null)}>Cancel</Button>
        <Button variant="danger" onClick={() => { confirm(clear.data); setClear(null); }}>Clear and confirm</Button>
      </>}>
        <p>All current entries in these selected sections will be removed when you confirm.</p>
        <ul>{clear.titles.map((title) => <li key={title}>{title}</li>)}</ul>
      </Modal>}
    </form>
  );
}
