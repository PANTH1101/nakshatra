const types = {
  pdf: "application/pdf",
  docx: "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
};

export const acceptedFiles = ".pdf,.docx," + Object.values(types).join(",");

export function validateResumeFile(file) {
  if (!file) return "Choose a resume file.";
  const extension = file.name.split(".").pop().toLowerCase();
  if (!file.name.includes(".") || !Object.hasOwn(types, extension)) return "Choose a PDF or DOCX file.";
  if (file.size === 0) return "This file is empty.";
  if (file.size > 5 * 1024 * 1024) return "Choose a file no larger than 5 MB.";
  if (file.type && file.type !== "application/octet-stream" && file.type !== types[extension]) {
    return "The file type does not match its extension.";
  }
  if (file.name.length > 200 || file.name.startsWith(".") || /[\\/:\p{C}]/u.test(file.name)) {
    return "Use a valid filename up to 200 characters.";
  }
  return "";
}

export function withResumeType(file) {
  const type = types[file.name.split(".").pop().toLowerCase()];
  return file.type === type ? file : new File([file], file.name, { type, lastModified: file.lastModified });
}

export function validateResumeDisplayName(name) {
  return name.length > 200 || /\p{C}/u.test(name) ? "Use a valid display name up to 200 characters." : "";
}

export function fileFormat(contentType) {
  return contentType === types.pdf ? "PDF" : "DOCX";
}

export function fileSize(bytes) {
  if (bytes < 1024) return bytes + " B";
  if (bytes < 1024 * 1024) return Math.round(bytes / 1024) + " KB";
  return (bytes / (1024 * 1024)).toFixed(1) + " MB";
}

const dates = new Intl.DateTimeFormat(undefined, { dateStyle: "medium" });
export function uploadDate(value) {
  return dates.format(new Date(value));
}
