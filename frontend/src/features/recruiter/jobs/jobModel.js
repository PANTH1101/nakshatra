export const statuses = { DRAFT: "Draft", PUBLISHED: "Published", CLOSED: "Closed" };
export const employment = {
  FULL_TIME: "Full-time", PART_TIME: "Part-time", CONTRACT: "Contract",
  INTERNSHIP: "Internship", TEMPORARY: "Temporary",
};
export const workplaces = { ON_SITE: "On-site", HYBRID: "Hybrid", REMOTE: "Remote" };
export const periods = { HOURLY: "Hourly", MONTHLY: "Monthly", ANNUAL: "Annual" };
export const limits = {
  title: 150, companyDisplayName: 120, description: 6000,
  responsibilities: 4000, qualifications: 4000, location: 160,
};
const multiline = ["description", "responsibilities", "qualifications"];
const ranges = { vacancies: 1, minExperienceMonths: 0, maxExperienceMonths: 0 };

export function localTime(iso) {
  if (!iso) return "";
  const date = new Date(iso);
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60000);
  return local.toISOString().slice(0, 19);
}

export function editorValues(job) {
  return {
    ...Object.fromEntries(Object.keys(limits).map(key => [key, job?.[key] ?? ""])),
    ...Object.fromEntries(Object.keys(ranges).map(key => [key, String(job?.[key] ?? "")])),
    employmentType: job?.employmentType ?? "",
    workplaceType: job?.workplaceType ?? "",
    requiredSkills: job?.requiredSkills ?? [],
    skill: "",
    min: String(job?.salary?.min ?? ""),
    max: String(job?.salary?.max ?? ""),
    currency: job?.salary?.currency ?? "",
    period: job?.salary?.period ?? "",
    applicationDeadline: localTime(job?.applicationDeadline),
  };
}

export function skillIssue(skills, entry) {
  const value = entry.trim();
  if (!value) return "Enter a skill.";
  if (value.length > 80 || /\p{Cc}/u.test(entry)) return "Use up to 80 printable characters.";
  if (skills.some(skill => skill.toLowerCase() === value.toLowerCase())) return "Skill already added.";
  if (skills.length >= 20) return "Add up to 20 skills.";
}

export function deadlinePassed(job) {
  return Boolean(job?.applicationDeadline && Date.parse(job.applicationDeadline) <= Date.now());
}

function checkDeadline(value, job, publishing, errors) {
  const original = job?.applicationDeadline;
  // Preserve sub-second precision and the original instant across DST overlaps.
  if (value === localTime(original)) {
    if (publishing && deadlinePassed(job)) errors.applicationDeadline = "Choose a future deadline or clear it.";
    return original;
  }
  const date = value && new Date(value);
  if (job?.status === "PUBLISHED" && deadlinePassed(job)) {
    errors.applicationDeadline = "Keep the elapsed deadline.";
  } else if (date && (!Number.isFinite(date.getTime()) || !localTime(date).startsWith(value))) {
    errors.applicationDeadline = "Choose a valid local date and time.";
  } else if (date && (publishing || job?.status === "PUBLISHED") && date.getTime() <= Date.now()) {
    errors.applicationDeadline = "Choose a future deadline or clear it.";
  } else if (date && job?.status === "PUBLISHED" && original && date.getTime() < Date.parse(original)) {
    errors.applicationDeadline = "Extend or remove the deadline. It cannot be shortened.";
  }
  return date && Number.isFinite(date.getTime()) ? date.toISOString() : undefined;
}

// A PUT replaces all fields. Construct the write explicitly, excluding management metadata.
export function prepareJob(values, job, publishing = false) {
  const fields = {};
  const errors = {};
  for (const [key, max] of Object.entries(limits)) {
    const value = values[key].trim();
    if (value) fields[key] = value;
    if (value.length > max) errors[key] = "Use up to " + max + " characters.";
    const printable = multiline.includes(key) ? values[key].replace(/[\t\n\r]/g, "") : values[key];
    if (/\p{Cc}/u.test(printable)) errors[key] = "Remove control characters.";
  }
  if (!fields.title) errors.title = "Enter a job title.";
  if (values.employmentType) fields.employmentType = values.employmentType;
  if (values.workplaceType) fields.workplaceType = values.workplaceType;
  if (publishing || job?.status === "PUBLISHED") {
    if (!fields.companyDisplayName) errors.companyDisplayName = "Enter the company name.";
    if (!fields.description) errors.description = "Describe the role.";
    if (!fields.employmentType) errors.employmentType = "Select an employment type.";
    if (!fields.workplaceType) errors.workplaceType = "Select a workplace type.";
    if (!fields.location && fields.workplaceType !== "REMOTE") errors.location = "Enter a location for on-site or hybrid work.";
  }

  const skills = [...values.requiredSkills];
  if (values.skill) {
    const issue = skillIssue(skills, values.skill);
    if (issue) errors.skill = issue;
    else skills.push(values.skill.trim());
  }
  if (skills.length) fields.requiredSkills = skills;
  for (const [key, minimum] of Object.entries(ranges)) {
    const value = values[key].trim();
    if (!value) continue;
    const maximum = key === "vacancies" ? 1000 : 600;
    if (!/^\d+$/.test(value) || +value < minimum || +value > maximum) {
      errors[key] = "Enter a whole number from " + minimum + " to " + maximum + ".";
    } else fields[key] = Number(value);
  }
  if (fields.minExperienceMonths > fields.maxExperienceMonths) {
    errors.maxExperienceMonths = "Maximum experience must be at least the minimum.";
  }

  const currency = values.currency.trim().toUpperCase();
  if (values.min.trim() || values.max.trim() || currency || values.period) {
    for (const key of ["min", "max"]) {
      const amount = values[key].trim();
      if (!/^(?:\d{1,10}(?:\.\d{1,2})?|\.\d{1,2})$/.test(amount) || +amount <= 0) {
        errors[key] = "Enter a positive amount with up to 10 digits and 2 decimal places.";
      }
    }
    if (+values.min > +values.max) errors.max = "Maximum salary must be at least the minimum.";
    if (!/^[A-Z]{3}$/.test(currency)) errors.currency = "Enter a three-letter currency code.";
    if (!values.period) errors.period = "Select a salary period.";
    fields.salary = { min: Number(values.min), max: Number(values.max), currency, period: values.period };
  }
  const deadline = checkDeadline(values.applicationDeadline, job, publishing, errors);
  if (deadline) fields.applicationDeadline = deadline;
  return { fields, errors };
}
