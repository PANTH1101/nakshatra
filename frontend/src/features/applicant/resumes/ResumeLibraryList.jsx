import { useRef, useState } from "react";
import { ArrowDownToLine, ArrowUpDown, ChevronDown, Search, Star, X } from "lucide-react";
import { Button } from "../../../components/index.js";
import { ResumeRow } from "./ResumeRows.jsx";
import { fileFormat, fileSize, uploadDate } from "./resumeFiles.js";

function DefaultResume({ resume, action, busy, retry }) {
  const current = resume?.versions?.[0];
  const pending = resume?.deletionPending;
  let description = "Choose “Set as default” from the More actions menu next to a resume.";
  if (pending) {
    description = "Deletion pending. Retry deletion in the list below.";
  } else if (current) {
    description = (
      <>
        {fileFormat(current.contentType)} · {fileSize(current.sizeBytes)} · Version {current.versionNumber}
        {" · "}<time dateTime={current.uploadedAt}>{uploadDate(current.uploadedAt)}</time>
      </>
    );
  } else if (resume) {
    description = "File details unavailable.";
  }
  return (
    <section className="resume-feature" aria-labelledby="resume-default-title">
      <img src="/images/resume-folder.webp" width="650" height="433" alt="" />
      <div>
        <h2 id="resume-default-title"><Star size={14} fill="currentColor" aria-hidden="true" /> Default resume</h2>
        <strong>{resume?.displayName ?? "No default selected"}</strong>
        <p>{description}</p>
      </div>
      {resume && !pending && (current ? (
        <Button variant="secondary" disabled={busy} onClick={() => action("download", resume, current)}>
          <ArrowDownToLine size={17} aria-hidden="true" /> Download default
        </Button>
      ) : <Button variant="secondary" disabled={busy} onClick={retry}>Retry details</Button>)}
    </section>
  );
}

const orderBy = {
  recent: (a, b) => (Date.parse(b.versions?.[0]?.uploadedAt) || 0) - (Date.parse(a.versions?.[0]?.uploadedAt) || 0),
  name: (a, b) => a.displayName.localeCompare(b.displayName, undefined, { sensitivity: "base", numeric: true }),
  versions: (a, b) => (b.versions?.length ?? 0) - (a.versions?.length ?? 0),
};

export function ResumeLibraryList({ rows, busy, action, retry }) {
  const input = useRef(null);
  const [search, setSearch] = useState("");
  const [sort, setSort] = useState("recent");
  const term = search.trim().toLowerCase();
  const results = rows.filter((row) =>
    !term || row.displayName.toLowerCase().includes(term) ||
    row.versions?.some((version) => version.originalFilename?.toLowerCase().includes(term))
  ).sort(orderBy[sort]);

  return (
    <>
      <DefaultResume resume={rows.find((row) => row.preferred)} action={action} busy={busy} retry={retry} />
      <section aria-labelledby="resume-list-heading">
        <div className="resume-tools">
          <h2 id="resume-list-heading">Uploaded resumes <span>{rows.length}</span></h2>
          <div className="resume-filters">
            <div className="resume-search">
              <Search size={17} aria-hidden="true" />
              <input ref={input} type="search" aria-label="Search resumes by name or filename" placeholder="Search resumes"
                value={search} onChange={(event) => setSearch(event.target.value)} />
              {search && <button type="button" aria-label="Clear search" onClick={() => {
                input.current.focus();
                setSearch("");
              }}><X size={16} aria-hidden="true" /></button>}
            </div>
            <label className="resume-sort" title="Sort resumes">
              <ArrowUpDown size={16} aria-hidden="true" />
              <select aria-label="Sort resumes" value={sort} onChange={(event) => setSort(event.target.value)}>
                <option value="recent">Newest first</option>
                <option value="name">Name A–Z</option>
                <option value="versions">Most versions</option>
              </select>
              <ChevronDown size={16} aria-hidden="true" />
            </label>
          </div>
        </div>
        <p className="nk-sr-only" role="status">{term && results.length + " of " + rows.length + " resumes shown"}</p>
        {busy && <p className="resume-muted" role="status">Working…</p>}
        {results.length ? (
          <ul className="resume-list">
            {results.map((resume) => <ResumeRow key={resume.id} resume={resume} busy={busy} action={action} retry={retry} />)}
          </ul>
        ) : <p className="resume-no-match">No matching resumes. Try another name or clear the search.</p>}
      </section>
    </>
  );
}
