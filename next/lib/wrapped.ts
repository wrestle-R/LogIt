import { shiftDay } from "./model.mjs";

import { isCalendarDay, sleepNights, type WrappedSleepSummary } from "./wrapped-records";
export type { WrappedSleepSummary } from "./wrapped-records";

type Activity = {
  id: string;
  name: string;
  completions?: readonly string[];
  dailyCounts?: Readonly<Record<string, number>>;
  sleepSummaries?: Readonly<Record<string, WrappedSleepSummary>>;
};

type Streak = { start: string; end: string; days: number };

const compareText = (left: string, right: string) => left < right ? -1 : Number(left > right);

function activityDays(activity: Pick<Activity, "completions" | "dailyCounts">, isObservedDay: (day: string) => boolean) {
  const days = new Map<string, number>();
  for (const day of activity.completions ?? []) {
    if (isObservedDay(day)) days.set(day, 1);
  }
  for (const [day, logs] of Object.entries(activity.dailyCounts ?? {})) {
    if (Number.isSafeInteger(logs) && logs > 0 && isObservedDay(day)) {
      days.set(day, logs);
    }
  }
  return days;
}

function longestStreak(days: Iterable<string>, dayNumber: (day: string) => number) {
  let best: Streak | null = null;
  let start = "";
  let previous = -Infinity;
  let length = 0;
  for (const day of [...days].sort()) {
    const current = dayNumber(day);
    if (current !== previous + 1) {
      start = day;
      length = 0;
    }
    length++;
    if (!best || length > best.days) best = { start, end: day, days: length };
    previous = current;
  }
  return best;
}

function quietWeekdays(first: string | undefined, year: number, today: string, totals: ReadonlyMap<string, number>) {
  if (!first) return null;
  const start = first > `${year}-01-01` ? first : `${year}-01-01`;
  const end = year < Number(today.slice(0, 4)) ? `${year}-12-31` : shiftDay(today, -1);
  if (start > end) return null;
  const weekdays = Array.from({ length: 7 }, (_, weekday) => ({ weekday, dates: 0, quiet: 0 }));
  let days = 0;
  const firstWeekday = (new Date(start + "T00:00:00Z").getUTCDay() + 6) % 7;
  for (let day = start; day <= end; day = shiftDay(day, 1)) {
    const weekday = weekdays[(firstWeekday + days) % 7];
    weekday.dates++;
    if (!totals.has(day)) weekday.quiet++;
    days++;
  }
  const compareRate = (a: typeof weekdays[number], b: typeof weekdays[number]) =>
    a.quiet * b.dates - b.quiet * a.dates;
  const peak = weekdays.reduce((best, row) => compareRate(row, best) > 0 ? row : best);
  const quietest = days >= 14 && peak.quiet > 0
    ? weekdays.filter(row => compareRate(row, peak) === 0).map(row => row.weekday)
    : [];
  const mostDates = Math.max(...weekdays.map(row => row.dates - row.quiet));
  const busiest = weekdays.filter(row => mostDates > 0 && row.dates - row.quiet === mostDates).map(row => row.weekday);
  return { start, end, days, weekdays, quietest, busiest, quiet: weekdays.reduce((total, row) => total + row.quiet, 0) };
}

