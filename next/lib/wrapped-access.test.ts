import { test } from "node:test";
import assert from "node:assert/strict";
import { releasedWrappedYear, hasWrappedData, wrappedReplayYear } from "./wrapped-access";

test("Wrapped unlocks on December 25 and keeps the released recap through next December 24", () => {
  assert.equal(releasedWrappedYear("2026-12-24"), 2025);
  assert.equal(releasedWrappedYear("2026-12-25"), 2026);
  assert.equal(releasedWrappedYear("2027-01-01"), 2026);
  assert.equal(releasedWrappedYear("2027-12-24"), 2026);
  assert.equal(releasedWrappedYear("2027-12-25"), 2027);
});

test("entry cards require data from the released year", () => {
  assert.equal(hasWrappedData([], 2026), false);
  assert.equal(hasWrappedData([{ completions: ["2025-01-01"] }], 2026), false);
  assert.equal(hasWrappedData([{ dailyCounts: { "2026-01-01": 0 } }], 2026), false);
  assert.equal(hasWrappedData([{ completions: ["2026-01-01"] }], 2026), true);
  assert.equal(hasWrappedData([{ sleepSummaries: { "2026-01-01": { bedtime: 1767225600000, wakeTime: 1767250800000 } } }], 2026), true);
});

test("invalid and future records do not create an empty entry card", () => {
 assert.equal(hasWrappedData([{completions:["2026-02-30", "2026-12-31"]}],2026,"2026-12-25"),false);
 assert.equal(hasWrappedData([{sleepSummaries:{"2026-01-01":{}}}],2026),false);
});

test("Settings can replay an older recorded year without unlocking this year's recap early", () => {
 const activities = [{completions:["2024-01-01","2026-01-01"]}];
 assert.equal(wrappedReplayYear(activities,"2026-12-24"),2024);
 assert.equal(wrappedReplayYear(activities,"2026-12-25"),2026);
 assert.equal(wrappedReplayYear([],"2026-12-25"),null);
});

test("a duplicate sleep interval cannot unlock two years", () => {
  const night = { bedtime: Date.parse("2025-12-31T22:00Z"), wakeTime: Date.parse("2026-01-01T06:00Z") };
  const activities = [{ sleepSummaries: { "2025-12-31": { ...night, edited: true }, "2026-01-01": night } }];
  assert.equal(hasWrappedData(activities, 2026, "2026-12-26"), false);
  assert.equal(wrappedReplayYear(activities, "2026-12-26"), 2025);
});
