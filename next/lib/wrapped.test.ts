import assert from "node:assert/strict";
import test from "node:test";
import { prepareWrapped } from "./wrapped";

test("annual sleep includes split nights outside the last thirty", () => {
  const sleepSummaries = Object.fromEntries(Array.from({ length: 31 }, (_, index) => {
    const day = `2025-01-${String(index + 1).padStart(2, "0")}`;
    const wakeTime = Date.parse(day + "T07:00:00Z");
    return [day, index === 0
      ? { wakeTime, bedtime: wakeTime - 570 * 60_000, breaks: [wakeTime - 510 * 60_000, wakeTime - 480 * 60_000] }
      : { wakeTime, bedtime: wakeTime - 420 * 60_000 }];
  }));
  const { sleep } = prepareWrapped([{ id: "s", name: "Sleep", sleepSummaries }], "2026-01-02").recap(2025);
  assert.ok(sleep);
  assert.equal(sleep.nights, 31);
  assert.equal(sleep.splitNights, 1);
  assert.equal(sleep.averageMinutes, 424);
  assert.equal(sleep.longest.minutes, 540);
  assert.equal(sleep.uninterrupted.minutes, 480);
  assert.equal(sleep.chart.length, 30);
  assert.equal(sleep.chart[0].day, "2025-01-02");
  assert.ok(sleep.chart.every(night => night.duration === night.uninterrupted));
});

test("one date per weekday stays tied despite a 53rd Wednesday and repeat logs", () => {
  const completions = Array.from({ length: 7 }, (_, i) => `2025-01-0${i + 1}`);
  const recap = prepareWrapped([
    { id: "a", name: "Read", completions, dailyCounts: { "2025-01-01": 30 } },
    { id: "b", name: "Walk", completions: ["2025-01-01"] },
  ], "2026-01-01").recap(2025);
  assert.equal(recap.leaders[0].activeDays, 7);
  assert.equal(recap.leaders[0].logs, 36);
  assert.deepEqual(recap.weekdays?.busiest, [0, 1, 2, 3, 4, 5, 6]);
  assert.equal(recap.highlights.rhythm?.lead, null);
});

test("weekday highlights count distinct finished dates and rhythm compares rates", () => {
  const recap = prepareWrapped([{ id: "a", name: "Read",
    completions: ["2026-01-03", "2026-01-10", "2026-01-17", "2026-01-24", "2026-01-31", "2026-02-01"],
  }], "2026-02-01").recap(2026);
  assert.equal(recap.leaders[0].activeDays, 6);
  assert.deepEqual(recap.weekdays?.busiest, [5]);
  assert.equal(recap.highlights.rhythm?.weekend.logged, 5);
  assert.equal(recap.highlights.rhythm?.lead, "weekend");
});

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
  assert.deepEqual([...recap.dailyTotals].sort(), [["2024-02-29", 3], ["2024-03-01", 2], ["2024-03-02", 1]]);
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

test("unlocks chapters independently for mixed histories", () => {
  const today = "2026-02-02";
  const jan30 = "2026-01-30";
  const jan31 = "2026-01-31";
  const feb1 = "2026-02-01";
  const read = (dailyCounts: Record<string, number>) => ({ id: "read", name: "Read", dailyCounts });
  const walk = (dailyCounts: Record<string, number>) => ({ id: "walk", name: "Walk", dailyCounts });
  const cases = [
    { activities: [], expected: [false, false, false, false] },
    { activities: [read({ [jan30]: 300 }), walk({ [jan30]: 6 })], expected: [false, false, false, false] },
    { activities: [read({ [jan30]: 1, [jan31]: 1 })], expected: [true, false, true, false] },
    { activities: [read({ [jan30]: 6 }), walk({ [feb1]: 2 })], expected: [true, true, false, true] },
    { activities: [read({ [jan31]: 2 }), walk({ [feb1]: 2 })], expected: [true, false, true, true] },
    { activities: [read({ [jan31]: 3 }), walk({ [feb1]: 2 })], expected: [true, true, true, true] },
  ];
  for (const { activities, expected: [story, guess, streak, months] } of cases) {
    assert.deepEqual(prepareWrapped(activities, today).recap(2026).chapters, { story, guess, streak, months, weekdays: false });
  }
});

