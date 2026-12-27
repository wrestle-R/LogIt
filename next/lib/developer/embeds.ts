import { z } from "zod";
import { count, countWithDates, dayKey, dayRange, getCompletionSet, goalProgress, shiftDay, streak, total } from "../model.mjs";
import { achievementProgress, countActiveDates, id, title, type Achievement, type Activity } from "./schema";

export const gallery = [
  ["calendar", "Year calendar", "Calendar", "daily", "calendar", 365],
  ["quarter", "Quarter calendar", "Calendar", "daily", "calendar", 91],
  ["month", "Month calendar", "Calendar", "daily", "calendar", 31],
  ["week", "Week strip", "Calendar", "daily", "calendar", 7],
  ["activity-days", "Active-day calendar", "Calendar", "active", "calendar", 91],
  ["bars", "Daily bars", "Trend", "daily", "bars", 28],
  ["line", "Daily line", "Trend", "daily", "line", 28],
  ["weekly", "Weekly totals", "Trend", "daily", "weekly", 84],
  ["running", "Running total", "Trend", "daily", "running", 60],
  ["moving", "7-day average", "Trend", "daily", "moving", 42],
  ["streak", "Current streak", "Consistency", "streak", "number"],
  ["best", "Best streak", "Consistency", "streak", "best"],
  ["frequency", "28-day consistency", "Consistency", "active", "frequency", 28],
  ["weekday", "Weekday rhythm", "Consistency", "active", "weekday", 84],
  ["active", "Active days", "Consistency", "active", "number"],
  ["goal", "Goal progress", "Goals", "goal", "progress"],
  ["goal-ring", "Goal ring", "Goals", "goal", "ring"],
  ["remaining", "Remaining to goal", "Goals", "goal", "remaining"],
  ["milestone", "Milestone badge", "Goals", "milestone", "badge"],
  ["achievement", "Achievement progress", "Goals", "milestone", "progress"],
  ["today", "Today’s count", "Summary", "today", "number"],
  ["total", "All-time total", "Summary", "total", "number"],
  ["compare", "Compare totals", "Multi-activity", "total", "compare"],
  ["stack", "Combined activity", "Multi-activity", "daily", "stack", 28],
  ["race", "Compare streaks", "Multi-activity", "streak", "compare"],
] as const;

export type Template = typeof gallery[number];
export type PublicField = Template[3];
export const fields: Record<PublicField, string> = {
  daily: "Counts by date", active: "Active dates", streak: "Streak length", goal: "Goal and progress",
  milestone: "Achievement status", today: "Today’s count", total: "All-time count",
};
export const embedSchema = z.object({
  template: z.enum(gallery.map(item => item[0]) as [Template[0], ...Template[0][]]),
  title,
  activities: z.array(z.object({ id, title }).strict()).min(1).max(6)
    .refine(items => new Set(items.map(item => item.id)).size === items.length),
  field: z.enum(["daily", "active", "streak", "goal", "milestone", "today", "total"]),
  achievementId: id.optional(),
  theme: z.enum(["dark", "light", "transparent"]).optional(),
  footer: z.boolean(),
}).strict().superRefine((value, ctx) => {
  const template = gallery.find(item => item[0] === value.template)!;
  if (template[3] !== value.field) ctx.addIssue({ code: "custom", path: ["field"], message: "Approve the data this chart requires" });
  if (template[2] !== "Multi-activity" && value.activities.length !== 1) ctx.addIssue({ code: "custom", path: ["activities"], message: "Select one activity" });
  if (template[2] === "Multi-activity" && value.activities.length < 2) ctx.addIssue({ code: "custom", path: ["activities"], message: "Select at least two activities" });
  if ((value.field === "milestone") !== Boolean(value.achievementId)) ctx.addIssue({ code: "custom", path: ["achievementId"], message: "Select an achievement for this chart" });
});
export type EmbedConfig = z.infer<typeof embedSchema>;
export type Point = { date?: string; label?: string; value: number };
type Series = { title: string; value?: number; points?: Point[]; target?: number; reached?: boolean };
export type Projection = { template: Template[0]; title: string; series: Series[]; footer: boolean; theme?: EmbedConfig["theme"] };

