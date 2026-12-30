export const modes = { ONLINE: "Online", PHONE: "Phone", IN_PERSON: "In person" };
export const statuses = {
  SCHEDULED: "Awaiting response", ACCEPTED: "Accepted", DECLINED: "Declined", CANCELLED: "Cancelled",
  EXPIRED: "Expired", COMPLETED: "Completed", NO_SHOW: "No show",
};
export const events = {
  SCHEDULED: "Invitation sent", ACCEPTED: "Invitation accepted", DECLINED: "Invitation declined",
  RESCHEDULE_REQUESTED: "New time requested", RESCHEDULE_DECLINED: "Request declined",
  RESCHEDULED: "New invitation sent", CANCELLED: "Interview cancelled", EXPIRED: "Invitation expired",
  COMPLETED: "Attendance confirmed", NO_SHOW: "Marked as no show",
};

export const decisions = {
  RESCHEDULED: ["Replace invitation", "reschedule",
    "The previous details will be removed. The applicant must accept the new invitation, even if they accepted before."],
  RESCHEDULE_DECLINED: ["Decline request", "decline-request", "The original appointment will stay in place."],
  CANCELLED: ["Cancel interview", "cancel", "This ends the interview. The application will remain in consideration."],
  COMPLETED: ["Mark completed", "outcome", "Confirm the applicant attended this interview.", { outcome: "COMPLETED" }],
  NO_SHOW: ["Mark no show", "outcome", "Confirm the applicant did not attend this interview.", { outcome: "NO_SHOW" }],
};

export function query(params, recruiter) {
  const input = Object.fromEntries(params);
  const view = ["UPCOMING", "PAST", "ALL"].includes(input.view) ? input.view : "UPCOMING";
  const page = Number(input.page);
  const result = { view, size: 10, page: Number.isInteger(page) && page >= 0 && page <= 1000 ? page : 0 };
  if (Object.hasOwn(statuses, input.status)) result.status = input.status;
  if (recruiter && /^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/i.test(input.jobId)) result.jobId = input.jobId;
  return result;
}

export function joiningLink(value) {
  try {
    const url = new URL(value);
    if (url.protocol === "https:" && !url.username && !url.password && !Array.from(value).some(ch => ch.codePointAt(0) <= 32)
      && url.hostname.includes(".") && !url.hostname.endsWith(".") && !url.hostname.endsWith(".localhost")
      && !/^[0-9.]+$/.test(url.hostname)) return url;
  } catch {
    // The private URL must not appear in an error.
  }
  return null;
}
