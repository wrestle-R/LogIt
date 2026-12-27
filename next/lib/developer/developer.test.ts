import assert from "node:assert/strict";
import test from "node:test";
import { strFromU8, unzipSync } from "fflate";
import { backupSchema, backupZip, planHistory, type HistoryRow } from "./backup";
import { embedSchema, gallery, nextDayBoundary, publicProjection, renderSvg, sampleActivities } from "./embeds";
import { achievementProgress, activeDateCounts, activeDates, activityStats, batchSchema, countActiveDates, increments, zone, type Activity } from "./schema";

test("default count and batch stay positive and only target the canonical date", () => {
  const batch = batchSchema.parse({ entries: [{ activityId: "one" }, { activityId: "one", count: 2 }] });
  const updates = increments(batch, new Map([["one", { name: "Read", completions: ["2026-12-02"] }]]),
    "Asia/Kolkata", new Date("2026-12-01T20:00:00Z"));
  assert.deepEqual(updates.map(({ day, count, delta }) => ({ day, count, delta })), [{ day: "2026-12-02", count: 4, delta: 3 }]);
  for (const input of [{ count: 0 }, { count: -1 }, { count: 1.5 }, { count: 101 }, { date: "2026-11-30" }, { set: 3 }]) {
    assert.equal(batchSchema.safeParse({ entries: [{ activityId: "one", ...input }] }).success, false);
  }
  assert.equal(zone.safeParse("not-a-zone").success, false);
});

test("all 25 embeds render, and projections expose only the explicitly selected field", () => {
  const today = "2026-12-02";
  const sample = sampleActivities(today);
  assert.equal(gallery.length, 25);
  for (const [template, title, category, field] of gallery) {
    const config = embedSchema.parse({
      template, title, field, footer: false,
      activities: [...sample].slice(0, category === "Multi-activity" ? 3 : 1).map(([id], i) => ({ id, title: "Public " + i })),
      ...(field === "milestone" ? { achievementId: "test" } : {}),
    });
    const result = publicProjection(config, sample, today, { name: "Private goal", activityId: "sample-0", metric: "counts", threshold: 20 });
    assert.equal(result.series.length, config.activities.length, template);
    assert.ok(renderSvg(result).endsWith("</svg>"), template);
    const encoded = JSON.stringify(result);
    for (const privateValue of ["sample-0", "Reading", "Private goal", "completions", "dailyCounts"]) {
      assert.ok(!encoded.includes(privateValue), `${template} leaked ${privateValue}`);
    }
  }
  const invalid = { template: "today", title: "Count", field: "daily", footer: false, activities: [{ id: "sample-0", title: "Public" }] };
  assert.equal(embedSchema.safeParse(invalid).success, false);
});

test("milestone badge hides threshold and progress, SVG escapes user-provided titles", () => {
  const activities = new Map<string, Activity>([["one", { name: "private", dailyCounts: { "2026-12-02": 10 } }]]);
  const achievement = { name: "private goal", activityId: "one", metric: "counts", threshold: 8 } as const;
  const state = publicProjection({
    template: "milestone", field: "milestone", title: "<script>x</script>", footer: false,
    achievementId: "ach", activities: [{ id: "one", title: "public" }],
  }, activities, "2026-12-02", achievement);
  assert.deepEqual(state.series, [{ title: "public", reached: true }]);
  assert.ok(renderSvg(state).includes("&lt;script&gt;"));
  assert.ok(!renderSvg(state).includes("<script>"));
});

test("achievement totals use legacy completions and best streak derives from historical dates", () => {
  const activity = { name: "Private", completions: ["2026-12-01", "2026-12-02"], dailyCounts: { "2026-12-02": 4, "2026-12-06": 1 } };
  for (const [metric, progress] of [["counts", 6], ["activeDays", 3], ["streak", 2]] as const) {
    assert.deepEqual(achievementProgress(activity, { activityId: "one", name: "Milestone", threshold: 4, metric }),
      { progress, threshold: 4, reached: progress >= 4 });
  }
});

test("canonical day boundary uses timezone rules on a DST transition", () => {
  assert.equal(nextDayBoundary(Date.parse("2026-11-01T04:01:00Z"), "America/New_York"), Date.parse("2026-11-02T05:00:00Z"));
});