test("does not offer an empty past year or carry a December streak into January", () => {
  const habits = [{ id: "walk", name: "Walk", completions: ["2024-02-30", "2025-12-31", "2026-01-01", "2026-01-02"] }];
  const wrapped = prepareWrapped(habits, "2026-01-01");
  assert.deepEqual(wrapped.years, [2026, 2025]);
  assert.equal(wrapped.recap(2025).streak?.days, 1);
  assert.equal(wrapped.recap(2026).streak?.days, 1);
  assert.equal(wrapped.recap(2026).chapters.story, false);
});

test("ranks weekday rates within the observed window and keeps exact ties", () => {
  const completions = [1, 2, 3, 4, 6, 7, 10, 11, 13, 14, 16]
    .map(day => `2024-01-${String(day).padStart(2, "0")}`);
  const report = prepareWrapped([{ id: "walk", name: "Walk", completions }], "2024-01-16").recap(2024).weekdays!;
  assert.equal(report.start, "2024-01-01");
  assert.equal(report.end, "2024-01-15");
  assert.deepEqual(report.weekdays.slice(0, 2), [
    { weekday: 0, quiet: 2, dates: 3 }, { weekday: 1, quiet: 1, dates: 2 },
  ]);
  assert.deepEqual(report.quietest, [4]);
  const tie = prepareWrapped([{ id: "walk", name: "Walk", completions }], "2024-01-15").recap(2024).weekdays!;
  assert.deepEqual(tie.quietest, [4]);
  const tied = prepareWrapped([{ id: "walk", name: "Walk", completions: completions.filter(day => day !== "2024-01-11" && day !== "2024-01-04") }], "2024-01-16").recap(2024).weekdays!;
  assert.deepEqual(tied.quietest, [3, 4]);
});

test("starts after tracking began and handles sparse, consistent, and empty histories", () => {
  const activity = { id: "walk", name: "Walk", completions: ["2023-12-31", "2024-01-01"] };
  const report = prepareWrapped([activity], "2024-01-03").recap(2024).weekdays!;
  assert.equal(report.start, "2024-01-01");
  assert.equal(report.days, 2);
  assert.equal(report.quiet, 1);
  assert.deepEqual(report.quietest, []);
  const consistent = prepareWrapped([activity], "2024-01-02").recap(2024).weekdays!;
  assert.equal(consistent.quiet, 0);
  assert.deepEqual(consistent.quietest, []);
  assert.equal(prepareWrapped([activity], "2024-01-01").recap(2024).weekdays, null);
  assert.equal(prepareWrapped([], "2024-01-16").recap(2024).weekdays, null);
});

