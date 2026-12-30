import { Agenda } from "./Agenda.jsx";
import { Appointment } from "./Appointment.jsx";

export function RecruiterInterviews() {
  return <Agenda role="recruiter" />;
}

export function RecruiterRound() {
  return <Appointment role="recruiter" />;
}
