import { z } from "zod";
import { change, count, countWithDates, dayKey, getCompletionSet, streak, total } from "../model.mjs";

export const id = z.string().regex(/^[a-zA-Z0-9_-]{1,128}$/).refine(value => !["__proto__", "constructor", "prototype"].includes(value));
export const date = z.iso.date();
export const title = z.string().trim().min(1).max(80);
export const zone = z.string().max(100).transform((value, ctx) => {
  try { return new Intl.DateTimeFormat("en", { timeZone: value }).resolvedOptions().timeZone; }
  catch { ctx.addIssue({ code: "custom", message: "Invalid time zone" }); return z.NEVER; }
});
export const activityIds = z.array(id).min(1).max(20).refine(ids => new Set(ids).size === ids.length);
export const scopes = z.array(z.enum(["read", "write"])).min(1).max(2).refine(items => new Set(items).size === items.length);
export const connectionSchema = z.object({ name: title, activities: activityIds, scopes });
export const keySchema = connectionSchema.extend({ scopes: z.tuple([z.literal("write")]) }).strict();
export const entry = z.object({ activityId: id, count: z.number().int().min(1).max(100).default(1) }).strict();
export const batchSchema = z.object({ entries: z.array(entry).min(1).max(20) }).strict();
export const retryKey = z.string().regex(/^[\w.:-]{8,128}$/);
export const achievementSchema = z.object({
  name: title, activityId: id, metric: z.enum(["counts", "activeDays", "streak"]),
  threshold: z.number().int().min(1).max(1_000_000),
}).strict();
export type Achievement = z.infer<typeof achievementSchema>;
export type Batch = z.infer<typeof batchSchema>;
export type ConnectionDetails = z.infer<typeof connectionSchema>;
export type Activity = {
  name: string; completions?: string[]; dailyCounts?: Record<string, number>;
  longestStreak?: number; color?: number; order?: number;
  goal?: { period: "daily" | "weekly"; target: number; since: string } | null;
};

function forEachActiveDate(activity: Activity, visit: (day: string, value: number) => void) {
  const completions = getCompletionSet(activity.completions);
  function check(day: string) {
    if (typeof day !== "string" || !z.regexes.date.test(day)) return;
    const value = countWithDates(activity, day, completions);
    if (value > 0) visit(day, value);
  }

  // The same date can appear in both legacy completions and daily counts.
  if (completions) for (const day of completions) check(day);
  for (const day of Object.keys(activity.dailyCounts ?? {})) {
    if (!completions?.has(day)) check(day);
  }
}

export function activeDates(activity: Activity) {
  const days: string[] = [];
  forEachActiveDate(activity, day => days.push(day));
  return days.sort();
}

export function activeDateCounts(activity: Activity): [string, number][] {
  const entries: [string, number][] = [];
  forEachActiveDate(activity, (day, value) => entries.push([day, value]));
  return entries.sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0));
}

export function countActiveDates(activity: Activity) {
  let active = 0;
  forEachActiveDate(activity, () => { active++; });
  return active;
}

export function achievementProgress(activity: Activity, achievement: Achievement) {
  const progress = achievement.metric === "counts" ? total(activity)
    : achievement.metric === "activeDays" ? countActiveDates(activity)
      : Math.max(activity.longestStreak ?? 0, longestRun(activeDates(activity)));
  return { progress, threshold: achievement.threshold, reached: progress >= achievement.threshold };
}

function longestRun(days: string[]) {
  let previous = -Infinity;
  let current = 0;
  let longest = 0;
  for (const day of days) {
    const time = Date.parse(day);
    current = time - previous === 86_400_000 ? current + 1 : 1;
    longest = Math.max(current, longest);
    previous = time;
  }
  return longest;
}

export function activityStats(activity: Activity, today: string) {
  const days = activeDates(activity);
  return {
    today: count(activity, today), total: total(activity), activeDays: days.length,
    streak: streak(activity, today), longestStreak: Math.max(activity.longestStreak ?? 0, longestRun(days)),
  };
}

export function increments(batch: Batch, activities: ReadonlyMap<string, Activity>, timeZone: string, now: Date) {
  const day = dayKey(now, timeZone);
  const totals = new Map<string, number>();
  for (const entry of batch.entries) totals.set(entry.activityId, (totals.get(entry.activityId) ?? 0) + entry.count);
  return [...totals].map(([id, delta]) => {
    const activity = activities.get(id);
    if (!activity) throw new Error("Activity is unavailable");
    const next = change(activity, day, delta);
    const currentStreak = streak(next, day);
    return { id, day, delta, count: count(next, day), patch: {
      dailyCounts: next.dailyCounts, completions: next.completions,
      currentStreak, longestStreak: Math.max(activity.longestStreak ?? 0, currentStreak),
    } };
  });
}
