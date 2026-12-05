export function releasedWrappedYear(today: string) {
  return Number(today.slice(0, 4)) - (today.slice(5) < "12-25" ? 1 : 0);
}

type Data = { completions?: readonly string[]; dailyCounts?: Readonly<Record<string, number>>; sleepSummaries?: Readonly<Record<string, unknown>> };
export function hasWrappedData(activities: readonly Data[], year: number, today = `${year}-12-31`, now = Date.now()) {
  const validDay = (day: string) => {
    if (!day.startsWith(`${year}-`) || day > today || !/^\d{4}-\d{2}-\d{2}$/.test(day)) return false;
    const date = new Date(day + "T00:00:00Z");
    return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === day;
  };
  return activities.some(activity => activity.completions?.some(validDay) ||
    Object.entries(activity.dailyCounts ?? {}).some(([day, count]) => validDay(day) && Number.isSafeInteger(count) && count > 0) ||
    Object.entries(activity.sleepSummaries ?? {}).some(([day, value]) => {
      if (!validDay(day) || !value || typeof value !== "object") return false;
      const { bedtime, wakeTime } = value as { bedtime?: number; wakeTime?: number };
      return Number.isSafeInteger(bedtime) && Number.isSafeInteger(wakeTime) && bedtime! > 0 && wakeTime! <= now && wakeTime! - bedtime! >= 60000 && wakeTime! - bedtime! <= 86400000;
    }));
}

export function wrappedReplayYear(activities: readonly Data[], today: string) {
  const released = releasedWrappedYear(today);
  const years = new Set<number>();
  for (const activity of activities) {
    for (const day of [...(activity.completions ?? []), ...Object.keys(activity.dailyCounts ?? {}), ...Object.keys(activity.sleepSummaries ?? {})]) {
      const year = Number(day.slice(0, 4));
      if (Number.isInteger(year) && year > 0 && year <= released) years.add(year);
    }
  }
  return [...years].sort((a, b) => b - a).find(year => hasWrappedData(activities, year, today)) ?? null;
}
