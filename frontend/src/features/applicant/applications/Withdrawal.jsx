import { useState } from "react";
import { Alert, Button, Modal } from "../../../components/index.js";
import { useAction } from "./useApplication.js";
import { withdrawApplication } from "./applicationApi.js";
import { RequestState } from "./ApplicationState.jsx";

export function Withdrawal({ detail, updated, refresh }) {
  const [open, setOpen] = useState(false);
  const [error, setError] = useState(null);
  const { pending, run } = useAction();
  function confirm() {
    run(() => withdrawApplication(detail.id, detail.revision), next => {
      setOpen(false);
      updated(next);
    }, failure => {
      setOpen(false);
      if ([401, 403].includes(failure.status)) setError(failure);
      else refresh(failure.status === 409 ? "The application changed. Review its latest status before confirming again."
        : "We couldn’t confirm withdrawal. Check the refreshed status before trying again.");
    });
  }
  if (error) return <RequestState error={error} />;
  if (!["SUBMITTED", "UNDER_REVIEW", "SHORTLISTED"].includes(detail.status)) return null;
  return <>
    <Button variant="secondary" onClick={() => setOpen(true)}>Withdraw application</Button>
    <Modal isOpen={open} title="Withdraw application?" busy={pending} onClose={() => { if (!pending) setOpen(false); }}
      footer={<>
        <Button variant="secondary" disabled={pending} onClick={() => setOpen(false)}>Keep application</Button>
        <Button variant="danger" aria-label="Confirm withdrawal" isLoading={pending} onClick={confirm}>Confirm withdrawal</Button>
      </>}>
      {detail.status === "SHORTLISTED" && <p>Withdrawing also cancels any open interview. Any pending offer will also be withdrawn. To cancel only your appointment, use Interviews instead.</p>}
      <p>Withdrawal is final. You can’t reapply to this job while the application remains linked to your account.</p>
      <p>Withdrawal doesn’t immediately delete the submitted profile, resume or application history.</p>
      {pending && <Alert>Withdrawing application…</Alert>}
    </Modal>
  </>;
}
