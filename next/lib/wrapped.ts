import { shiftDay } from "./model.mjs";

type Activity = {
  id: string;
  name: string;
  completions?: readonly string[];
  dailyCounts?: Readonly<Record<string, number>>;
};

type Streak = { start: string; end: string; days: number };

const datePattern = /^\d{4}-\d{2}-\d{2}$/;
const compareText = (left: string, right: string) => left < right ? -1 : Number(left > right);

function isCalendarDay(day: string) {
  if (!datePattern.test(day)) return false;
  const date = new Date(day + "T00:00:00Z");
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === day;
}

function activityDays(activity: Pick<Activity, "completions" | "dailyCounts">, today: string) {
  const days = new Map<string, number>();
  for (const day of activity.completions ?? []) {
    if (day <= today && isCalendarDay(day)) days.set(day, 1);
  }
  for (const [day, logs] of Object.entries(activity.dailyCounts ?? {})) {
    if (Number.isSafeInteger(logs) && logs > 0 && day <= today && isCalendarDay(day)) {
      days.set(day, logs);
    }
  }
  return days;
}

function longestStreak(days: Iterable<string>) {
  let best: Streak | null = null;
  let run: Streak | null = null;
  for (const day of [...days].sort()) {
    run = run && shiftDay(run.end, 1) === day
      ? { start: run.start, end: day, days: run.days + 1 }
      : { start: day, end: day, days: 1 };
    if (!best || run.days > best.days) best = run;
  }
  return best;
}

export function prepareWrapped(activities: readonly Activity[], today: string) {
  const currentYear = Number(today.slice(0, 4));
  const years = new Set([currentYear]);
  const history = activities.map(({ id, name, ...activity }) => {
    const days = activityDays(activity, today);
    for (const day of days.keys()) years.add(Number(day.slice(0, 4)));
    return { id, name, days };
  });

  return {
    years: [...years].sort((a, b) => b - a),
    recap(year: number) {
      const totals = new Map<string, number>();
      const months = Array<number>(12).fill(0);
      const leaders = history.flatMap(({ id, name, days }) => {
        const inYear = [...days].filter(([day]) => Number(day.slice(0, 4)) === year);
        if (inYear.length === 0) return [];
        let logs = 0;
        for (const [day, count] of inYear) {
          logs += count;
          totals.set(day, (totals.get(day) ?? 0) + count);
          months[Number(day.slice(5, 7)) - 1] += count;
        }
        return [{ id, name, logs, streak: longestStreak(inYear.map(([day]) => day))! }];
      }).sort((a, b) => b.logs - a.logs || compareText(a.id, b.id));

      const busiestDay = [...totals].sort(([a, aLogs], [b, bLogs]) => bLogs - aLogs || compareText(a, b))[0];
      const activityStreak = [...leaders].sort((a, b) =>
        b.streak.days - a.streak.days ||
        compareText(a.streak.start, b.streak.start) ||
        compareText(a.id, b.id)
      )[0];

      const peak = Math.max(...months);
      const story = totals.size >= 2;
      const streak = longestStreak(totals.keys());
      const leadersTied = leaders.filter(leader => leader.logs === leaders[0]?.logs).length;
      return {
        year,
        yearToDate: year === currentYear,
        logs: months.reduce((sum, count) => sum + count, 0),
        days: totals.size,
        dailyTotals: totals as ReadonlyMap<string, number>,
        activities: leaders.length,
        leaders: leaders.slice(0, 4),
        leadersTied,
        activityStreak: activityStreak ? { name: activityStreak.name, ...activityStreak.streak } : null,
        streak,
        chapters: {
          story,
          guess: story && leadersTied === 1 && leaders.length > 1,
          streak: (streak?.days ?? 0) > 1,
          months: months.filter(logs => logs > 0).length > 1,
        },
        months,
        busiestMonths: months.flatMap((logs, index) => logs > 0 && logs === peak ? [index] : []),
        busiestDay: busiestDay ? { day: busiestDay[0], logs: busiestDay[1], ties: [...totals.values()].filter(logs => logs === busiestDay[1]).length } : null,
      };
    },
  };
}

export type WrappedRecap = ReturnType<ReturnType<typeof prepareWrapped>["recap"]>;