test("export carries deleted rows and formatted counts; import requires explicit handling and detects duplicates and conflicts", () => {
  const active = { id: "one", activity: { name: "=Spreadsheet Formula", completions: ["2026-12-02"] } };
  const deleted = { id: "two", deletedAt: "2026-12-01T05:00:00.000Z", activity: { name: "Evening walks" } };
  const backup = backupSchema.parse({ format: "logit.backup.v1", history: [active, deleted] });
  const files = unzipSync(backupZip(backup));
  assert.equal(JSON.parse(strFromU8(files["logit.json"])).history[1].deletedAt, deleted.deletedAt);
  assert.match(strFromU8(files["activities.csv"]), /'=Spreadsheet Formula/);
  assert.match(strFromU8(files["counts.csv"]), /"one","2026-12-02","1","active"/);
  assert.equal(planHistory(backup, new Map(), "active")[1].status, "will import as active");
  assert.equal(planHistory(backup, new Map(), "archive")[1].status, "will import to archive");
  assert.deepEqual(planHistory({ ...backup, history: [active, deleted, active] }, new Map([["one", { deleted: true }]]), "skip")
    .map(row => row.status), ["conflict", "skipped deleted", "duplicate in file"]);
});

test("public embed appearance can be dark, light or transparent", () => {
  const config = embedSchema.parse({
    template: "total", title: "Totals", field: "total", footer: false,
    activities: [{ id: "sample-0", title: "Books" }],
  });
  const today = "2026-12-02";
  const sample = sampleActivities(today);
  const dark = renderSvg(publicProjection(config, sample, today));
  const light = renderSvg(publicProjection({ ...config, theme: "light" }, sample, today));
  const transparent = renderSvg(publicProjection({ ...config, theme: "transparent" }, sample, today));
  assert.match(dark, /#1a1f1c/);
  assert.match(light, /#f7faf8/);
  assert.doesNotMatch(transparent, /#1a1f1c|#f7faf8/);
  assert.match(transparent, /prefers-color-scheme/);
});

test("backup preserves split sleep and rejects incomplete breaks", () => {
  const backup = (breaks: number[]) => ({ format: "logit.backup.v1", history: [
    { id: "sleep", activity: { name: "Rest", sleepSummaries: {
      "2026-12-01": { bedtime: 1000, wakeTime: 5000, breaks },
    } } },
  ] });
  assert.deepEqual(backupSchema.parse(backup([2000, 3000])).history[0].activity.sleepSummaries?.["2026-12-01"].breaks, [2000, 3000]);
  assert.equal(backupSchema.safeParse(backup([2000])).success, false);
  assert.equal(backupSchema.safeParse(backup([3000, 2000])).success, false);
});

test("activeDates, counts, and streaks handle legacy, invalid, leap-day, and inherited entries", () => {
  const dailyCounts = Object.create({ "2024-02-27": 9 }) as Record<string, number>;
  dailyCounts["2024-02-28"] = 0;
  dailyCounts["2024-02-29"] = 3;
  dailyCounts["2024-03-01"] = 1;
  dailyCounts["2024-03-02"] = -2;
  dailyCounts["2024-03-03"] = 0;
  const activity = {
    name: "Mixed",
    completions: ["2024-02-28", "2024-02-28", "2023-02-29", "2024-03-05", "bad-date"],
    dailyCounts,
  };
  assert.deepEqual(activeDates(activity), ["2024-02-28", "2024-02-29", "2024-03-01", "2024-03-05"]);
  assert.equal(countActiveDates(activity), 4);
  assert.deepEqual(achievementProgress(activity, { activityId: "m", name: "C", metric: "counts", threshold: 5 }), {
    progress: 8, threshold: 5, reached: true,
  });
  assert.deepEqual(achievementProgress(activity, { activityId: "m", name: "D", metric: "activeDays", threshold: 5 }), {
    progress: 4, threshold: 5, reached: false,
  });
  assert.deepEqual(achievementProgress(activity, { activityId: "m", name: "S", metric: "streak", threshold: 3 }), {
    progress: 3, threshold: 3, reached: true,
  });
  assert.deepEqual(activityStats(activity, "2024-03-05"), {
    today: 1, total: 8, activeDays: 4, streak: 1, longestStreak: 3,
  });
  assert.deepEqual(activeDates({
    name: "InvalidCount",
    completions: ["2024-03-03"],
    dailyCounts: { "2024-03-03": "invalid" as unknown as number },
  }), []);
});

test("windowed embed projections match weekday, weekly, moving, running, and active aggregations", () => {
  const today = "2024-03-03";
  const activities = new Map<string, Activity>([
    ["a", {
      name: "Read",
      completions: ["2024-02-29", "2024-02-29"],
      dailyCounts: { "2024-02-26": 2, "2024-02-28": 5, "2024-03-03": 4 },
    }],
    ["b", {
      name: "Walk",
      completions: ["2024-02-26"],
      dailyCounts: { "2024-03-03": 2 },
    }],
  ]);

  const weekday = publicProjection({
    template: "weekday", title: "Weekdays", field: "active", footer: false,
    activities: [{ id: "a", title: "Read" }],
  }, activities, today);
  assert.deepEqual(weekday.series[0].points, [
    { label: "Mon", value: 1 },
    { label: "Tue", value: 0 },
    { label: "Wed", value: 1 },
    { label: "Thu", value: 1 },
    { label: "Fri", value: 0 },
    { label: "Sat", value: 0 },
    { label: "Sun", value: 1 },
  ]);

  const weekly = publicProjection({
    template: "weekly", title: "Weekly", field: "daily", footer: false,
    activities: [{ id: "a", title: "Read" }],
  }, activities, today);
  assert.equal(weekly.series[0].points?.length, 12);
  assert.deepEqual(weekly.series[0].points?.at(-1), { date: "2024-02-26", value: 12 });

  const moving = publicProjection({
    template: "moving", title: "Moving", field: "daily", footer: false,
    activities: [{ id: "a", title: "Read" }],
  }, activities, today);
  assert.equal(moving.series[0].points?.length, 36);
  assert.deepEqual(moving.series[0].points?.at(-1), { date: "2024-03-03", value: 1.7 });

  const running = publicProjection({
    template: "running", title: "Running", field: "daily", footer: false,
    activities: [{ id: "a", title: "Read" }],
  }, activities, today);
  assert.equal(running.series[0].points?.length, 60);
  assert.equal(running.series[0].points?.at(-1)?.value, 12);

  const frequency = publicProjection({
    template: "frequency", title: "Freq", field: "active", footer: false,
    activities: [{ id: "a", title: "Read" }],
  }, activities, today);
  assert.deepEqual(frequency.series[0], { title: "Read", value: 4, target: 28 });

  const activeCount = publicProjection({
    template: "active", title: "Active", field: "active", footer: false,
    activities: [{ id: "a", title: "Read" }],
  }, activities, today);
  assert.deepEqual(activeCount.series[0], { title: "Read", value: 4 });

  const stack = publicProjection({
    template: "stack", title: "Stack", field: "daily", footer: false,
    activities: [{ id: "a", title: "Read" }, { id: "b", title: "Walk" }],
  }, activities, today);
  assert.equal(stack.series.length, 2);
  assert.deepEqual(stack.series[0].points?.at(-1), { date: "2024-03-03", value: 4 });
  assert.deepEqual(stack.series[1].points?.at(-1), { date: "2024-03-03", value: 2 });
});

test("planHistory ignores object key order and undefined optionals, and flags value or archive conflicts", () => {
  const imported = backupSchema.parse({
    format: "logit.backup.v1",
    history: [
      {
        id: "same",
        activity: {
          name: "Read",
          completions: ["2026-12-01", "2026-12-02"],
          dailyCounts: { "2026-12-01": 2, "2026-12-02": 3 },
          goal: { period: "daily", target: 2, since: "2026-12-01" },
          sleepSummaries: {
            "2026-12-01": { bedtime: 1000, wakeTime: 5000, breaks: [2000, 3000], edited: true },
          },
        },
      },
      {
        id: "changed",
        activity: {
          name: "Walk",
          completions: ["2026-12-01", "2026-12-02"],
          dailyCounts: { "2026-12-01": 1, "2026-12-02": 2 },
        },
      },
      {
        id: "archived-mismatch",
        deletedAt: "2026-12-03T00:00:00.000Z",
        activity: { name: "Stretch" },
      },
    ],
  });

  const occupied = new Map<string, { deleted: boolean; row: HistoryRow }>([
    ["same", {
      deleted: false,
      row: {
        id: "same",
        activity: {
          description: undefined,
          sleepSummaries: {
            "2026-12-01": { edited: true, breaks: [2000, 3000], wakeTime: 5000, bedtime: 1000 },
          },
          goal: { since: "2026-12-01", target: 2, period: "daily" },
          dailyCounts: { "2026-12-02": 3, "2026-12-01": 2 },
          completions: ["2026-12-01", "2026-12-02"],
          name: "Read",
        },
      },
    }],
    ["changed", {
      deleted: false,
      row: {
        id: "changed",
        activity: {
          name: "Walk",
          completions: ["2026-12-01", "2026-12-02"],
          dailyCounts: { "2026-12-01": 1, "2026-12-02": 3 },
        },
      },
    }],
    ["archived-mismatch", {
      deleted: false,
      row: { id: "archived-mismatch", activity: { name: "Stretch" } },
    }],
  ]);

  assert.deepEqual(
    planHistory(imported, occupied, "archive").map(row => row.status),
    ["already present", "conflict", "conflict"],
  );
  assert.deepEqual(
    planHistory(imported, occupied, "active").map(row => row.status),
    ["already present", "conflict", "already present"],
  );
});

test("backupZip exports sorted active date counts and escapes quoted CSV fields", () => {
  const mixed = {
    id: "mixed-1",
    activity: {
      name: 'Read "Deep" + Notes',
      completions: ["2024-02-29", "2024-02-29", "2024-02-28"],
      dailyCounts: { "2024-02-29": 4, "2024-03-01": 2, "2024-03-02": 0 },
    },
  };
  const archived = {
    id: "arch-2",
    deletedAt: "2024-03-05T10:00:00.000Z",
    activity: {
      name: "Walk",
      completions: ["2024-03-01"],
    },
  };
  assert.deepEqual(activeDateCounts(mixed.activity), [
    ["2024-02-28", 1],
    ["2024-02-29", 4],
    ["2024-03-01", 2],
  ]);
  const backup = backupSchema.parse({ format: "logit.backup.v1", history: [mixed, archived] });
  const files = unzipSync(backupZip(backup));
  assert.match(strFromU8(files["activities.csv"]), /"mixed-1","Read ""Deep"" \+ Notes","active"/);
  assert.equal(
    strFromU8(files["counts.csv"]),
    [
      '"activity_id","date","count","activity_status"',
      '"mixed-1","2024-02-28","1","active"',
      '"mixed-1","2024-02-29","4","active"',
      '"mixed-1","2024-03-01","2","active"',
      '"arch-2","2024-03-01","1","deleted"',
    ].join("\r\n") + "\r\n",
  );
});

test("streak and active date validation handle century rules, year boundaries, fractional overlaps, and malformed dates", () => {
  const activity: Activity = {
    name: "Edge dates",
    completions: [
      "2000-02-28", "2000-02-29", "2000-03-01",
      "1900-02-28", "1900-02-29", "1900-03-01",
      "0000-01-01", "0000-01-02", "9999-12-31",
      "2024- 1-01", "2024-01-1", "2024-02-30", "2026-12-31",
      123 as unknown as string,
    ],
    dailyCounts: {
      "2027-01-01": 2,
      "2027-01-02": 1,
      "2027-01-03": 3,
      "2026-12-31": 0.5,
      "2024-04-31": 4,
      "2025-05-01": 0,
      "2025-05-02": -3,
      "1900-03-01": NaN,
      "2000-02-28": -1,
    },
  };
  assert.deepEqual(activeDateCounts(activity), [
    ["0000-01-01", 1],
    ["0000-01-02", 1],
    ["1900-02-28", 1],
    ["1900-03-01", 1],
    ["2000-02-28", 1],
    ["2000-02-29", 1],
    ["2000-03-01", 1],
    ["2026-12-31", 1],
    ["2027-01-01", 2],
    ["2027-01-02", 1],
    ["2027-01-03", 3],
    ["9999-12-31", 1],
  ]);
  assert.equal(countActiveDates(activity), 12);
  assert.deepEqual(achievementProgress(activity, {
    activityId: "edge", name: "Four in a row", metric: "streak", threshold: 4,
  }), { progress: 4, threshold: 4, reached: true });
  assert.equal(activityStats(activity, "2027-01-03").longestStreak, 4);
  assert.equal(activityStats(activity, "2027-01-03").streak, 4);
  assert.equal(activityStats(activity, "2027-01-03").activeDays, 12);

  assert.equal(achievementProgress({
    name: "Century non-leap",
    completions: ["1900-02-28", "1900-03-01"],
  }, {
    activityId: "c", name: "Two days", metric: "streak", threshold: 2,
  }).progress, 2);
  assert.equal(achievementProgress({
    name: "Empty",
    completions: [],
    dailyCounts: { "2026-01-01": 0 },
  }, {
    activityId: "e", name: "One day", metric: "streak", threshold: 1,
  }).progress, 0);
});