test("uses saved nights, prioritizes edits, and excludes invalid, future and duplicate intervals", () => {
  const first = Date.parse("2024-01-01T08:00:00Z");
  const day = 86_400_000;
  const night = (wakeTime: number, hours: number) => ({ bedtime: wakeTime - hours * 3_600_000, wakeTime });
  const history = prepareWrapped([
    { id: "label-only", name: "Sleep", completions: ["2024-01-01"] },
    { id: "tracked", name: "Rest", sleepSummaries: {
      "2023-12-31": night(first - day, 7),
      "2024-01-01": night(first, 5),
      "2024-01-02": { ...night(first + day, 6), healthConnect: true },
      "2024-01-03": night(first + 2 * day, 7),
      "2024-01-04": night(first + 3 * day, 25),
      "2024-01-05": night(first + 4 * day, 0),
      "2024-01-06": night(first + 5 * day + 1, 6),
      "2024-01-07": night(first + 5 * day, 6),
      "2024-02-30": night(first + 4 * day, 6),
    } },
    { id: "duplicate", name: "Night notes", sleepSummaries: {
      "2024-01-01": { ...night(first, 8), healthConnect: true, edited: true },
      "2024-01-03": night(first + day, 6),
    } },
  ], "2024-01-06", first + 5 * day);
  assert.deepEqual(history.years, [2024, 2023]);
  assert.deepEqual(history.recap(2024).sleep, { nights: 3, averageMinutes: 420,
    splitNights: 0, uninterrupted: { day: "2024-01-01", minutes: 480, ties: 1 },
    chart: [8, 6, 7].map((h, i) => ({ day: `2024-01-0${i + 1}`, duration: h * 3600000, uninterrupted: h * 3600000 })),
    shortest: { day: "2024-01-02", minutes: 360, ties: 1 }, longest: { day: "2024-01-01", minutes: 480, ties: 1 }, estimated: 1, imported: 1, edited: 1 });
  assert.equal(history.recap(2023).sleep?.nights, 1);
  assert.equal(prepareWrapped([{ id: "label-only", name: "Sleep" }], "2024-01-06").recap(2024).sleep, null);
});


test("sleep highlights retain tied dates and handle a single saved night", () => {
  const night = (hours: number, day: number) => ({ bedtime: Date.UTC(2024, 0, day) - hours * 3600000, wakeTime: Date.UTC(2024, 0, day) });
  const sleep = prepareWrapped([{ id: "s", name: "S", sleepSummaries: { "2024-01-01": night(9, 1), "2024-01-02": night(5, 2), "2024-01-03": night(9, 3), "2024-01-04": night(5, 4) } }], "2024-01-05").recap(2024).sleep!;
  assert.deepEqual(sleep.longest, { day: "2024-01-01", minutes: 540, ties: 2 });
  assert.deepEqual(sleep.shortest, { day: "2024-01-02", minutes: 300, ties: 2 });
  const single = prepareWrapped([{ id: "s", name: "S", sleepSummaries: { "2024-01-01": night(7, 1) } }], "2024-01-05").recap(2024).sleep!;
  assert.deepEqual(single.shortest, single.longest);
});

test("extra chapters use distinct dates, return gaps, and actual top-activity overlap", () => {
  const recap = prepareWrapped([
    { id: "a", name: "Read", dailyCounts: { "2026-01-01": 10, "2026-01-02": 1, "2026-01-03": 1, "2026-01-12": 2 } },
    { id: "b", name: "Walk", completions: ["2026-01-01", "2026-01-02", "2026-01-03"] },
  ], "2026-02-01").recap(2026);
  assert.deepEqual(recap.highlights.firstMark, { day: "2026-01-01", names: ["Read", "Walk"] });
  assert.deepEqual(recap.highlights.doubleAct, { names: ["Read", "Walk"], days: 3 });
  assert.deepEqual(recap.highlights.comeback, { start: "2026-01-03", end: "2026-01-12", days: 8, logs: 2, ties: 1 });
  assert.equal(recap.highlights.peakDay?.logs, 11);
  assert.equal(recap.highlights.rhythm, null);
});

test("extra chapters remain conditional and do not treat an unfinished gap as a comeback", () => {
  const empty = prepareWrapped([], "2026-12-26").recap(2026).highlights;
  assert(Object.values(empty).every(value => value === null));
  const one = prepareWrapped([{ id: "a", name: "A", completions: ["2026-01-01"] }], "2026-12-26").recap(2026).highlights;
  assert.equal(one.firstMark, null);
  assert.equal(one.comeback, null);
  assert.equal(one.peakDay, null);
  const tied = prepareWrapped([{ id: "a", name: "A", completions: ["2026-01-01", "2026-01-02", "2026-01-03"] }, { id: "b", name: "B", completions: ["2026-01-01", "2026-01-02", "2026-01-03"] }], "2026-12-26").recap(2026);
  assert.equal(tied.highlights.doubleAct, null);
});