export function publicProjection(config: EmbedConfig, activities: ReadonlyMap<string, Activity>, today: string, achievement?: Achievement): Projection {
  const template = gallery.find(item => item[0] === config.template)!;
  const [, , , field, view, range] = template;
  const days = range ? dayRange(shiftDay(today, 1 - range), range) : null;
  const series = config.activities.flatMap(({ id, title }): Series[] => {
    const activity = activities.get(id);
    if (!activity) return [];
    if (field === "milestone") {
      if (!achievement || achievement.activityId !== id) return [];
      const { progress, threshold, reached } = achievementProgress(activity, achievement);
      return [view === "badge" ? { title, reached } : { title, value: progress, target: threshold, reached }];
    }
    if (field === "today") return [{ title, value: count(activity, today) }];
    if (field === "total") return [{ title, value: total(activity) }];
    if (field === "streak") {
      const value = view === "best" ? achievementProgress(activity, { name: "", activityId: id, metric: "streak", threshold: 1 }).progress : streak(activity, today);
      return [{ title, value }];
    }
    if (field === "goal") {
      const goal = goalProgress(activity, today);
      if (!goal) return [{ title }];
      return [view === "remaining" ? { title, value: Math.max(0, goal.target - goal.logged) }
        : { title, value: goal.logged, target: goal.target }];
    }
    if (!days) return [{ title, value: countActiveDates(activity) }];
    const completions = getCompletionSet(activity.completions);
    const values = days.map(date => {
      const value = countWithDates(activity, date, completions);
      return field === "active" ? Number(value > 0) : value;
    });
    if (view === "frequency") return [{ title, value: values.reduce((sum, value) => sum + value, 0), target: range }];
    if (view === "weekday") {
      const first = (new Date(days[0]).getUTCDay() + 6) % 7;
      const points = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"].map(label => ({ label, value: 0 }));
      values.forEach((value, i) => { points[(first + i) % 7].value += value; });
      return [{ title, points }];
    }
    if (view === "weekly" || view === "moving") {
      const points: Point[] = [];
      const step = view === "weekly" ? 7 : 1;
      for (let start = 0; start + 7 <= days.length; start += step) {
        let sum = 0;
        for (let i = start; i < start + 7; i++) sum += values[i];
        points.push(view === "weekly" ? { date: days[start], value: sum }
          : { date: days[start + 6], value: Math.round(sum / 7 * 10) / 10 });
      }
      return [{ title, points }];
    }
    let running = 0;
    const points = days.map((date, i) => ({
      date, value: view === "running" ? (running += values[i]) : values[i],
    }));
    return [{ title, points }];
  });
  return { template: config.template, title: config.title, series, footer: config.footer, theme: config.theme ?? "dark" };
}

export function nextDayBoundary(now: number, timeZone: string) {
  const current = dayKey(new Date(now), timeZone);
  let low = now;
  let high = now + 27 * 3_600_000;
  while (high - low > 1) {
    const middle = Math.floor((high + low) / 2);
    if (dayKey(new Date(middle), timeZone) === current) low = middle;
    else high = middle;
  }
  return high;
}

export const xml = (value: string) => value.replace(/[&<>"']/g, character => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
})[character]!);
const darkAccents = ["#6ed493", "#67c8d7", "#8baaf9", "#b9a4f7", "#f097be", "#e8c277"];
const lightAccents = ["#15803d", "#0e7490", "#3058bf", "#7047ae", "#a83870", "#8a5b0b"];
const compact = new Intl.NumberFormat("en", { notation: "compact", maximumFractionDigits: 1 });
const scientific = new Intl.NumberFormat("en", { notation: "scientific", maximumFractionDigits: 1 });
const text = (x: number, y: number, value: string, size = 12, fill = "var(--ink)") =>
  `<text x="${x}" y="${y}" fill="${fill}" font-size="${size}">${xml(value)}</text>`;
function bar(x: number, y: number, width: number, height: number, fill: string, radius = 2, label?: string, opacity = 1) {
  return `<rect x="${x}" y="${y}" width="${width}" height="${height}" rx="${radius}" fill="${fill}"${opacity < 1 ? ` fill-opacity="${opacity}"` : ""}>${label ? `<title>${xml(label)}</title>` : ""}</rect>`;
}
const short = (s: string, n: number) => Array.from(s).length > n ? Array.from(s).slice(0, n - 1).join("") + "…" : s;
const number = (n: number) => (Math.abs(n) < 1e15 ? compact : scientific).format(n);

