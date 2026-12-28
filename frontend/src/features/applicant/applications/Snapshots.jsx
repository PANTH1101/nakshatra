import { DateTime } from "./ApplicationState.jsx";
import { employment, workplaces, periods } from "../../recruiter/jobs/jobModel.js";

function Text({ value }) {
  const blocks = [];
  for (const line of value.split(/\r?\n/)) {
    const match = line.match(/^\s*(?:[•‣]|[-*]\s+)\s*(\S.*)$/u);
    const list = !!match;
    if (blocks.at(-1)?.list !== list) blocks.push({ list, lines: [] });
    blocks.at(-1).lines.push(match ? match[1] : line);
  }
  return blocks.map(({ list, lines }, index) => list
    ? <ul key={index}>{lines.map((line, i) => <li key={i}>{line}</li>)}</ul>
    : <p key={index}>{lines.join("\n").trim()}</p>);
}

function Sections({ fields }) {
  return fields.map(([label, value]) => value?.trim() && <div key={label}>
    <h3>{label}</h3><Text value={value} />
  </div>);
}

function Entries({ label, entries, title }) {
  if (!entries?.length) return null;
  return <div><h3>{label}</h3>
    {entries.map((item, index) => <div className="submission-entry" key={index}>
      <strong>{title(item).filter(Boolean).join(" · ")}</strong>
      <p>{[item.startDate, item.endDate].filter(Boolean).join(" – ")}</p>
      {item.description && <Text value={item.description} />}
      {item.url && <p>{item.url}</p>}
    </div>)}
  </div>;
}

export function ProfileSnapshot({ profile }) {
  if (!profile) return <p>Protected profile details are no longer available.</p>;
  return <div className="submission-copy">
    <strong>{profile.fullName}</strong>
    {profile.headline && <p>{profile.headline}</p>}
    {profile.summary && <Text value={profile.summary} />}
    {profile.skills?.length > 0 && <div><h3>Skills</h3><p>{profile.skills.join(", ")}</p></div>}
    <Entries label="Experience" entries={profile.workExperience} title={v => [v.title, v.employer]} />
    <Entries label="Education" entries={profile.education} title={v => [v.degree, v.fieldOfStudy, v.institution]} />
    <Entries label="Projects" entries={profile.projects} title={v => [v.name]} />
    <Sections fields={[["LinkedIn", profile.linkedinUrl], ["GitHub", profile.githubUrl], ["Portfolio", profile.portfolioUrl]]} />
  </div>;
}

export function ListingSnapshot({ job }) {
  const salary = job.salary;
  const range = [job.minExperienceMonths, job.maxExperienceMonths];
  const experience = range[0] == null ? range[1] != null && "Up to " + range[1]
    : range[1] == null ? range[0] + "+" : [...new Set(range)].join("–");
  return <div className="submission-copy">
    <p>{[job.location, workplaces[job.workplaceType], employment[job.employmentType]].filter(Boolean).join(" · ")}</p>
    <p>{[experience !== false && experience + " months of experience",
      salary && [salary.currency, [...new Set([salary.min, salary.max])].join(" – "), periods[salary.period]].join(" "),
      job.vacancies && "Vacancies: " + job.vacancies].filter(Boolean).join(" · ")}</p>
    {job.publishedAt && <p>Published <DateTime value={job.publishedAt} /></p>}
    {job.applicationDeadline && <p>Deadline <DateTime value={job.applicationDeadline} /></p>}
    <Sections fields={[["Description", job.description], ["Responsibilities", job.responsibilities],
      ["Qualifications", job.qualifications]]} />
    {job.requiredSkills?.length > 0 && <div><h3>Required skills</h3><p>{job.requiredSkills.join(", ")}</p></div>}
  </div>;
}
