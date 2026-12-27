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

const monthStarts = [0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334, 365];

function digit(value: string, index: number) {
  const code = value.charCodeAt(index) - 48;
  return code >= 0 && code <= 9 ? code : -1;
}

// Validate YYYY-MM-DD and compute a Gregorian day number in one pass.
// Unlike Date.UTC, this also treats years 0000 through 0099 literally.
function civilDayNumber(day: string) {
  if (typeof day !== "string" || day.length !== 10 || day[4] !== "-" || day[7] !== "-") {
    return NaN;
  }
  const y0 = digit(day, 0), y1 = digit(day, 1), y2 = digit(day, 2), y3 = digit(day, 3);
  const m0 = digit(day, 5), m1 = digit(day, 6);
  const d0 = digit(day, 8), d1 = digit(day, 9);
  if ((y0 | y1 | y2 | y3 | m0 | m1 | d0 | d1) < 0) return NaN;
  const year = y0 * 1000 + y1 * 100 + y2 * 10 + y3;
  const month = m0 * 10 + m1;
  const date = d0 * 10 + d1;
  if (month < 1 || month > 12 || date < 1) return NaN;
  const leap = year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
  const start = monthStarts[month - 1];
  if (date > monthStarts[month] - start + (month === 2 && leap ? 1 : 0)) return NaN;

  const prior = year - 1;
  const leapDays = Math.floor(prior / 4) - Math.floor(prior / 100) + Math.floor(prior / 400);
  return prior * 365 + leapDays + start + (month > 2 && leap ? 1 : 0) + date;
}

function forEachActiveDate(activity: Activity, visit: (day: string, value: number, dayNumber: number) => void) {
  const completions = getCompletionSet(activity.completions);
  function check(day: string) {
    const dayNumber = civilDayNumber(day);
    if (Number.isNaN(dayNumber)) return;
    const value = countWithDates(activity, day, completions);
    if (value > 0) visit(day, value, dayNumber);
  }

  // The same date can appear in both legacy completions and daily counts.
  if (completions) for (const day of completions) check(day);
  for (const day of Object.keys(activity.dailyCounts ?? {})) {
    if (!completions?.has(day)) check(day);
  }
}

function activeDayNumbers(activity: Activity) {
  const days: number[] = [];
  forEachActiveDate(activity, (_day, _value, dayNumber) => days.push(dayNumber));
  return days;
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
      : Math.max(activity.longestStreak ?? 0, longestRun(activeDayNumbers(activity)));
  return { progress, threshold: achievement.threshold, reached: progress >= achievement.threshold };
}

function longestRun(days: number[]) {
  if (days.length === 0) return 0;
  days.sort((a, b) => a - b);
  let previous = days[0];
  let current = 1;
  let longest = 1;
  for (let i = 1; i < days.length; i++) {
    const day = days[i];
    current = day - previous === 1 ? current + 1 : 1;
    if (current > longest) longest = current;
    previous = day;
  }
  return longest;
}

export function activityStats(activity: Activity, today: string) {
  const days = activeDayNumbers(activity);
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
