import { useId, useLayoutEffect, useRef, useState } from "react";
import { Download, Ellipsis, FileText, History, Plus, Sparkles, Star, Trash2 } from "lucide-react";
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

function ResumeActions({ resume, busy, action }) {
  const [open, setOpen] = useState(false);
  const container = useRef(null);
  const trigger = useRef(null);
  const panel = useRef(null);
  const id = useId();

  useLayoutEffect(() => {
    if (!open) return;
    const popup = panel.current;
    const bounds = popup.getBoundingClientRect();
    const above = trigger.current.getBoundingClientRect().top;
    if (bounds.bottom > window.innerHeight - 12 && above > bounds.height + 100) {
      popup.classList.add("resume-options--above");
    } else if (bounds.bottom > window.innerHeight - 12) {
      popup.scrollIntoView?.({ block: "nearest" });
    }

    function dismiss(event) {
      if (!container.current?.contains(event.target)) setOpen(false);
    }
    document.addEventListener("pointerdown", dismiss);
    document.addEventListener("focusin", dismiss);
    return () => {
      document.removeEventListener("pointerdown", dismiss);
      document.removeEventListener("focusin", dismiss);
    };
  }, [open]);

  function close() {
    setOpen(false);
    trigger.current?.focus({ preventScroll: true });
  }

  function run(type) {
    close();
    action(type, resume);
  }

  return (
    <div className="resume-more" ref={container} onKeyDown={(event) => {
      if (event.key === "Escape" && open) {
        event.preventDefault();
        close();
      }
    }}>
      <button className="resume-icon-button" type="button" ref={trigger} disabled={busy}
        aria-expanded={open} aria-controls={open ? id : undefined} aria-label={"More actions for " + resume.displayName}
        title="More actions" onClick={(event) => {
          event.currentTarget.focus({ preventScroll: true });
          setOpen(!open);
        }}><Ellipsis size={20} aria-hidden="true" /></button>
      {open && (
        <div id={id} ref={panel} className="resume-options" role="group" aria-label={"Actions for " + resume.displayName}>
          <button type="button" disabled={busy} onClick={() => run("upload")}><Plus {...icon} /> Upload new version</button>
          {!resume.preferred && <button type="button" disabled={busy} onClick={() => run("default")}><Star {...icon} /> Set as default</button>}
          <button className="resume-remove" type="button" disabled={busy} onClick={() => run("delete")}><Trash2 {...icon} /> Delete</button>
        </div>
      )}
    </div>
  );
}

export function ResumeRow({ resume, busy, action, retry }) {
  const current = resume.versions?.[0];
  const pending = resume.deletionPending;
  const count = resume.versions?.length ?? 0;
  const versionLabel = count === 1 ? "1 version" : count + " versions";
  const format = current && fileFormat(current.contentType);
  return (
    <li className="resume-row" aria-labelledby={"resume-title-" + resume.id}>
      <div className="resume-file-icon" aria-hidden="true">
        <FileText size={27} strokeWidth={1.5} />
        {format && <span>{format}</span>}
      </div>
      <div className="resume-identity">
        <div className="resume-row__name">
          <h3 id={"resume-title-" + resume.id}>{resume.displayName}</h3>
          {resume.preferred && <span className="resume-pill"><Star size={12} fill="currentColor" aria-hidden="true" /> Default</span>}
          {pending && <span className="resume-pill">Deletion pending</span>}
        </div>
        {current && <div className="resume-meta">
          {current.originalFilename !== resume.displayName && <span className="resume-filename">{current.originalFilename}</span>}
          <span>{format} · {fileSize(current.sizeBytes)}</span>
          <span>Version {current.versionNumber}</span>
          <time dateTime={current.uploadedAt}>{uploadDate(current.uploadedAt)}</time>
        </div>}
        {!current && !pending && <div className="resume-missing">
          File details unavailable. <button type="button" className="resume-retry"
            disabled={busy} onClick={retry}>Retry</button>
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
            {current && <>
              <Button variant="ghost" size="sm" disabled={busy} className="resume-history-trigger" title="Version history"
                aria-label={"Version history, " + versionLabel} onClick={() => action("history", resume)}>
                <History {...icon} />
                <span className="resume-version-count">{versionLabel}</span>
              </Button>
              {canExtract(current) && <Button variant="secondary" size="sm" disabled={busy}
                onClick={() => action("extract", resume, current)}><Sparkles {...icon} /> Extract with AI</Button>}
              <Button variant="ghost" size="sm" disabled={busy} className="resume-download" title="Download" aria-label="Download"
                onClick={() => action("download", resume, current)}><Download size={18} aria-hidden="true" /></Button>
            </>}
            <ResumeActions resume={resume} busy={busy} action={action} />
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
