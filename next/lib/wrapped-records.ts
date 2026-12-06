export type WrappedSleepSummary = {
  bedtime: number;
  wakeTime: number;
  edited?: boolean;
  healthConnect?: boolean;
};

const datePattern = /^\d{4}-\d{2}-\d{2}$/;
const compareText = (left: string, right: string) => left < right ? -1 : Number(left > right);

export function isCalendarDay(day: string) {
  if (!datePattern.test(day)) return false;
  const date = new Date(day + "T00:00:00Z");
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === day;
}

export function sleepNights(activities: readonly { sleepSummaries?: Readonly<Record<string, unknown>> }[], today: string, now: number) {
  const candidates = activities.flatMap(activity => Object.entries(activity.sleepSummaries ?? {})
    .flatMap(([day, summary]) => {
      if (!summary || typeof summary !== "object" || !isCalendarDay(day) || day > today) return [];
      const { bedtime, wakeTime, edited, healthConnect } = summary as WrappedSleepSummary;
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
