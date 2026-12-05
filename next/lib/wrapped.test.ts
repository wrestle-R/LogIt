import assert from "node:assert/strict";
import test from "node:test";
import { prepareWrapped } from "./wrapped";

test("counts old and new records once, ignores invalid and future dates, and offers logged years", () => {
  const wrapped = prepareWrapped([{
    id: "read",
    name: "Read",
    completions: ["2023-02-28", "2023-02-29", "2024-02-29", "2024-02-29", "2024-03-02"],
    dailyCounts: { "2024-02-29": 3, "2024-03-01": 2, "2024-03-02": 0, "2024-03-03": 12, "2024-02-01": -5 },
  }], "2024-03-02");
  const recap = wrapped.recap(2024);
  assert.deepEqual(wrapped.years, [2024, 2023]);
  assert.equal(recap.logs, 6);
  assert.equal(recap.days, 3);
  assert.deepEqual(recap.months.slice(0, 4), [0, 3, 3, 0]);
  assert.deepEqual(recap.busiestMonths, [1, 2]);
  assert.deepEqual(recap.busiestDay, { day: "2024-02-29", logs: 3, ties: 1 });
  assert.equal(wrapped.recap(2023).yearToDate, false);
});

test("distinguishes activity streaks from consecutive days with any log, within the year", () => {
  const recap = prepareWrapped([
    { id: "walk", name: "Walk", completions: ["2023-12-31", "2024-01-01", "2024-01-02", "2024-01-05"] },
    { id: "read", name: "Read", dailyCounts: { "2024-01-03": 8, "2024-01-04": 1 } },
    { id: "empty", name: "Empty" },
  ], "2025-01-01").recap(2024);
  assert.deepEqual(recap.activityStreak, { name: "Walk", start: "2024-01-01", end: "2024-01-02", days: 2 });
  assert.deepEqual(recap.streak, { start: "2024-01-01", end: "2024-01-05", days: 5 });
  assert.equal(recap.leaders[0].name, "Read");
  assert.equal(recap.activities, 2);
});

test("keeps a zero-log current year selectable without creating a streak or ranking", () => {
  const wrapped = prepareWrapped([], "2026-01-01");
  const recap = wrapped.recap(2026);
  assert.deepEqual(wrapped.years, [2026]);
  assert.equal(recap.yearToDate, true);
  assert.deepEqual(recap.leaders, []);
  assert.equal(recap.streak, null);
  assert.equal(recap.busiestDay, null);
  assert.equal(recap.logs, 0);
});

test("reports all tied leaders even when the recap only shows the first four", () => {
  const activities = ["Read", "Write", "Stretch", "Walk", "Cycle"].map((name, id) => ({
    id: String(id), name, dailyCounts: { "2025-01-01": 2, "2025-02-01": 2 },
  }));
  const recap = prepareWrapped(activities, "2025-03-02").recap(2025);
  assert.equal(recap.leadersTied, 5);
  assert.equal(recap.leaders.length, 4);
  assert.deepEqual(recap.busiestMonths, [0, 1]);
  assert.deepEqual(recap.busiestDay, { day: "2025-01-01", logs: 10, ties: 2 });
});
