import { apiClient } from "../../services/apiClient.js";
import { employment, workplaces } from "../recruiter/jobs/jobModel.js";

const base = "/api/v1/jobs";
export const sortOptions = { newest: "Newest first", oldest: "Oldest first" };
export const textLimits = { q: 100, location: 160, skill: 80 };
export const choices = { employmentType: employment, workplaceType: workplaces, sort: sortOptions };
const defaults = { page: 0, size: 20, sort: "newest" };
export const facets = ["employmentType", "workplaceType", "skill"];

// Only the exact public contract can cross from the URL into the request.
export function parseSearch(search) {
  const params = new URLSearchParams(search);
  const values = { ...defaults };
  const invalid = [];
  for (const key of new Set(params.keys())) {
    const value = params.get(key);
    if (params.getAll(key).length !== 1) {
      invalid.push(key);
    } else if (Object.hasOwn(textLimits, key)) {
      if (value.length > textLimits[key] || /\p{Cc}/u.test(value)) invalid.push(key);
      else if (value.trim()) values[key] = value.trim();
    } else if (Object.hasOwn(choices, key) && Object.hasOwn(choices[key], value)) {
      values[key] = value;
    } else if (key === "size" || key === "page") {
      const number = Number(value);
      if (/^\d+$/.test(value) && number >= (key === "page" ? 0 : 1) && number <= (key === "page" ? 1000 : 100)) {
        values[key] = number;
      } else invalid.push(key);
    } else invalid.push(key);
  }
  if (invalid.length) values.page = 0;
  return { values, invalid };
}

export function queryString(values) {
  const params = new URLSearchParams();
  for (const key of ["q", "location", ...facets, "sort", "size", "page"]) {
    const value = String(values[key] ?? "").trim();
    if (value && value !== String(defaults[key])) params.set(key, value);
  }
  return params.size ? "?" + params.toString() : "";
}

const uuid = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;

export async function discover(search, signal) {
  const { data } = await apiClient.get(base + search, { signal });
  return data.data;
}

export async function readListing(id, signal) {
  if (!uuid.test(id)) return null;
  const { data } = await apiClient.get(base + "/" + id, { signal });
  return data.data;
}