test("peak activity counts use the same day and add up to its total", () => {
  const day = "2025-05-27";
  const story = prepareWrapped([
    { id: "a", name: "Reading", completions: [day] },
    { id: "b", name: "Guitar", completions: [day], dailyCounts: { "2025-05-09": 1, [day]: 15 } },
    { id: "c", name: "Morning walks", completions: [day] },
    { id: "d", name: "Cooking", completions: ["2025-05-09"] },
  ], "2026-01-02").recap(2025);
  const peak = story.highlights.peakDay!;
  assert.deepEqual(peak.activities, [
    { name: "Guitar", logs: 15 }, { name: "Reading", logs: 1 }, { name: "Morning walks", logs: 1 },
  ]);
  assert.equal(peak.activities.reduce((sum, activity) => sum + activity.logs, 0), peak.logs);
  assert.equal(story.peakOnReturn, true);
});

test("a comeback leads into the peak only when the two chapters show the same date", () => {
  const recap = (first: number, back: number) => prepareWrapped([
    { id: "g", name: "Guitar", dailyCounts: { "2025-05-09": first, "2025-05-27": back } },
  ], "2026-01-02").recap(2025);
  const story = recap(1, 17);
  assert.equal(story.highlights.comeback?.days, 17);
  assert.equal(story.highlights.peakDay?.logs, 17);
  assert.equal(story.peakOnReturn, true);
  assert.equal(recap(17, 17).peakOnReturn, false);
  assert.equal(recap(1, 1).peakOnReturn, false);
  assert.equal(prepareWrapped([], "2026-01-02").recap(2025).peakOnReturn, false);
});

test("rhythm compares logged dates against the available weekday and weekend dates", () => {
  const completions = Array.from({ length: 31 }, (_, i) => `2026-01-${String(i + 1).padStart(2, "0")}`).filter(day => [0, 6].includes(new Date(day + "T00:00:00Z").getUTCDay()));
  const rhythm = prepareWrapped([{ id: "a", name: "A", completions }], "2026-02-01").recap(2026).highlights.rhythm!;
  assert.equal(rhythm.weekday.logged, 0);
  assert.equal(rhythm.weekend.logged, rhythm.weekend.dates);
});

test("does not select an arbitrary partner when second place ties", () => {
  const days = ["2026-01-01", "2026-01-02", "2026-01-03"];
  const recap = prepareWrapped([
    { id: "a", name: "Read", dailyCounts: { "2026-01-01": 3 }, completions: days },
    { id: "b", name: "Walk", completions: days },
    { id: "c", name: "Run", completions: ["2026-02-01", "2026-02-02", "2026-02-03"] },
  ], "2026-12-26").recap(2026);
  assert.equal(recap.highlights.doubleAct, null);
});

test("weekday comparisons require logged days inside their completed-date window", () => {
  const today = "2026-12-26";
  const recap = (completions: string[]) =>
    prepareWrapped([{ id: "a", name: "A", completions }], today).recap(2026);
  assert.equal(recap(["2026-01-01", "2026-01-02", "2026-01-03", "2026-01-04", today]).highlights.rhythm, null);
  assert.equal(recap(["2026-12-26"]).chapters.weekdays, false);
  assert.equal(recap(["2026-01-01", "2026-12-26"]).chapters.weekdays, false);
  assert.equal(recap(["2026-12-22", "2026-12-23"]).chapters.weekdays, false);
  assert.equal(recap(["2026-01-01", "2026-01-02"]).chapters.weekdays, true);
});

test("split sleep excludes breaks, rejects invalid nights and retains the longest stretch", () => {
  const at = (hour: number, minute = 0) => Date.UTC(2024, 0, 1, hour, minute);
  const sleep = prepareWrapped([{ id: "s", name: "Sleep", sleepSummaries: {
    "2024-01-01": { bedtime: at(2), wakeTime: at(9), breaks: [at(5), at(5, 15)] },
    "2024-01-02": { bedtime: at(1), wakeTime: at(7), breaks: [at(6), at(5)] },
    "2024-01-03": { bedtime: at(0), wakeTime: at(6), breaks: [at(3)] },
  } }], "2024-01-05").recap(2024).sleep!;
  assert.equal(sleep.nights, 1);
  assert.equal(sleep.splitNights, 1);
  assert.equal(sleep.averageMinutes, 405);
  assert.equal(sleep.uninterrupted.minutes, 225);
});

