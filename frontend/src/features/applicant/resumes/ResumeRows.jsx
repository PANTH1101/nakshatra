import { Download, FileText, History, Plus, Sparkles, Star, Trash2 } from "lucide-react";
import { Button } from "../../../components/index.js";
import { fileFormat, fileSize, uploadDate } from "./resumeFiles.js";
import { canExtract } from "./parsing/parsingModel.js";

const icon = { size: 16, strokeWidth: 1.75, "aria-hidden": true };

export function VersionDetails({ version }) {
  return (
    <>
      <span className="resume-filename">{version.originalFilename}</span>
      <span>{fileFormat(version.contentType)} · {fileSize(version.sizeBytes)}</span>
      <time dateTime={version.uploadedAt}>{uploadDate(version.uploadedAt)}</time>
    </>
  );
}

export function ResumeRow({ resume, busy, action, retry }) {
  const current = resume.versions?.[0];
  const pending = resume.deletionPending;
  return (
    <li className="resume-row">
      <div className="resume-row__top">
        <div className="resume-file-icon"><FileText size={22} strokeWidth={1.5} aria-hidden="true" /></div>
        <div className="resume-row__body">
          <div className="resume-row__name">
            <h3>{resume.displayName}</h3>
            {resume.preferred && <span className="resume-pill"><Star size={12} aria-hidden="true" /> Default</span>}
            {pending && <span className="resume-pill">Deletion pending</span>}
          </div>
          {current && <div className="resume-meta"><VersionDetails version={current} /></div>}
          {!resume.versions && <span className="resume-muted">File details unavailable. <button type="button"
            className="resume-retry" disabled={busy} onClick={retry}>Retry</button></span>}
        </div>
        {current && <div className="resume-versions">
          <strong>Version {current.versionNumber}</strong>
          <span>{resume.versions.length} {resume.versions.length === 1 ? "version" : "versions"}</span>
        </div>}
      </div>
      <div className="resume-row__actions">
        {pending ? (
          <>
            <span className="resume-muted">Resume cleanup needs to finish.</span>
            <Button variant="secondary" size="sm" disabled={busy} onClick={() => action("delete", resume)}>
              <Trash2 {...icon} /> Retry deletion
            </Button>
          </>
        ) : (
          <>
            {canExtract(current) && <Button variant="secondary" size="sm" disabled={busy}
              onClick={() => action("extract", resume, current)}><Sparkles {...icon} /> Extract with AI</Button>}
            <Button variant="secondary" size="sm" disabled={busy || !current}
              onClick={() => action("download", resume, current)}><Download {...icon} /> Download</Button>
            <Button variant="ghost" size="sm" disabled={busy || !current}
              onClick={() => action("history", resume)}><History {...icon} /> Version history</Button>
            <Button variant="ghost" size="sm" disabled={busy}
              onClick={() => action("upload", resume)}><Plus {...icon} /> Upload new version</Button>
            {!resume.preferred && <Button variant="ghost" size="sm" disabled={busy}
              onClick={() => action("default", resume)}><Star {...icon} /> Set as default</Button>}
            <Button variant="ghost" size="sm" disabled={busy}
              onClick={() => action("delete", resume)}><Trash2 {...icon} /> Delete</Button>
          </>
        )}
      </div>
    </li>
  );
}

export function VersionHistory({ resume, busy, download, extract }) {
  return (
    <ol className="resume-history">
      {resume.versions.map((version, index) => (
        <li key={version.id}>
          <div>
            <strong>Version {version.versionNumber}</strong>
            {index === 0 && <span className="resume-pill">Current</span>}
            <div className="resume-meta"><VersionDetails version={version} /></div>
          </div>
          <div className="resume-history-actions">
            {canExtract(version) && <Button variant="secondary" size="sm" disabled={busy} onClick={() => extract(version)}
              aria-label={"Extract with AI from version " + version.versionNumber}><Sparkles {...icon} /> Extract with AI</Button>}
            <Button variant="secondary" size="sm" disabled={busy} onClick={() => download(version)}
              aria-label={"Download version " + version.versionNumber}><Download {...icon} /> Download</Button>
          </div>
        </li>
      ))}
    </ol>
  );
}
