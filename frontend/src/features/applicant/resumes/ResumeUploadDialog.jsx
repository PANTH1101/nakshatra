import { useId, useState } from "react";
import { Link } from "react-router-dom";
import { CloudUpload, FileText } from "lucide-react";
import { Alert, Button, Input, Modal } from "../../../components/index.js";
import { acceptedFiles, fileSize } from "./resumeFiles.js";

export function ResumeUploadDialog({ resume, file, displayName, errors, feedback, busy, close,
  chooseFile, editName, submit }) {
  const formId = useId();
  const pickerId = useId();
  const [dragging, setDragging] = useState(false);
  const title = resume ? "Upload new version" : "Upload resume";
  return (
    <Modal isOpen title={title} busy={busy} onClose={close} footer={
      <>
        <Button variant="secondary" onClick={close} disabled={busy}>Cancel</Button>
        <Button type="submit" form={formId} isLoading={busy}>{busy ? "Uploading…" : title}</Button>
      </>
    }>
      <form id={formId} className="resume-upload" onSubmit={submit}>
        {resume && <p>New versions of <strong>{resume.displayName}</strong> keep earlier files available.</p>}
        <div className={"resume-drop" + (dragging ? " resume-drop--active" : "")}
          onDragOver={(event) => {
            event.preventDefault();
            if (!busy) setDragging(true);
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={(event) => {
            event.preventDefault();
            setDragging(false);
            if (!busy) chooseFile(event.dataTransfer.files);
          }}>
          {file ? <FileText size={25} strokeWidth={1.5} aria-hidden="true" /> : <CloudUpload size={25} strokeWidth={1.5} aria-hidden="true" />}
          <strong>{file ? file.name : "Drag and drop a resume"}</strong>
          {file && <span>{fileSize(file.size)}</span>}
          <input className="nk-sr-only" type="file" id={pickerId} accept={acceptedFiles} disabled={busy}
            aria-label="Resume file" aria-invalid={Boolean(errors.file)} aria-describedby={pickerId + "-hint " + pickerId + "-error"}
            onChange={(event) => {
              if (event.target.files.length) chooseFile(event.target.files);
              event.target.value = "";
            }} />
          <label className="resume-picker" htmlFor={pickerId}>{file ? "Choose another file" : "Choose file"}</label>
          <span id={pickerId + "-hint"}>PDF or DOCX · Up to 5 MB</span>
        </div>
        <p id={pickerId + "-error"} className="nk-field__error" role={errors.file ? "alert" : undefined}>{errors.file}</p>
        {!resume && <Input label="Display name (optional)" value={displayName} error={errors.name}
          placeholder="Defaults to the filename" disabled={busy} onChange={(event) => editName(event.target.value)} />}
        {feedback && <Alert variant="danger">
          {feedback.message}
          {feedback.profileRequired && <p><Link to="/applicant/profile">Open My Profile</Link> to initialize your profile first.</p>}
        </Alert>}
      </form>
    </Modal>
  );
}
