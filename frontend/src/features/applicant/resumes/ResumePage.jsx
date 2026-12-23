import { useEffect, useRef, useState } from "react";
import { useBlocker, useNavigate } from "react-router-dom";
import { FileText, Plus } from "lucide-react";
import { useAuth } from "../../../app/useAuth.js";
import { Alert, Button, EmptyState, Modal } from "../../../components/index.js";
import { normalizeApiError } from "../../../services/errorNormalizer.js";
import { deleteResume, downloadResumeVersion, getResume, saveDownload, setDefaultResume,
  uploadResume, uploadResumeVersion } from "./resumeApi.js";
import { validateResumeDisplayName, validateResumeFile, withResumeType } from "./resumeFiles.js";
import { ResumeUploadDialog } from "./ResumeUploadDialog.jsx";
import { ResumeRow, VersionHistory } from "./ResumeRows.jsx";
import { useResumeLibrary } from "./useResumeLibrary.js";
import { extractionUrl, rememberedJob } from "./parsing/parsingModel.js";
import "./ResumePage.css";

function LoadingResumes() {
  return (
    <div className="resume-skeletons" role="status" aria-label="Loading resumes">
      {[0, 1].map((row) => <div key={row} className="resume-skeleton" aria-hidden="true">
        <span /><div><span /><span /></div>
      </div>)}
    </div>
  );
}

