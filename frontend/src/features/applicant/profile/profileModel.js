export const personal = [
  { name: "fullName", label: "Full name", max: 150, autoComplete: "name", placeholder: "Your full name" },
  { name: "phoneNumber", label: "Phone number", type: "tel", autoComplete: "tel", placeholder: "+919876543210" },
  { name: "headline", label: "Professional headline", max: 200, wide: true, placeholder: "e.g. Product designer" },
  { name: "summary", label: "Professional summary", max: 4000, wide: true, multiline: true,
    placeholder: "Describe your background, strengths and the work you want to do." },
];

export const locationFields = [
  { name: "city", label: "City", autoComplete: "address-level2", max: 100 },
  { name: "state", label: "State", autoComplete: "address-level1", max: 100 },
  { name: "country", label: "Country", autoComplete: "country-name", max: 100 },
  { name: "location", label: "Location label", placeholder: "e.g. Greater Mumbai", max: 200 },
];

export const links = [
  { name: "linkedinUrl", label: "LinkedIn URL", placeholder: "https://www.linkedin.com/in/…", type: "url", wide: true },
  { name: "githubUrl", label: "GitHub URL", placeholder: "https://github.com/…", type: "url" },
  { name: "portfolioUrl", label: "Portfolio URL", placeholder: "https://…", type: "url" },
];

const dates = [
  { name: "startDate", label: "Start date", type: "date" },
  { name: "endDate", label: "End date", type: "date" },
];
const description = { name: "description", label: "Description", max: 2000, multiline: true, wide: true };

export const collections = [
  {
    key: "education", title: "Education", item: "education", hint: "List your degrees, diplomas or current studies.",
    fields: [
      { name: "institution", label: "Institution", required: true, max: 200, wide: true },
      { name: "degree", label: "Degree", max: 150 },
      { name: "fieldOfStudy", label: "Field of study", max: 150 },
      ...dates,
    ],
  },
  {
    key: "workExperience", title: "Work experience", item: "experience", hint: "Include internships and previous roles.",
    fields: [
      { name: "employer", label: "Company", required: true, max: 200 },
      { name: "title", label: "Position", max: 150 },
      ...dates, description,
    ],
  },
  {
    key: "projects", title: "Projects", item: "project", hint: "Share work that shows how you use your skills.",
    fields: [
      { name: "name", label: "Project name", required: true, max: 200 },
      { name: "url", label: "Project URL", type: "url", placeholder: "https://…" },
      description,
    ],
  },
];

const basics = [...personal, ...locationFields, ...links];

// Whitelist the complete PUT representation. Never include ownership or UI state.
function fieldsOf(fields, source) {
  return Object.fromEntries(fields.map(({ name }) => [name, source[name] || null]));
}

export function profilePayload(source) {
  const result = fieldsOf(basics, source);
  result.skills = [...source.skills];
  for (const { key, fields } of collections) {
    result[key] = source[key].map((entry) => fieldsOf(fields, entry));
  }
  return result;
}

export function skillError(value, skills) {
  const skill = value.trim();
  if (!skill) return "Enter a skill.";
  if (skill.length > 80) return "Use at most 80 characters per skill.";
  if (skills.some((existing) => existing.trim().toLowerCase() === skill.toLowerCase())) {
    return "This skill is already listed.";
  }
  if (skills.length >= 100) return "You can add up to 100 skills.";
}

function webUrl(value) {
  if (value.length > 2048 || !/^https?:\/\/[^/]/i.test(value) || /[\s\\]/.test(value)) return false;
  try {
    const url = new URL(value);
    return Boolean(url.hostname && !url.username && !url.password);
  } catch {
    return false;
  }
}

export function validateProfile(profile) {
  const errors = {};
  function check(fields, source, prefix = "") {
    for (const { name, label, required, max, type } of fields) {
      const value = source[name] || "";
      const key = prefix + name;
      if (required && !value.trim()) errors[key] = label + " is required.";
      else if (value.length > max) errors[key] = "Use at most " + max + " characters.";
      else if (value && type === "url" && !webUrl(value)) {
        errors[key] = "Enter a valid HTTP or HTTPS URL without credentials.";
      } else if (value && type === "tel" && !/^\+?[0-9]{7,15}$/.test(value)) {
        errors[key] = "Use 7 to 15 digits with an optional leading +.";
      }
    }
    if (source.startDate && source.endDate && source.endDate < source.startDate) {
      errors[prefix + "endDate"] = "End date cannot be before start date.";
    }
  }
  check(basics, profile);
  for (const { key, fields } of collections) {
    profile[key].forEach((entry, index) => check(fields, entry, key + "[" + index + "]."));
  }
  return errors;
}

export function mapFieldErrors(errors) {
  return Object.fromEntries(Object.entries(errors).map(([key, message]) => [
    key.replace(/\.dateRangeValid$/, ".endDate").replace(/^skills\[\d+\]$/, "skills"), message,
  ]));
}
