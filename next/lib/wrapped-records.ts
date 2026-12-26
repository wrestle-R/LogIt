export type WrappedSleepSummary = {
  bedtime: number;
  wakeTime: number;
  breaks?: readonly number[];
  edited?: boolean;
  healthConnect?: boolean;
};

const datePattern = /^\d{4}-\d{2}-\d{2}$/;
const monthDays = [0, 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
const compareText = (left: string, right: string) => left < right ? -1 : Number(left > right);

export function isCalendarDay(day: string) {
  if (!datePattern.test(day)) return false;
  const year = Number(day.slice(0, 4));
  const month = Number(day.slice(5, 7));
  const date = Number(day.slice(8, 10));
  if (month < 1 || month > 12 || date < 1) return false;
  const maxDay = month === 2 && year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0) ? 29 : monthDays[month];
  return date <= maxDay;
}

export function sleepNights(activities: readonly { sleepSummaries?: Readonly<Record<string, unknown>> }[], today: string, now: number) {
  const candidates = activities.flatMap(activity => Object.entries(activity.sleepSummaries ?? {})
    .flatMap(([day, summary]) => {
      if (!summary || typeof summary !== "object" || !isCalendarDay(day) || day > today) return [];
      const { bedtime, wakeTime, edited, healthConnect, breaks = [] } = summary as WrappedSleepSummary;
      if (!Number.isSafeInteger(bedtime) || !Number.isSafeInteger(wakeTime) || bedtime <= 0 ||
          wakeTime > now || wakeTime - bedtime > 86_400_000 || !Array.isArray(breaks) || breaks.length % 2) return [];
      const edges = [bedtime, ...breaks, wakeTime];
      let duration = 0;
      let uninterrupted = 0;
      for (let index = 1; index < edges.length; index++) {
        const elapsed = edges[index] - edges[index - 1];
        if (!Number.isSafeInteger(edges[index]) || elapsed <= 0) return [];
        if (index % 2) {
          duration += elapsed;
          uninterrupted = Math.max(uninterrupted, elapsed);
        }
      }
      if (duration < 60_000) return [];
      return [{ day, bedtime, wakeTime, duration, uninterrupted, source: edited === true ? 2 : healthConnect === true ? 1 : 0 }];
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
