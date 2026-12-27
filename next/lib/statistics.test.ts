import { test } from "node:test";
import assert from "node:assert/strict";
import { summarizeStatistics } from "./statistics";

test("weekly bars count legacy days once and keep the two ends of the range", () => {
  const dailyCounts = Object.create({ "2026-12-26": 9 });
  dailyCounts["2026-12-27"] = 2;
  const habits = [
    { id: "legacy", completions: ["2026-12-27", "2026-12-27", "2026-10-05"], dailyCounts },
    { id: "mixed", completions: ["2026-12-25", "2026-11-30"], dailyCounts: { "2026-12-25": 4, "2026-10-04": 3 } },
    { id: "empty", completions: [] },
  ];
  const report = summarizeStatistics(habits, 84, "2026-12-27");
  assert.deepEqual(report.bars, [1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 6]);
  assert.equal(report.maxBar, 6);
  assert.deepEqual([...report.perActivityInRange], [["legacy", 3], ["mixed", 5], ["empty", 0]]);
  assert.equal(report.logs, 8);
  assert.equal(report.best, 4);
  assert.equal(report.activeDays, 4);
  assert.equal(report.startLabel, "5 Oct");
  assert.equal(report.todayLabel, "27 Dec");
  assert.equal(report.barLabels[11], "21 Dec: 6 logs");
  assert.equal(report.chartAriaLabel, report.barLabels.join(", "));
  assert.deepEqual(summarizeStatistics([habits[1]], 28, "2026-12-27").bars, [1, 0, 0, 4]);
});

test("daily chart labels include leap day and support empty histories", () => {
  const report = summarizeStatistics([{ id: "walk", completions: ["2024-02-29"] }], 7, "2024-03-02");
  assert.deepEqual(report.bars, [0, 0, 0, 0, 1, 0, 0]);
  assert.equal(report.barLabels[4], "29 Feb: 1 logs");
  assert.equal(summarizeStatistics([], 7, "2024-03-02").logs, 0);
});
