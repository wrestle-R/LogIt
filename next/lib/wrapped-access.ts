import { isCalendarDay, sleepNights } from "./wrapped-records";

export function releasedWrappedYear(today: string) {
  return Number(today.slice(0, 4)) - (today.slice(5) < "12-25" ? 1 : 0);
}

type Data = {
  completions?: readonly string[];
  dailyCounts?: Readonly<Record<string, number>>;
  sleepSummaries?: Readonly<Record<string, unknown>>;
};

function* logDays(activity: Data) {
  if (activity.completions) yield* activity.completions;
  const daily = activity.dailyCounts;
  if (daily) {
    for (const day in daily) {
      if (!Object.hasOwn(daily, day)) continue;
      const count = daily[day];
      if (Number.isSafeInteger(count) && count > 0) yield day;
    }
  }
}

export function hasWrappedData(activities: readonly Data[], year: number, today = `${year}-12-31`, now = Date.now()) {
  const prefix = `${year}-`;
  for (const activity of activities) {
    for (const day of logDays(activity)) {
      if (day.startsWith(prefix) && day <= today && isCalendarDay(day)) return true;
    }
  }
  return sleepNights(activities, today, now).some(night => night.day.startsWith(prefix));
}

export function wrappedReplayYear(activities: readonly Data[], today: string, now = Date.now()) {
  const released = releasedWrappedYear(today);
  let newest: number | null = null;
  const consider = (day: string) => {
    const year = Number(day.slice(0, 4));
    if (year > (newest ?? 0) && year <= released && day <= today && isCalendarDay(day)) newest = year;
  };
  for (const activity of activities) {
    for (const day of logDays(activity)) {
      consider(day);
      if (newest === released) return newest;
    }
  }
  for (const night of sleepNights(activities, today, now)) {
    consider(night.day);
    if (newest === released) return newest;
  }
  return newest;
}