export function prepareWrapped(activities: readonly Activity[], today: string, now = Date.now()) {
  const currentYear = Number(today.slice(0, 4));
  const years = new Set([currentYear]);
  let first: string | undefined;
  const nights = sleepNights(activities, today, now);
  for (const { day } of nights) years.add(Number(day.slice(0, 4)));
  const calendarDays = new Map<string, boolean>();
  function isObservedDay(day: string) {
    const cached = calendarDays.get(day);
    if (cached !== undefined) return cached;
    const valid = day <= today && isCalendarDay(day);
    calendarDays.set(day, valid);
    return valid;
  }
  const history = activities.map(({ id, name, ...activity }) => {
    const days = activityDays(activity, isObservedDay);
    const byYear = new Map<number, string[]>();
    for (const day of days.keys()) {
      const year = Number(day.slice(0, 4));
      const dates = byYear.get(year);
      if (dates) dates.push(day);
      else byYear.set(year, [day]);
      years.add(year);
      if (!first || day < first) first = day;
    }
    return { id, name, days, byYear };
  });

  return {
    years: [...years].sort((a, b) => b - a),
    recap(year: number) {
      // Activity dates are validated ISO days. Share each UTC day number
      // across the activity streaks, the overall streak and the comeback.
      const dayNumbers = new Map<string, number>();
      function dayNumber(day: string) {
        const cached = dayNumbers.get(day);
        if (cached !== undefined) return cached;
        const value = Date.parse(day) / 86_400_000;
        dayNumbers.set(day, value);
        return value;
      }
      const totals = new Map<string, number>();
      const months = Array<number>(12).fill(0);
      const leaders = history.flatMap(({ id, name, days, byYear }) => {
        const inYear = byYear.get(year);
        if (!inYear) return [];
        let logs = 0;
        for (const day of inYear) {
          const count = days.get(day)!;
          logs += count;
          totals.set(day, (totals.get(day) ?? 0) + count);
          months[Number(day.slice(5, 7)) - 1] += count;
        }
        return [{ id, name, logs, activeDays: inYear.length, streak: longestStreak(inYear, dayNumber)! }];
      }).sort((a, b) => b.logs - a.logs || compareText(a.id, b.id));

      const busiestDay = [...totals].sort(([a, aLogs], [b, bLogs]) => bLogs - aLogs || compareText(a, b))[0];
      const activityStreak = [...leaders].sort((a, b) =>
        b.streak.days - a.streak.days ||
        compareText(a.streak.start, b.streak.start) ||
        compareText(a.id, b.id)
      )[0];

      const peakMonthLogs = Math.max(...months);
      const story = totals.size >= 2;
      const streak = longestStreak(totals.keys(), dayNumber);
      const leadersTied = leaders.filter(leader => leader.logs === leaders[0]?.logs).length;
      const inYear = nights.filter(({ day }) => Number(day.slice(0, 4)) === year);
      const extremeNight = (longest: boolean, key: "duration" | "uninterrupted" = "duration") => {
        const sorted = [...inYear].sort((a, b) => (longest ? b[key] - a[key] : a[key] - b[key]) || compareText(a.day, b.day));
        const night = sorted[0];
        return { day: night.day, minutes: Math.round(night[key] / 60_000), ties: inYear.filter(item => item[key] === night[key]).length };
      };
      const sleep = inYear.length ? {
        nights: inYear.length,
        shortest: extremeNight(false),
        longest: extremeNight(true),
        uninterrupted: extremeNight(true, "uninterrupted"),
        splitNights: inYear.filter(night => night.duration > night.uninterrupted).length,
        chart: [...inYear].sort((a, b) => compareText(a.day, b.day)).slice(-30)
          .map(({ day, duration, uninterrupted }) => ({ day, duration, uninterrupted })),
        averageMinutes: Math.round(inYear.reduce((sum, night) => sum + night.duration, 0) / inYear.length / 60_000),
        estimated: inYear.filter(night => night.source === 0).length,
        imported: inYear.filter(night => night.source === 1).length,
        edited: inYear.filter(night => night.source === 2).length,
      } : null;
      const orderedDays = [...totals.keys()].sort();
      const rows = history;
      const daysById = new Map(rows.map(row => [row.id, row.days]));
      const firstDay = orderedDays[0];
      const firstMark = story && firstDay ? { day: firstDay, names: rows.filter(row => row.days.has(firstDay)).map(row => row.name) } : null;
      const peak = busiestDay ? { day: busiestDay[0], logs: busiestDay[1], ties: [...totals.values()].filter(logs => logs === busiestDay[1]).length } : null;
      const peakDay = peak && peak.logs > 1 && story ? {
        ...peak,
        activities: rows.flatMap(row => {
          const logs = row.days.get(peak.day);
          return logs ? [{ name: row.name, logs }] : [];
        }).sort((a, b) => b.logs - a.logs),
      } : null;
      const topTwo = leaders.slice(0, 2);
      const together = topTwo.length === 2 ? orderedDays.filter(day => topTwo.every(leader => daysById.get(leader.id)!.has(day))).length : 0;
      const distinctTopTwo = topTwo.length === 2 && leadersTied === 1 && topTwo[1].logs !== leaders[2]?.logs;
      const doubleAct = distinctTopTwo && together >= 3 ? { names: topTwo.map(item => item.name), days: together } : null;
      let comeback: { start: string; end: string; days: number; logs: number; ties: number } | null = null;
      for (let i = 1; i < orderedDays.length; i++) {
        const gap = dayNumber(orderedDays[i]) - dayNumber(orderedDays[i - 1]) - 1;
        if (gap >= 7 && (!comeback || gap > comeback.days)) comeback = { start: orderedDays[i - 1], end: orderedDays[i], days: gap, logs: totals.get(orderedDays[i])!, ties: 1 };
        else if (comeback && gap === comeback.days) comeback.ties++;
      }
      const weekdays = year <= currentYear ? quietWeekdays(first, year, today, totals) : null;
      const completedLogDays = weekdays ? weekdays.days - weekdays.quiet : 0;
      const rhythm = weekdays && weekdays.days >= 28 && completedLogDays >= 5
        ? compareRhythm(weekdays.weekdays) : null;
      return {
        year,
        highlights: { firstMark, peakDay, doubleAct, comeback, rhythm },
        peakOnReturn: !!comeback && peakDay?.day === comeback.end,
        weekdays,
        sleep,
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
          weekdays: !!weekdays && weekdays.days >= 14 && completedLogDays >= 2,
          months: months.filter(logs => logs > 0).length > 1,
        },
        months,
        busiestMonths: months.flatMap((logs, index) => logs > 0 && logs === peakMonthLogs ? [index] : []),
        busiestDay: peak,
      };
    },
  };
}

function compareRhythm(rows: { dates: number; quiet: number }[]) {
  const sum = (group: typeof rows) => group.reduce((total, row) => ({
    dates: total.dates + row.dates, logged: total.logged + row.dates - row.quiet,
  }), { dates: 0, logged: 0 });
  const weekday = sum(rows.slice(0, 5));
  const weekend = sum(rows.slice(5));
  const difference = weekday.logged * weekend.dates - weekend.logged * weekday.dates;
  // Keep differences under two percentage points in the weekly breakdown.
  const lead = Math.abs(difference) * 50 < weekday.dates * weekend.dates
    ? null : difference > 0 ? "weekday" : "weekend";
  return { weekday, weekend, lead };
}

export type WrappedRecap = ReturnType<ReturnType<typeof prepareWrapped>["recap"]>;
