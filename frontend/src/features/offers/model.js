export const statuses = {
  PENDING: "Pending", ACCEPTED: "Accepted", DECLINED: "Declined", WITHDRAWN: "Withdrawn", EXPIRED: "Expired",
};
export const periods = { HOURLY: "hour", MONTHLY: "month", ANNUAL: "year" };
export const employment = {
  FULL_TIME: "Full-time", PART_TIME: "Part-time", CONTRACT: "Contract", INTERNSHIP: "Internship", TEMPORARY: "Temporary",
};

export function compensation(terms, locale) {
  const amount = new Intl.NumberFormat(locale, { style: "currency", currency: terms.currency,
    currencyDisplay: "code", minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(terms.amount);
  return amount + " per " + periods[terms.salaryPeriod];
}

export function calendarDate(value, locale) {
  return new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeZone: "UTC" })
    .format(new Date(value + "T00:00:00Z"));
}

export const issueReasons = {
  NOT_SHORTLISTED: "Only shortlisted applications are eligible for an offer.",
  UNRESOLVED_INTERVIEW: "Resolve any open interview or record its outcome before sending an offer.",
  ACTIVE_OFFER: "There’s already a pending offer. Open it to withdraw or replace it.",
  NO_RESPONSE_WINDOW: "The application’s privacy cutoff leaves no time for an offer response.",
};
