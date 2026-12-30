import { useState } from "react";
import { Alert, Button, Modal } from "../../components/index.js";
import { here, stamp, resolveTimes, draftTime, lengthOf, zones } from "./time.js";
import { joiningLink, modes } from "./model.js";
import { Interval } from "./Shared.jsx";

const contacts = {
  ONLINE: ["meetingUrl", "Meeting URL", "Use a private HTTPS link.", 1024],
  PHONE: ["phoneInstructions", "Phone instructions", "Explain who calls whom and how.", 240],
  IN_PERSON: ["venue", "Venue", "Include the address and room.", 240],
};

function initialize(item) {
  const source = item?.proposal || item;
  return {
    ...draftTime(source), durationMinutes: item ? lengthOf(item) : 45, roundLabel: item?.roundLabel || "",
    mode: item?.mode || "ONLINE", venue: item?.venue || "", phoneInstructions: item?.phoneInstructions || "",
    meetingUrl: item?.meetingUrl || "",
  };
}

export function TimeFields({ item, request = false, pending, error, submit, close }) {
  const [form, setForm] = useState(() => initialize(request ? null : item));
  const [confirm, setConfirm] = useState(false);
  const [validation, setValidation] = useState("");
  const [field, label, help, limit] = contacts[form.mode];
  const options = resolveTimes(form.day, form.time, form.zoneId);
  const choice = options.length === 1 ? options[0] : options.find(o => String(o.ms) === form.choice);
  const minutes = request ? lengthOf(item) : form.durationMinutes;
  const slot = choice && { startsAt: new Date(choice.ms).toISOString(),
    endsAt: new Date(choice.ms + minutes * 60000).toISOString(), zoneId: form.zoneId };
  const action = request ? "Send request" : item ? "Replace invitation" : "Schedule interview";

  function bind(key) {
    return { name: key, value: form[key], onChange(event) {
      const value = key === "durationMinutes" ? Number(event.target.value) : event.target.value;
      setValidation("");
      setForm(previous => ({ ...previous, [key]:value,
        ...(["day","time","zoneId"].includes(key) && { choice:"" }) }));
    } };
  }
  function review(event) {
    event.preventDefault();
    if (pending) return;
    const formEl = event.currentTarget;
    function fail(key, message) {
      setValidation(message);
      formEl.elements.namedItem(key)?.focus();
    }
    if (!choice) return fail(options.length ? "choice" : "time", options.length
      ? "Choose which UTC offset you mean." : "This local time does not exist. Choose a different time.");
    const now = Date.now();
    if (choice.ms < now + 1800000 || choice.ms > now + 90 * 86400000) {
      return fail("day","Choose a time 30 minutes to 90 days from now.");
    }
    if (request && choice.ms === Date.parse(item.startsAt)) return fail("time","Choose another start time.");
    if (!request && (!form[field].trim() || (form.mode === "ONLINE" && !joiningLink(form[field])))) {
      return fail(field, form.mode === "ONLINE" ? "Enter a valid HTTPS meeting link." : "Enter " + label.toLowerCase() + ".");
    }
    setConfirm(true);
  }
  function send() {
    if (!choice || pending) return;
    submit(request ? { proposedStart: choice.start, proposedZone: form.zoneId } : {
      start: choice.start, durationMinutes: minutes, zoneId: form.zoneId,
      mode: form.mode, [field]: form[field].trim(), ...(form.roundLabel.trim() && { roundLabel: form.roundLabel.trim() }),
    });
  }
  return <form className="iv-form" onSubmit={review} autoComplete="off">
    <h3>{request ? "Propose another time" : item ? "Replace invitation" : "Schedule interview"}</h3>
    {item && <div className="iv-compare"><strong>Current appointment</strong><Interval slot={item} /></div>}
    {request ? <p>Your current time stays reserved until the recruiter changes it. This request does not reserve a new time.</p>
      : <label>Round label (optional)<input {...bind("roundLabel")} maxLength={80} placeholder="Technical discussion" /></label>}
    {item?.proposal && !request && <p>The applicant’s proposal is prefilled. Check it before sending the replacement.</p>}
    <div className="iv-fields">
      <label>Date<input type="date" {...bind("day")} required /></label>
      <label>Time<input type="time" step="60" {...bind("time")} required /></label>
    </div>
    <label>Time zone<select {...bind("zoneId")}>
      {[...new Set([form.zoneId,...zones])].map(zone => <option key={zone}>{zone}</option>)}
    </select></label>
    {options.length > 1 && <label>This time occurs twice. Choose an offset
      <select {...bind("choice")} required><option value="">Choose an offset</option>
        {options.map(o => <option key={o.ms} value={o.ms}>{o.label} · {stamp(o.ms,here)} in your zone</option>)}
      </select></label>}
    {form.day && form.time && !options.length && <p role="alert">This local time does not exist in this zone.</p>}
    {!request && <>
      <div className="iv-fields">
        <label>Duration<select {...bind("durationMinutes")}>{Array.from({ length:12 },(_,i) =>
          <option key={i} value={(i+1)*15}>{(i+1)*15} min</option>)}</select></label>
        <label>Mode<select {...bind("mode")}>{Object.entries(modes).map(([k,name]) =>
          <option key={k} value={k}>{name}</option>)}</select></label>
      </div>
      <label>{label}<input key={field} {...bind(field)} maxLength={limit} required />
        <small>{help} Visible to the applicant only after acceptance.</small></label>
    </>}
    {slot && <div className="iv-compare"><strong>New time</strong><Interval slot={slot} /></div>}
    {validation && <Alert variant="danger">{validation}</Alert>}
    <div className="iv-buttons">
      <Button type="submit" disabled={pending}>Review {request ? "request" : "invitation"}</Button>
      <Button onClick={close} disabled={pending} variant="secondary">Back</Button>
    </div>
    <Modal title={action + "?"} isOpen={confirm} busy={pending} onClose={() => !pending && setConfirm(false)}
      footer={<><Button variant="secondary" disabled={pending} onClick={() => setConfirm(false)}>Edit</Button>
        <Button isLoading={pending} onClick={send}>{action}</Button></>}>
      <div className="iv iv-confirm">
        {item && <><strong>Current time</strong><Interval slot={item} /></>}
        {slot && <><strong>New time</strong><Interval slot={slot} /></>}
        {!request && <p>{modes[form.mode]} · {form[field]}</p>}
        <p>{request ? "Your current time stays reserved until the recruiter changes it."
          : item ? "The applicant must accept the new invitation. Previous joining details will be removed."
            : "The applicant will receive an invitation in their dashboard."}</p>
        {error && <Alert variant="danger">{error}</Alert>}
      </div>
    </Modal>
  </form>;
}
