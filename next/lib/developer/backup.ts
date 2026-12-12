import { strToU8, zipSync } from "fflate";
import { z } from "zod";
import { count } from "../model.mjs";
import { activeDates, achievementSchema, date, id } from "./schema";

const safeNumber = z.number().int().min(0).max(Number.MAX_SAFE_INTEGER);
const savedActivity = z.object({
  name: z.string().min(1),
  description: z.string().optional(),
  sleepSummaries: z.record(date, z.object({
    bedtime: z.number().int(), wakeTime: z.number().int(),
    breaks: z.array(z.number().int()).optional(),
    edited: z.boolean().optional(), healthConnect: z.boolean().optional(),
  }).refine(({ bedtime, wakeTime, breaks = [] }) => {
    const times = [bedtime, ...breaks, wakeTime];
    return breaks.length % 2 === 0 && times.every((time, i) => i === 0 || time > times[i - 1]);
  }, "Sleep and wake times must be in order")).optional(),
  completions: z.array(date).max(50_000).optional(),
  dailyCounts: z.record(date, safeNumber).optional(),
  logOps: z.record(id, z.boolean()).optional(),
  order: z.number().finite().optional(), color: safeNumber.optional(),
  longestStreak: safeNumber.optional(), currentStreak: safeNumber.optional(),
  goal: z.object({ period: z.enum(["daily", "weekly"]), target: z.number().int().min(1).max(999), since: date }).nullable().optional(),
  createdAt: z.iso.datetime().optional(),
});
export const historyRow = z.object({
  id, deletedAt: z.iso.datetime().optional(), activity: savedActivity,
});
export const savedAchievement = achievementSchema.extend({ id });
export const backupSchema = z.looseObject({
  format: z.literal("logit.backup.v1"),
  history: z.array(historyRow).max(450),
  achievements: z.array(savedAchievement).max(450).default([]),
}).refine(backup => backup.history.length + backup.achievements.length <= 450, "Import up to 450 activities and achievements at a time");
export type Backup = z.infer<typeof backupSchema>;
export type HistoryRow = z.infer<typeof historyRow>;
export const deletedMode = z.enum(["skip", "archive", "active"]);
export type DeletedMode = z.infer<typeof deletedMode>;

export function planHistory(backup: Backup, occupied: Map<string, { deleted: boolean; row?: HistoryRow }>, mode: DeletedMode) {
  const seen = new Set<string>();
  return backup.history.map(row => {
    const desired = row.deletedAt && mode === "archive" ? "archive" : "active";
    const existing = occupied.get(row.id);
    const duplicate = seen.has(row.id);
    seen.add(row.id);
    const status = duplicate ? "duplicate in file"
      : row.deletedAt && mode === "skip" ? "skipped deleted"
        : existing?.row && JSON.stringify(normalize(existing.row.activity)) === JSON.stringify(normalize(row.activity))
          && existing.deleted === (desired === "archive") ? "already present"
            : existing ? "conflict" : desired === "archive" ? "will import to archive" : "will import as active";
    return { id: row.id, name: row.activity.name, deletedAt: row.deletedAt ?? null, status };
  });
}
function normalize(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(normalize);
  if (value && typeof value === "object") return Object.fromEntries(Object.entries(value).sort(([a], [b]) => a.localeCompare(b)).map(([key, value]) => [key, normalize(value)]));
  return value;
}
const csv = (rows: unknown[][]) => rows.map(row => row.map(field => {
  const value = String(field ?? "");
  const safe = /^[\s]*[=+@-]|^[\t\r\n]/.test(value) && typeof field === "string" ? "'" + value : value;
  return '"' + safe.replaceAll('"', '""') + '"';
}).join(",")).join("\r\n") + "\r\n";

export function backupZip(backup: Backup) {
  const history: unknown[][] = [["id", "name", "status", "deleted_at", "order", "color", "goal_period", "goal_target", "goal_since"]];
  const logs: unknown[][] = [["activity_id", "date", "count", "activity_status"]];
  const achievements: unknown[][] = [["id", "name", "activity_id", "metric", "threshold"]];
  const recordRows: unknown[][] = [["section", "record"]];
  for (const row of backup.history) {
    const { activity, id, deletedAt } = row;
    const status = deletedAt ? "deleted" : "active";
    history.push([id, activity.name, status, deletedAt, activity.order, activity.color, activity.goal?.period, activity.goal?.target, activity.goal?.since]);
    for (const day of activeDates(activity)) logs.push([id, day, count(activity, day), status]);
  }
  for (const item of backup.achievements) achievements.push([item.id, item.name, item.activityId, item.metric, item.threshold]);
  for (const [section, values] of Object.entries(backup)) {
    if (["history", "achievements"].includes(section)) continue;
    for (const value of Array.isArray(values) ? values : [values]) recordRows.push([section, JSON.stringify(value)]);
  }
  return zipSync({
    "logit.json": strToU8(JSON.stringify(backup, null, 2)), "activities.csv": strToU8(csv(history)),
    "counts.csv": strToU8(csv(logs)), "achievements.csv": strToU8(csv(achievements)), "account.csv": strToU8(csv(recordRows)),
  });
}
