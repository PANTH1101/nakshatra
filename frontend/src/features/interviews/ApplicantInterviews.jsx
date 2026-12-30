import { Agenda } from "./Agenda.jsx";
import { Appointment } from "./Appointment.jsx";

export function ApplicantInterviews() {
  return <Agenda role="applicant" />;
}

export function ApplicantRound() {
  return <Appointment role="applicant" />;
}
