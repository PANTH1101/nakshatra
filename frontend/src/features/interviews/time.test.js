import { expect, it } from "vitest";
import { resolveTimes, draftTime, lengthOf, stamp, intervalEnd } from "./time.js";
import { joiningLink, query } from "./model.js";

it("keeps UTC offsets across midnight in half and quarter-hour regions", () => {
  expect(resolveTimes("2028-02-29","00:30","Asia/Kolkata")[0].start).toBe("2028-02-29T00:30+05:30");
  expect(resolveTimes("2028-02-29","00:30","Asia/Kathmandu")[0].start).toBe("2028-02-29T00:30+05:45");
  expect(resolveTimes("2027-02-29","10:00","UTC")).toHaveLength(0);
  expect(resolveTimes("2027-01-01","15:30","Missing/City")).toHaveLength(0);
});

it("rejects clock gaps and offers both explicit offsets for repeated wall times", () => {
  expect(resolveTimes("2027-03-14","02:15","America/New_York")).toHaveLength(0);
  const choices = resolveTimes("2027-11-07","01:15","America/New_York");
  expect(choices.map(x=>x.start)).toEqual(["2027-11-07T01:15-04:00","2027-11-07T01:15-05:00"]);
  expect(draftTime({startsAt:new Date(choices[1].ms).toISOString(),zoneId:"America/New_York"}).choice)
    .toBe(String(choices[1].ms));
  expect(stamp(choices[1].ms,"America/New_York")).toContain("GMT-05:00");
});

it("measures elapsed time over DST and distinguishes summer and winter", () => {
  const zone = "Europe/London";
  expect(resolveTimes("2028-01-15","11:30",zone)[0].start).toContain("+00:00");
  expect(resolveTimes("2028-07-15","11:30",zone)[0].start).toContain("+01:00");
  expect(lengthOf({startsAt:"2027-03-14T01:45-05:00",endsAt:"2027-03-14T03:30-04:00"})).toBe(45);
});

it("keeps recruiter filters off applicant requests and clamps hostile links", () => {
  const input = new URLSearchParams("jobId=67edc417-8136-4fe6-ae21-736053572411&view=PAST&page=1001&status=anything");
  expect(query(input,false)).toEqual({ view:"PAST",page:0,size:10 });
  expect(query(input,true).jobId).toBe(input.get("jobId"));
  for (const url of ["javascript:alert(1)","http://meet.example.invalid","https://user@host.invalid","https://127.0.0.1","https://localhost"]) {
    expect(joiningLink(url)).toBeNull();
  }
});

it("shows the end date across midnight and both offsets across a clock change", () => {
  expect(intervalEnd({ startsAt:"2028-02-28T23:45Z", endsAt:"2028-02-29T00:30Z" }, "UTC"))
    .toContain("29 Feb 2028");
  expect(intervalEnd({ startsAt:"2027-11-07T05:45Z", endsAt:"2027-11-07T06:30Z" }, "America/New_York"))
    .toContain("GMT-05:00");
});