function ResumeLibrary({ userId }) {
  const navigate = useNavigate();
  const { rows, setRows, loadError, reload } = useResumeLibrary();
  const [dialog, setDialog] = useState(null);
  const [feedback, setFeedback] = useState(null);
  const [busy, setBusy] = useState(false);
  const [file, setFile] = useState(null);
  const [displayName, setDisplayName] = useState("");
  const [errors, setErrors] = useState({});
  const lifetime = useRef(null);
  const pending = useRef(false);
  const hasDraft = dialog?.type === "upload" && Boolean(file || displayName);
  const guard = hasDraft || busy;

  useEffect(() => {
    const controller = new AbortController();
    lifetime.current = controller;
    return () => controller.abort();
  }, []);

  useBlocker(({ currentLocation, nextLocation }) =>
    guard && nextLocation.pathname !== "/login" && nextLocation.pathname !== currentLocation.pathname &&
    (busy || !window.confirm("Leave this page and discard the selected upload?")));

  useEffect(() => {
    if (!guard) return;
    function warn(event) {
      event.preventDefault();
      event.returnValue = true;
    }
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [guard]);

  function close() {
    if (pending.current || (hasDraft && !window.confirm("Discard the selected upload?"))) return;
    setDialog(null);
    setFeedback(null);
  }

  async function perform(task, success, { dismiss = false, profileHelp = false, onError } = {}) {
    if (pending.current) return;
    const { signal } = lifetime.current;
    pending.current = true;
    setBusy(true);
    setFeedback(null);
    try {
      await task(signal);
      if (signal.aborted) return;
      if (dismiss) setDialog(null);
      if (success) setFeedback({ variant: "success", message: success });
    } catch (error) {
      if (signal.aborted) return;
      await onError?.(signal);
      if (signal.aborted) return;
      const issue = normalizeApiError(error);
      setFeedback({ variant: "danger", message: issue.message, profileRequired: profileHelp && issue.status === 404 });
    } finally {
      pending.current = false;
      if (!signal.aborted) setBusy(false);
    }
  }

  function download(resume, version) {
    return perform(async (signal) => {
      const result = await downloadResumeVersion(resume.id, version, signal);
      if (!signal.aborted) saveDownload(result);
    });
  }

  function action(type, resume, version) {
    if (type === "download") return download(resume, version);
    if (type === "extract") {
      navigate(extractionUrl(resume.id, version.id, rememberedJob(userId, resume.id, version.id)));
      return;
    }
    if (type === "default") {
      return perform(async (signal) => {
        await setDefaultResume(resume.id, signal);
        if (!signal.aborted) setRows((previous) => previous.map((row) => ({
          ...row, preferred: row.id === resume.id,
        })));
      }, "Default resume updated.");
    }
    setFeedback(null);
    setFile(null);
    setDisplayName("");
    setErrors({});
    setDialog({ type, resume });
  }

  function chooseFile(files) {
    const chosen = files[0];
    if (!chosen) return;
    if (files.length > 1) {
      setFile(null);
      setErrors((previous) => ({ ...previous, file: "Choose one file per upload." }));
      return;
    }
    setFile(chosen);
    setErrors((previous) => ({ ...previous, file: validateResumeFile(chosen) }));
    setFeedback(null);
  }

  function submit(event) {
    event.preventDefault();
    const cleanName = displayName.trim();
    const issues = { file: validateResumeFile(file), name: validateResumeDisplayName(cleanName) };
    setErrors(issues);
    if (issues.file || issues.name) return;
    const { resume } = dialog;
    return perform(async (signal) => {
      const upload = withResumeType(file);
      if (resume) {
        await uploadResumeVersion(resume.id, upload, signal);
        if (!signal.aborted) reload();
      } else {
        const detail = await uploadResume(upload, cleanName, signal);
        if (!signal.aborted) setRows((previous) => [{ ...detail.resume, versions: detail.versions }, ...previous]);
      }
    }, resume ? "Version uploaded." : "Resume uploaded.", { dismiss: true, profileHelp: !resume });
  }

  function remove(resume) {
    const removeRow = () => setRows((previous) => previous.filter((row) => row.id !== resume.id));
    return perform(async (signal) => {
      await deleteResume(resume.id, signal);
      if (!signal.aborted) removeRow();
    }, "Resume deleted.", {
      dismiss: true,
      onError: async (signal) => {
        // Cleanup may have marked the resume pending even when DELETE returned an error.
        try {
          const detail = await getResume(resume.id, signal);
          if (!signal.aborted) setRows((previous) => previous.map((row) => row.id === resume.id
            ? { ...detail.resume, versions: detail.versions } : row));
        } catch (error) {
          if (!signal.aborted && error.response?.status === 404) {
            removeRow();
            setDialog(null);
          }
        }
      },
    });
  }

  const preferred = rows?.find((row) => row.preferred);
  const upload = () => action("upload");
  return (
    <div className="resume-page">
      <header className="resume-header">
        <div>
          <h1>My Resumes</h1>
          <p>Keep your resumes, manage versions, and choose a default for future applications.</p>
        </div>
        <Button onClick={upload} disabled={!rows || busy}><Plus size={16} aria-hidden="true" /> Upload resume</Button>
      </header>

      {!dialog && feedback && <Alert variant={feedback.variant} onClose={() => setFeedback(null)}>{feedback.message}</Alert>}
      {loadError ? (
        <Alert variant="danger" title="Could not load resumes">
          <p>{loadError}</p><Button variant="secondary" size="sm" onClick={reload}>Retry</Button>
        </Alert>
      ) : !rows ? <LoadingResumes /> : (
        <>
          <dl className="resume-summary">
            <div><dt>Total resumes</dt><dd>{rows.length}</dd></div>
            <div><dt>Default resume</dt><dd>{preferred?.displayName ?? "No default selected"}</dd></div>
          </dl>
          <section aria-labelledby="resume-list-heading">
            <h2 id="resume-list-heading">Uploaded resumes</h2>
            {busy && !dialog && <p className="resume-muted" role="status">Working…</p>}
            {rows.length ? <ul className="resume-list">
              {rows.map((resume) => <ResumeRow key={resume.id} resume={resume} busy={busy} action={action} retry={reload} />)}
            </ul> : (
              <EmptyState icon={FileText} title="No resumes yet"
                description="Upload a PDF or DOCX to start your resume library." />
            )}
          </section>
        </>
      )}

      {dialog?.type === "upload" && (
        <ResumeUploadDialog resume={dialog.resume} file={file} displayName={displayName} errors={errors}
          feedback={feedback} busy={busy} close={close} chooseFile={chooseFile}
          editName={(value) => { setDisplayName(value); setErrors((previous) => ({ ...previous, name: "" })); }}
          submit={submit} />
      )}
      {dialog?.type === "history" && (
        <Modal isOpen wide busy={busy} onClose={close} title="Version history">
          <p className="resume-history-name">{dialog.resume.displayName}</p>
          {feedback && <Alert variant="danger">{feedback.message}</Alert>}
          {busy && <p role="status">Preparing download…</p>}
          <VersionHistory resume={dialog.resume} busy={busy} download={(version) => download(dialog.resume, version)}
            extract={(version) => action("extract", dialog.resume, version)} />
        </Modal>
      )}
      {dialog?.type === "delete" && (
        <Modal isOpen busy={busy} onClose={close} title="Delete resume?" footer={
          <>
            <Button variant="secondary" onClick={close} disabled={busy}>Cancel</Button>
            <Button variant="danger" onClick={() => remove(dialog.resume)} isLoading={busy}>
              {busy ? "Deleting…" : "Delete resume"}
            </Button>
          </>
        }>
          <p>This permanently deletes <strong>{dialog.resume.displayName}</strong> and all its versions.</p>
          {feedback && <Alert variant="danger">{feedback.message}</Alert>}
        </Modal>
      )}
    </div>
  );
}

export function ResumePage() {
  const { user } = useAuth();
  return <ResumeLibrary key={user.userId} userId={user.userId} />;
}
