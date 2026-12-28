import { Link, useParams } from "react-router-dom";
import { useCallback } from "react";
import { fileFormat, fileSize, uploadDate } from "../resumes/resumeFiles.js";
import { getResume } from "../resumes/resumeApi.js";
import { RequestState } from "./ApplicationState.jsx";
import { useApplication } from "./useApplication.js";

export function FileSummary({ file }) {
  return <div className="submission-file">
    <strong>{file.originalFilename}</strong>
    <p>Version {file.versionNumber} · {fileFormat(file.contentType)} · {fileSize(file.sizeBytes)}
      {file.uploadedAt && " · Uploaded " + uploadDate(file.uploadedAt)}</p>
  </div>;
}

export function ResumeChoice({ resume, selected, choose, refresh }) {
  const load = useCallback(signal => getResume(resume.id, signal), [resume.id]);
  const { data, error, reload } = useApplication(load);
  if (!data) return <RequestState error={error} retry={reload} label="Loading versions"
    missing={<button type="button" onClick={refresh}>Resume unavailable. Refresh library</button>} />;
  if (data.resume.deletionPending || !data.versions.length) return <p role="status">Choose another resume. No versions available.</p>;
  return <fieldset className="submission-versions">
    <legend>Select a version of {resume.displayName}</legend>
    {data.versions.map(version => <label key={version.id}>
      <input type="radio" name="version" checked={selected?.id === version.id} onChange={() => choose(version)}
        aria-label={`Version ${version.versionNumber} · ${version.originalFilename}`} />
      <FileSummary file={version} />
    </label>)}
  </fieldset>;
}

export function ResumeLibrary({ resumes, selected, select, choose, refresh }) {
  const { jobId } = useParams();
  if (!resumes.length) return <p>Upload a PDF or DOCX to get started. <Link to="/applicant/resumes" state={{ applyJob: jobId }}>Upload a resume</Link></p>;
  return <>
    <label>Resume
      <select value={selected.resume?.id ?? ""} onChange={event => select(
        resumes.find(resume => resume.id === event.target.value))}>
        <option value="">Choose a resume</option>
        {resumes.map(resume => <option key={resume.id} value={resume.id}>{resume.displayName}</option>)}
      </select>
    </label>
    {selected.resume && <ResumeChoice key={selected.resume.id} resume={selected.resume} selected={selected.version}
      choose={choose} refresh={refresh} />}
  </>;
}
