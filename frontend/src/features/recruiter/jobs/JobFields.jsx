import { Plus, X } from "lucide-react";
import { Button, Input } from "../../../components/index.js";
import { useElapsedDeadline } from "./useJobs.js";
import { employment, limits, periods, skillIssue, workplaces } from "./jobModel.js";

function Choice({ label, id, choices, error, ...props }) {
  return <div className="nk-field">
    <label className="nk-field__label" htmlFor={id}>{label}</label>
    <select {...props} id={id} className={"nk-field__input" + (error ? " nk-field__input--error" : "")}
      aria-invalid={!!error} aria-describedby={error ? id + "-error" : undefined}>
      <option value="">Select…</option>
      {Object.entries(choices).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
    </select>
    {error && <p id={id + "-error"} className="nk-field__error" role="alert">{error}</p>}
  </div>;
}

function Section({ title, hint, children }) {
  return <section className="job-section">
    <div><h2>{title}</h2>{hint && <p>{hint}</p>}</div>
    <div className="job-fields">{children}</div>
  </section>;
}

function Skills({ values, edit, setErrors, ...input }) {
  const skills = values.requiredSkills;
  function add() {
    const issue = skillIssue(skills, values.skill);
    if (issue) setErrors(current => ({ ...current, skill: issue }));
    else edit({ requiredSkills: [...skills, values.skill.trim()], skill: "" });
    document.getElementById(input.id)?.focus();
  }
  return <div className="job-full">
    <div className="job-add">
      <Input {...input} label="Required skills" placeholder="Enter a skill" maxLength={80}
        onKeyDown={event => {
          if (event.key === "Enter" && !event.nativeEvent.isComposing) {
            event.preventDefault();
            add();
          }
        }} />
      <Button variant="secondary" onClick={add}><Plus size={16} aria-hidden="true" />Add skill</Button>
    </div>
    <p className="nk-field__hint">Press Enter to add a skill. {skills.length} of 20 added.</p>
    {skills.length > 0 && <ul className="job-skills">
      {skills.map(skill => <li key={skill}>
        {skill}
        <button type="button" aria-label={"Remove " + skill} onClick={() => {
          edit({ requiredSkills: skills.filter(value => value !== skill), skill: values.skill });
          document.getElementById(input.id)?.focus();
        }}><X aria-hidden="true" size={15} /></button>
      </li>)}
    </ul>}
  </div>;
}

export function JobFields({ values, job, errors, edit, setErrors }) {
  function field(key) {
    return {
      id: key, value: values[key], error: errors[key], maxLength: limits[key],
      onChange: event => edit({ [key]: event.target.value }),
    };
  }
  const locked = useElapsedDeadline(job);
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  return <>
    <Section title="Basic information" hint={job?.status === "PUBLISHED"
      ? "Saved changes appear on the published listing."
      : "Only the job title is required to save a draft."}>
      <Input {...field("title")} label="Job title" required placeholder="e.g. Product designer" />
      <Input {...field("companyDisplayName")} label="Company display name" />
      <Input {...field("description")} label="Job description" className="job-full" multiline rows={5}
        placeholder="Describe the role, team and impact." />
    </Section>
    <Section title="Employment details" hint="Include a location for on-site and hybrid roles before publishing.">
      <Choice {...field("employmentType")} label="Employment type" choices={employment} />
      <Choice {...field("workplaceType")} label="Workplace type" choices={workplaces} />
      <Input {...field("location")} label="Location" placeholder="City or region" />
      <Input {...field("vacancies")} label="Vacancies" inputMode="numeric" placeholder="1–1,000" />
    </Section>
    <Section title="Candidate requirements" hint="Specify experience in months. Either end of the range can be left open.">
      <Skills {...field("skill")} values={values} edit={edit} setErrors={setErrors} />
      <Input {...field("minExperienceMonths")} label="Minimum experience (months)" inputMode="numeric" />
      <Input {...field("maxExperienceMonths")} label="Maximum experience (months)" inputMode="numeric" />
      <Input {...field("responsibilities")} label="Responsibilities" className="job-full" multiline rows={4} />
      <Input {...field("qualifications")} label="Qualifications" className="job-full" multiline rows={4} />
    </Section>
    <Section title="Compensation" hint="Optional. Fill in all four fields to include a salary range.">
      <Input {...field("min")} label="Minimum salary" inputMode="decimal" />
      <Input {...field("max")} label="Maximum salary" inputMode="decimal" />
      <Input {...field("currency")} label="Currency" maxLength={3} placeholder="e.g. INR" />
      <Choice {...field("period")} label="Salary period" choices={periods} />
    </Section>
    <Section title="Application settings" hint={locked ? "The deadline has passed. The job remains published and its deadline is fixed." :
      job?.status === "PUBLISHED" ? "You can extend or remove a future deadline." : "Leave blank for no deadline."}>
      <Input {...field("applicationDeadline")} type="datetime-local" step="1" readOnly={locked}
        label="Application deadline" className="job-full" hint={"Local time · " + zone} />
    </Section>
  </>;
}
