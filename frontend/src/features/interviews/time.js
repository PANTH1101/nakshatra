const pad = n => String(n).padStart(2, "0");
export const here = Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC";
export const zones = [...new Set([here, "UTC", ...Intl.supportedValuesOf("timeZone")])];

function parts(ms, zone) {
  const fmt = new Intl.DateTimeFormat("en-GB", {
    timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", hourCycle: "h23",
  });
  const { year, month, day, hour, minute } = Object.fromEntries(
    fmt.formatToParts(ms).map(token => [token.type, token.value]));
  return { day: year + "-" + month + "-" + day, time: hour + ":" + minute };
}

function localMs(day, time) {
  return Date.parse(day + "T" + time + ":00Z");
}

function offset(minutes) {
  return (minutes < 0 ? "−" : "+") + pad(Math.floor(Math.abs(minutes) / 60)) + ":" + pad(Math.abs(minutes) % 60);
}

// A wall time is only a search key. Round-trip offsets on both sides of a possible clock change.
export function resolveTimes(day, time, zone) {
  const wall = localMs(day, time);
  if (!day || !time || !zone || !Number.isFinite(wall)) return [];
  try {
    const offsets = new Set();
    for (const hours of [-36, -12, 0, 12, 36]) {
      const instant = wall + hours * 3600000;
      const local = parts(instant, zone);
      offsets.add((localMs(local.day, local.time) - instant) / 60000);
    }
    const choices = [];
    for (const minutes of offsets) {
      const ms = wall - minutes * 60000;
      const check = parts(ms, zone);
      if (check.day !== day || check.time !== time || !Number.isInteger(minutes)) continue;
      const suffix = offset(minutes);
      choices.push({ ms, label: "UTC" + suffix, start: day + "T" + time + suffix.replace("−", "-") });
    }
    return choices.sort((a, b) => a.ms - b.ms);
  } catch {
    return [];
  }
}

export function draftTime(slot, zoneId = slot?.zoneId || here) {
  if (!slot) return { day: "", time: "", zoneId, choice: "" };
  const ms = Date.parse(slot.startsAt);
  return { ...parts(ms, zoneId), zoneId, choice: String(ms) };
}

export function stamp(value, zone = here) {
  return new Intl.DateTimeFormat("en-GB", {
    weekday: "short", month: "short", day: "numeric", year: "numeric",
    hour: "2-digit", minute: "2-digit", timeZone: zone, timeZoneName: "longOffset",
  }).format(new Date(value));
}

export function formatTime(value) {
  return new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(new Date(value));
}

export function lengthOf(slot) {
  return (Date.parse(slot.endsAt) - Date.parse(slot.startsAt)) / 60000;
}