test("recaps share leap days across activities but keep streaks within their year", () => {
  const wrapped = prepareWrapped([
    { id: "a", name: "Walk", completions: ["2024-03-01", "2024-02-29", "2023-12-31", "2024-01-01"] },
    { id: "b", name: "Read", dailyCounts: { "2024-02-28": 1, "2024-02-29": 2, "2025-01-01": 1 } },
  ], "2025-01-02");
  const recap = wrapped.recap(2024);
  assert.deepEqual(recap.streak, { start: "2024-02-28", end: "2024-03-01", days: 3 });
  assert.equal(recap.dailyTotals.get("2024-02-29"), 3);
  assert.equal(recap.weekdays?.days, 366);
  assert.equal(wrapped.recap(2023).logs, 1);
  assert.equal(wrapped.recap(2025).logs, 1);
  assert.deepEqual(wrapped.recap(2024), recap);
});

test("single-pass Wrapped summaries ignore inherited keys and keep earliest ties across sources", () => {
  const dailyCounts = Object.create({ "2025-01-05": 99 }) as Record<string, number>;
  dailyCounts["2025-01-02"] = 2;
  dailyCounts["2025-01-03"] = 2;
  const night = (day: string, hours: number, extra?: { edited?: boolean; healthConnect?: boolean; breaks?: number[] }) => {
    const wakeTime = Date.parse(`${day}T07:00:00Z`);
    return { bedtime: wakeTime - hours * 3_600_000, wakeTime, ...extra };
  };
  const recap = prepareWrapped([
    { id: "b", name: "Beta", dailyCounts },
    { id: "a", name: "Alpha", dailyCounts: { "2025-01-02": 1, "2025-01-03": 1 } },
    { id: "c", name: "Gamma", sleepSummaries: {
      "2025-01-04": night("2025-01-04", 9, { edited: true }),
      "2025-01-03": night("2025-01-03", 5, { healthConnect: true }),
      "2025-01-02": night("2025-01-02", 9),
      "2025-01-01": night("2025-01-01", 5),
    } },
  ], "2026-01-02").recap(2025);
  assert.equal(recap.logs, 6);
  assert.deepEqual(recap.busiestDay, { day: "2025-01-02", logs: 3, ties: 2 });
  assert.deepEqual(recap.activityStreak, { name: "Alpha", start: "2025-01-02", end: "2025-01-03", days: 2 });
  assert.equal(recap.leadersTied, 1);
  assert.deepEqual(recap.sleep?.longest, { day: "2025-01-02", minutes: 540, ties: 2 });
  assert.deepEqual(recap.sleep?.shortest, { day: "2025-01-01", minutes: 300, ties: 2 });
  assert.deepEqual(recap.sleep?.uninterrupted, { day: "2025-01-02", minutes: 540, ties: 2 });
  assert.equal(recap.sleep?.estimated, 2);
  assert.equal(recap.sleep?.imported, 1);
  assert.equal(recap.sleep?.edited, 1);
});

test("weekday totals include leap day and omit today from a partial week", () => {
  const activity = { id: "a", name: "Walk", completions: ["2024-02-26", "2024-02-29", "2024-03-05"] };
  const report = prepareWrapped([activity], "2024-03-05").recap(2024).weekdays!;
  assert.equal(report.days, 8);
  assert.equal(report.quiet, 6);
  assert.deepEqual(report.weekdays.map(row => row.dates), [2, 1, 1, 1, 1, 1, 1]);
  assert.deepEqual(report.weekdays.map(row => row.quiet), [1, 1, 1, 0, 1, 1, 1]);
});
