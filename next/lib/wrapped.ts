import { shiftDay } from "./model.mjs";

export type WrappedSleepSummary = {
  bedtime: number;
  wakeTime: number;
  edited?: boolean;
  healthConnect?: boolean;
};

type Activity = {
  id: string;
  name: string;
  completions?: readonly string[];
  dailyCounts?: Readonly<Record<string, number>>;
  sleepSummaries?: Readonly<Record<string, WrappedSleepSummary>>;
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

function quietWeekdays(first: string | undefined, year: number, today: string, totals: ReadonlyMap<string, number>) {
  if (!first) return null;
  const start = first > `${year}-01-01` ? first : `${year}-01-01`;
  const end = year < Number(today.slice(0, 4)) ? `${year}-12-31` : shiftDay(today, -1);
  if (start > end) return null;
  const weekdays = Array.from({ length: 7 }, (_, weekday) => ({ weekday, dates: 0, quiet: 0 }));
  let days = 0;
  for (let day = start; day <= end; day = shiftDay(day, 1)) {
    const weekday = weekdays[(new Date(day + "T00:00:00Z").getUTCDay() + 6) % 7];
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
  return { start, end, days, weekdays, quietest, quiet: weekdays.reduce((total, row) => total + row.quiet, 0) };
}

function sleepNights(activities: readonly Activity[], today: string, now: number) {
  const candidates = activities.flatMap(activity => Object.entries(activity.sleepSummaries ?? {})
    .flatMap(([day, summary]) => {
      if (!summary || !isCalendarDay(day) || day > today) return [];
      const { bedtime, wakeTime, edited, healthConnect } = summary;
      const duration = wakeTime - bedtime;
      if (!Number.isSafeInteger(bedtime) || !Number.isSafeInteger(wakeTime) || bedtime <= 0 ||
          wakeTime > now || duration < 60_000 || duration > 24 * 60 * 60_000) return [];
      return [{ day, bedtime, wakeTime, duration, source: edited === true ? 2 : healthConnect === true ? 1 : 0 }];
    }));
  candidates.sort((a, b) => b.source - a.source || compareText(a.day, b.day) ||
    b.duration - a.duration || a.bedtime - b.bedtime);
  const days = new Set<string>();
  const intervals = new Set<string>();
  return candidates.filter(({ day, bedtime, wakeTime }) => {
    const interval = `${bedtime}/${wakeTime}`;
    if (days.has(day) || intervals.has(interval)) return false;
    days.add(day);
    intervals.add(interval);
    return true;
  });
}

export function prepareWrapped(activities: readonly Activity[], today: string, now = Date.now()) {
  const currentYear = Number(today.slice(0, 4));
  const years = new Set([currentYear]);
  let first: string | undefined;
  const nights = sleepNights(activities, today, now);
  for (const { day } of nights) years.add(Number(day.slice(0, 4)));
  const history = activities.map(({ id, name, ...activity }) => {
    const days = activityDays(activity, today);
    for (const day of days.keys()) {
      years.add(Number(day.slice(0, 4)));
      if (!first || day < first) first = day;
    }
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
      const inYear = nights.filter(({ day }) => Number(day.slice(0, 4)) === year);
      const extremeNight = (longest: boolean) => {
        const sorted = [...inYear].sort((a, b) => (longest ? b.duration - a.duration : a.duration - b.duration) || compareText(a.day, b.day));
        const night = sorted[0];
        return { day: night.day, minutes: Math.round(night.duration / 60_000), ties: inYear.filter(item => item.duration === night.duration).length };
      };
      const sleep = inYear.length ? {
        nights: inYear.length,
        shortest: extremeNight(false),
        longest: extremeNight(true),
        averageMinutes: Math.round(inYear.reduce((sum, night) => sum + night.duration, 0) / inYear.length / 60_000),
        estimated: inYear.filter(night => night.source === 0).length,
        imported: inYear.filter(night => night.source === 1).length,
        edited: inYear.filter(night => night.source === 2).length,
      } : null;
      const orderedDays = [...totals.keys()].sort();
      const rows = history;
      const daysById = new Map(rows.map(row => [row.id, row.days]));
      const namesOn = (day: string) => rows.filter(activity => activity.days.has(day)).map(activity => activity.name);
      const firstDay = orderedDays[0];
      const firstMark = story && firstDay ? { day: firstDay, names: namesOn(firstDay) } : null;
      const peakDay = busiestDay && busiestDay[1] > 1 && story ? { day: busiestDay[0], logs: busiestDay[1], names: namesOn(busiestDay[0]), ties: [...totals.values()].filter(logs => logs === busiestDay[1]).length } : null;
      const topTwo = leaders.slice(0, 2);
      const together = topTwo.length === 2 ? orderedDays.filter(day => topTwo.every(leader => daysById.get(leader.id)!.has(day))).length : 0;
      const distinctTopTwo = topTwo.length === 2 && leadersTied === 1 && topTwo[1].logs !== leaders[2]?.logs;
      const doubleAct = distinctTopTwo && together >= 3 ? { names: topTwo.map(item => item.name), days: together } : null;
      let comeback: { start: string; end: string; days: number; logs: number; ties: number } | null = null;
      for (let i = 1; i < orderedDays.length; i++) {
        const gap = Math.round((Date.parse(orderedDays[i]) - Date.parse(orderedDays[i - 1])) / 86400000) - 1;
        if (gap >= 7 && (!comeback || gap > comeback.days)) comeback = { start: orderedDays[i - 1], end: orderedDays[i], days: gap, logs: totals.get(orderedDays[i])!, ties: 1 };
        else if (comeback && gap === comeback.days) comeback.ties++;
      }
      const weekdays = year <= currentYear ? quietWeekdays(first, year, today, totals) : null;
      const rhythm = weekdays && weekdays.days >= 28 && totals.size >= 5 ? {
        weekday: weekdays.weekdays.slice(0, 5).reduce((sum, row) => ({ dates: sum.dates + row.dates, logged: sum.logged + row.dates - row.quiet }), { dates: 0, logged: 0 }),
        weekend: weekdays.weekdays.slice(5).reduce((sum, row) => ({ dates: sum.dates + row.dates, logged: sum.logged + row.dates - row.quiet }), { dates: 0, logged: 0 }),
      } : null;
      return {
        year,
        highlights: { firstMark, peakDay, doubleAct, comeback, rhythm },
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
