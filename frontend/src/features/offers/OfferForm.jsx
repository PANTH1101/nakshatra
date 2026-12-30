import { useId, useState } from "react";
import { Alert, Button, Modal } from "../../components/index.js";
import { here, resolveTimes, stamp } from "../interviews/time.js";
import { employment } from "./model.js";
import { Terms } from "./OfferViews.jsx";

const empty = { amount: "", currency: "", salaryPeriod: "", employmentType: "", joiningDate: "",
  location: "", benefits: "", additionalTerms: "", deadline: "", offset: "" };

function prepare(fields, choices, latest) {
  const amount = fields.amount.trim();
  const currency = fields.currency.trim().toUpperCase();
  if (!/^(?:0|[1-9]\d{0,9})(?:\.\d{1,2})?$/.test(amount) || Number(amount) <= 0) {
    return "Enter a positive compensation amount with up to two decimal places.";
  }
  if (!/^[A-Z]{3}$/.test(currency)) return "Enter a three-letter currency code, such as INR.";
  if (!fields.salaryPeriod || !fields.employmentType || !fields.joiningDate || !fields.location.trim()) {
    return "Enter a salary period, employment type, joining date and work location.";
  }
  const benefits = fields.benefits.split("\n").map(line => line.trim()).filter(Boolean);
  if (benefits.length > 12 || benefits.some(item => item.length > 200)) {
    return "Enter up to 12 benefits, with a maximum of 200 characters each.";
  }
  const offer = { terms: { amount, currency, salaryPeriod: fields.salaryPeriod, employmentType: fields.employmentType,
    joiningDate: fields.joiningDate, location: fields.location.trim(), benefits,
    additionalTerms: fields.additionalTerms.trim() || null } };
  if (!fields.deadline) return offer;
  const selected = choices.length === 1 ? choices[0] : choices.find(option => option.start === fields.offset);
  if (!selected) return "Choose a valid deadline and, if prompted, its UTC offset.";
  const now = Date.now();
  if (selected.ms <= now || selected.ms > (latest ? Date.parse(latest) : now + 30 * 86400000)) {
    return "Choose a future deadline within the allowed window.";
  }
  return { ...offer, deadline: selected.start };
}

export function OfferForm({ replace = false, defaultDeadline, latestDeadline, pending, error, close, clear, submit }) {
  const id = useId();
  const [fields, setFields] = useState(empty);
  const [validation, setValidation] = useState("");
  const [review, setReview] = useState(null);
  const [day, time] = fields.deadline.split("T");
  const choices = resolveTimes(day,time,here);
  const label = replace ? "Replace offer" : "Send offer";

  function edit(key, value) {
    setFields(previous => ({ ...previous, [key]: value, ...(key === "deadline" ? { offset: "" } : {}) }));
    setValidation("");
  }

  function inspect(event) {
    event.preventDefault();
    const result = prepare(fields, choices, latestDeadline);
    if (typeof result === "string") setValidation(result);
    else setReview(result);
  }

  function input(labelText, key, attrs = {}) {
    return <label>{labelText}<input {...attrs} value={fields[key]} onChange={event => edit(key,event.target.value)} /></label>;
  }
  function select(labelText, key, options) {
    return <label>{labelText}<select required value={fields[key]} onChange={event => edit(key,event.target.value)}>
      <option value="">Select {labelText.toLowerCase()}</option>
      {Object.entries(options).map(([value,text]) => <option key={value} value={value}>{text}</option>)}
    </select></label>;
  }

  return <Modal isOpen wide busy={pending} onClose={() => { if (!pending) close(); }}
    title={review ? "Confirm: " + label.toLowerCase() : replace ? "Enter replacement terms" : "Create offer"}
    footer={review ? <>
      <Button variant="secondary" disabled={pending} onClick={() => { clear(); setReview(null); }}>Back to terms</Button>
      <Button isLoading={pending} onClick={() => submit(review)}>{label}</Button>
    </> : <>
      <Button variant="secondary" onClick={close}>Cancel</Button>
      <Button type="submit" form={id}>Review offer</Button>
    </>}>
    {review ? <div className="offer-section" aria-live="polite">
      <Terms terms={review.terms} />
      <p>Response deadline: {review.deadline ? stamp(review.deadline) : defaultDeadline
        ? stamp(defaultDeadline) : "Default of seven days, shortened by the application cutoff if needed"}.</p>
      <p>{replace ? "The previous offer will be withdrawn. The applicant must respond to the new offer."
        : "The applicant will be able to review and respond to these terms."}</p>
    </div> : <form id={id} className="offer-form" onSubmit={inspect}>
      {input("Compensation amount","amount",{ required:true,inputMode:"decimal",maxLength:13 })}
      {input("Currency code","currency",{ required:true,maxLength:3,placeholder:"INR" })}
      {select("Salary period","salaryPeriod",{ HOURLY:"Hourly",MONTHLY:"Monthly",ANNUAL:"Annual" })}
      {select("Employment type","employmentType",employment)}
      {input("Joining date","joiningDate",{ type:"date",required:true })}
      {input("Work location","location",{ required:true,maxLength:200 })}
      <label className="offer-wide">Benefits (optional, one per line)
        <textarea rows={3} value={fields.benefits} onChange={event => edit("benefits",event.target.value)} maxLength={2411} />
      </label>
      <label className="offer-wide">Additional terms (optional)
        <textarea rows={4} value={fields.additionalTerms} onChange={event => edit("additionalTerms",event.target.value)} maxLength={4000} />
      </label>
      {input("Custom response deadline (optional)","deadline",{ type:"datetime-local" })}
      <p>{here} · {defaultDeadline ? "Default: " + stamp(defaultDeadline) : "Default: seven days or the earlier application cutoff."}
        {latestDeadline && <> · Latest: {stamp(latestDeadline)}</>}</p>
      {choices.length > 1 && <label>Deadline offset<select required value={fields.offset} onChange={event => edit("offset",event.target.value)}>
        <option value="">Select UTC offset</option>
        {choices.map(choice => <option key={choice.start} value={choice.start}>{choice.label}</option>)}
      </select></label>}
    </form>}
    {(validation || error) && <Alert variant="danger">{validation || error}</Alert>}
  </Modal>;
}
