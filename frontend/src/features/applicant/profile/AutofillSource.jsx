import { useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Alert, Button, Modal } from "../../../components/index.js";
import { normalizeApiError } from "../../../services/errorNormalizer.js";
import { ResumeUploadDialog } from "../resumes/ResumeUploadDialog.jsx";
import { useResumeLibrary } from "../resumes/useResumeLibrary.js";
import { uploadResume } from "../resumes/resumeApi.js";
import { validateResumeDisplayName, validateResumeFile, withResumeType } from "../resumes/resumeFiles.js";
import { canExtract, extractionUrl, rememberedJob } from "../resumes/parsing/parsingModel.js";

function ExistingResume({ close, back, proceed }) {
  const { rows, loadError, reload } = useResumeLibrary();
  const [selected, setSelected] = useState("");
  const groups = (rows ?? []).filter(({ deletionPending }) => !deletionPending)
    .map((resume) => ({ ...resume, versions: resume.versions?.filter(canExtract) ?? [] }))
    .filter(({ versions }) => versions.length > 0);
  const hasUnavailable = rows?.some(({ deletionPending, versions }) => !deletionPending && !versions);
  const choice = groups.flatMap(({ id, versions }) => versions.map((version) => ({ id, version })))
    .find(({ version }) => version.id === selected);

  return <Modal isOpen title="Choose a saved resume" onClose={close} footer={<>
    <Button variant="secondary" onClick={back}>Back</Button>
    <Button disabled={!choice} onClick={() => proceed(choice.id, choice.version.id)}>Use this version</Button>
  </>}>
    {loadError && <Alert variant="danger">
      <p>{loadError}</p><Button variant="secondary" size="sm" onClick={reload}>Retry</Button>
    </Alert>}
    {!rows && !loadError && <p role="status">Loading saved resumes…</p>}
    {hasUnavailable && <Alert variant="warning">
      Some resume versions could not be loaded. <Button variant="secondary" size="sm" onClick={reload}>Retry versions</Button>
    </Alert>}
    {groups.length > 0 && <label className="profile-autofill-picker">
      Resume and version
      <select className="nk-field__input" value={selected} onChange={(event) => setSelected(event.target.value)}>
        <option value="">Choose a version</option>
        {groups.map((resume) => (
          <optgroup key={resume.id} label={resume.displayName}>
            {resume.versions.map((version) => <option key={version.id} value={version.id}>
              Version {version.versionNumber} · {version.originalFilename}
            </option>)}
          </optgroup>
        ))}
      </select>
    </label>}
    {rows && !hasUnavailable && groups.length === 0 &&
      <p>No saved versions are available. Go back to upload a PDF or DOCX.</p>}
  </Modal>;
}

function UploadForAutofill({ close, proceed }) {
  const [file, setFile] = useState(null);
  const [displayName, setDisplayName] = useState("");
  const [errors, setErrors] = useState({});
  const [feedback, setFeedback] = useState(null);
  const [busy, setBusy] = useState(false);
  const pending = useRef(false);
  const lifetime = useRef(null);

  useEffect(() => {
    const controller = new AbortController();
    lifetime.current = controller;
    return () => controller.abort();
  }, []);

  function chooseFile(files) {
    if (!files.length) return;
    const choice = files.length === 1 ? files[0] : null;
    setFile(choice);
    setErrors((previous) => ({ ...previous,
      file: choice ? validateResumeFile(choice) : "Choose one file per upload.",
    }));
    setFeedback(null);
  }

  async function submit(event) {
    event.preventDefault();
    if (pending.current) return;
    const name = displayName.trim();
    const issues = { file: validateResumeFile(file), name: validateResumeDisplayName(name) };
    setErrors(issues);
    if (issues.file || issues.name) return;
    const { signal } = lifetime.current;
    pending.current = true;
    setBusy(true);
    setFeedback(null);
    try {
      const { resume, versions } = await uploadResume(withResumeType(file), name, signal);
      if (!signal.aborted) proceed(resume.id, versions[0].id);
    } catch (problem) {
      if (!signal.aborted) setFeedback({ message: normalizeApiError(problem).message });
    } finally {
      pending.current = false;
      if (!signal.aborted) setBusy(false);
    }
  }

  return <ResumeUploadDialog file={file} displayName={displayName} errors={errors} feedback={feedback}
    busy={busy} close={() => {
      if (!pending.current && (!(file || displayName) || window.confirm("Discard the selected upload?"))) close();
    }} chooseFile={chooseFile} editName={(value) => {
      setDisplayName(value);
      setErrors((previous) => ({ ...previous, name: "" }));
    }} submit={submit} />;
}

export function AutofillSource({ userId, close }) {
  const navigate = useNavigate();
  const [mode, setMode] = useState("choose");

  function proceed(resumeId, versionId) {
    const parseId = rememberedJob(userId, resumeId, versionId);
    navigate(extractionUrl(resumeId, versionId, parseId), { state: { fromProfileAutofill: true } });
  }

  if (mode === "upload") return <UploadForAutofill close={close} proceed={proceed} />;
  if (mode === "existing") return <ExistingResume close={close} back={() => setMode("choose")} proceed={proceed} />;
  return <Modal isOpen title="Autofill Profile with AI" onClose={close} footer={<>
    <Button variant="secondary" onClick={() => setMode("existing")}>Choose a saved resume</Button>
    <Button onClick={() => setMode("upload")}>Upload a new resume</Button>
  </>}>
    <p>Upload a PDF or DOCX, or choose a version from My Resumes. You’ll review the disclosure before extraction starts.</p>
  </Modal>;
}