export function renderSvg(state: Projection) {
  const template = gallery.find(item => item[0] === state.template)!;
  const view = template[4];
  const light = state.theme === "light";
  const transparent = state.theme === "transparent";
  const ink = "var(--ink)";
  const muted = "var(--muted)";
  const track = "var(--track)";
  const colors = light ? "--ink:#19221c;--muted:#46564b;--track:#dce7df" : "--ink:#f3f4f3;--muted:#adb5b0;--track:#303733";
  const accents = transparent ? darkAccents.map((_, i) => `var(--series-${i})`) : light ? lightAccents : darkAccents;
  const first = state.series[0];
  const points = first?.points ?? [];
  const gridColumns = Math.ceil(points.length / 7);
  const width = view === "calendar" ? Math.max(360, gridColumns * 8 + 40) : 400;
  const height = view === "compare" ? Math.max(150, 66 + state.series.length * 25) : 158;
  const x0 = 20;
  const plotWidth = width - 40;
  let chart = "";
  if (!first) chart = text(x0, 89, "Activity unavailable", 14, muted);
  else if (view === "calendar") {
    const columns = points.length === 7 ? 7 : gridColumns;
    const size = Math.min(points.length === 7 ? 36 : 13, (plotWidth - columns * 2) / columns);
    const max = Math.max(1, ...points.map(p => p.value));
    chart = points.map((p, i) => {
      const x = x0 + (points.length === 7 ? i : Math.floor(i / 7)) * (size + 2);
      const y = 46 + (points.length === 7 ? 1 : i % 7) * (size + 2);
      const opacity = p.value ? Math.round(70 + 30 * p.value / max) / 100 : 1;
      return bar(x, y, size, size, p.value ? accents[0] : track, 2, `${p.date}: ${p.value}`, opacity);
    }).join("");
    if (points.length === 7) chart += points.map((p, i) => text(x0 + i * (size + 2), 136, p.date!.slice(5), 10, muted)).join("");
  } else if (["bars", "line", "weekly", "running", "moving", "weekday", "stack"].includes(view)) {
    const step = plotWidth / Math.max(1, points.length);
    const max = Math.max(1, ...points.map((_, i) => state.series.reduce((sum, s) => sum + (s.points?.[i]?.value ?? 0), 0)));
    chart = bar(x0, 118, plotWidth, 1, track, 0);
    if (["line", "running", "moving"].includes(view)) {
      chart += `<polyline points="${points.map((p, i) => `${x0 + (i + .5) * step},${118 - p.value / max * 65}`).join(" ")}" fill="none" stroke="${accents[0]}" stroke-width="2" stroke-linejoin="round" />`;
    } else {
      for (const [i, point] of points.entries()) {
        let bottom = 118;
        state.series.forEach((series, j) => {
          const value = series.points?.[i]?.value ?? 0;
          const height = value / max * 64;
          chart += bar(x0 + i * step, bottom - height, Math.max(1, step - 2), height, accents[j], 2, `${series.title}: ${value}`);
          bottom -= height;
        });
        if (point.label) chart += text(x0 + i * step, 134, point.label, 10, muted);
      }
    }
  } else if (view === "compare") {
    const max = Math.max(1, ...state.series.map(s => s.value ?? 0));
    chart = state.series.map((s, i) => {
      const y = 56 + i * 25;
      return `<g><title>${xml(s.title)}: ${s.value ?? 0}</title>${text(x0, y + 9, short(s.title, 11), 10, muted)}`
        + bar(140, y, 180, 10, track)
        + bar(140, y, 180 * (s.value ?? 0) / max, 10, accents[i])
        + `<g text-anchor="end">${text(width - x0, y + 9, number(s.value ?? 0), 11)}</g></g>`;
    }).join("");
  } else if (view === "badge") {
    chart = text(x0, 94, first.reached ? "✓  Milestone reached" : "Milestone in progress", 21, first.reached ? accents[0] : muted);
  } else if (first.value === undefined) {
    chart = text(x0, 89, "No goal set", 14, muted);
  } else {
    const ratio = Math.min(1, first.value / (first.target ?? 1));
    chart = text(x0, 96, number(first.value), 41, ink)
      + (first.target ? text(x0, 118, `of ${number(first.target)}`, 12, muted) : text(x0, 119, short(first.title, 27), 12, muted));
    if (view === "ring") {
      chart += `<circle cx="322" cy="84" r="32" fill="none" stroke="${track}" stroke-width="7"/>
        <circle cx="322" cy="84" r="32" fill="none" stroke="${accents[0]}" stroke-width="7" pathLength="100"
        stroke-dasharray="${ratio * 100} 100" transform="rotate(-90 322 84)" stroke-linecap="round"/>`;
    } else if (first.target) {
      chart += bar(150, 110, 230, 7, track) + bar(150, 110, 230 * ratio, 7, accents[0]);
    }
  }
  const caption = state.footer ? text(width - 50, height - 11, "LogIt", 10, muted) : "";
  const seriesColors = (palette: string[]) => palette.map((color, i) => `--series-${i}:${color}`).join(";");
  const style = transparent
    ? `<style>svg{--ink:#19221c;--muted:#46564b;--track:#dce7df;${seriesColors(lightAccents)}}@media(prefers-color-scheme:dark){svg{--ink:#f3f4f3;--muted:#adb5b0;--track:#303733;${seriesColors(darkAccents)}}}</style>`
    : `<style>svg{${colors}}</style>`;
  const background = transparent ? "" : bar(0, 0, width, height, light ? "#f7faf8" : "#1a1f1c", 12);
  return `<svg xmlns="http://www.w3.org/2000/svg" role="img" aria-label="${xml(state.title)}" viewBox="0 0 ${width} ${height}" font-family="system-ui,sans-serif"><title>${xml(state.title)}</title>${style}${background}${text(x0, 28, short(state.title, Math.floor(plotWidth / 16)), 15)}${chart}${caption}</svg>`;
}

export function sampleActivities(today = dayKey()) {
  return new Map<string, Activity>(["Reading", "Walking", "Guitar"].map((name, index) => {
    const days = Array.from({ length: 365 }, (_, i) => shiftDay(today, -i));
    const counts = days.filter((_, i) => (i + index) % 5 < 3 || i < 3)
      .map((day, i) => [day, 1 + (i * 3 + index) % 7]);
    return [`sample-${index}`, { name, dailyCounts: Object.fromEntries(counts), goal: { target: 25, period: "weekly", since: days[92] } }];
  }));
}
