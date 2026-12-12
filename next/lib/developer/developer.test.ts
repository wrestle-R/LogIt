import assert from "node:assert/strict";
import test from "node:test";
import { strFromU8, unzipSync } from "fflate";
import { backupSchema, backupZip, planHistory } from "./backup";
import { embedSchema, gallery, nextDayBoundary, publicProjection, renderSvg, sampleActivities } from "./embeds";
import { achievementProgress, batchSchema, increments, zone } from "./schema";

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
  const activities = new Map([["one", { name: "private", dailyCounts: { "2026-12-02": 10 } }]]);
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
