import { countWithDates, dayRange, getCompletionSet, shiftDay } from "./model.mjs";

export type StatisticsActivity = {
  id: string;
  completions: string[];
  dailyCounts?: Record<string, number>;
};

const formatDate = new Intl.DateTimeFormat("en-GB", {
  day: "numeric",
  month: "short",
  timeZone: "UTC",
});
const dateLabelCache = new Map<string, string>();

function dateLabel(day: string): string {
  const cached = dateLabelCache.get(day);
  if (cached !== undefined) return cached;
  const label = formatDate.format(new Date(day + "T00:00:00Z"));
  if (dateLabelCache.size >= 512) dateLabelCache.clear();
  dateLabelCache.set(day, label);
  return label;
}

export function summarizeStatistics(
  selected: readonly StatisticsActivity[],
  range: number,
  today: string,
) {
  const start = shiftDay(today, 1 - range);
  const days = dayRange(start, range);
  const counts = new Array<number>(range).fill(0);
  const perActivityInRange = new Map<string, number>();

  for (const item of selected) {
    const completionSet = getCompletionSet(item.completions);
    let itemTotal = 0;
    for (let i = 0; i < range; i++) {
      const c = countWithDates(item, days[i], completionSet);
      counts[i] += c;
      itemTotal += c;
    }
    perActivityInRange.set(item.id, itemTotal);
  }

  const step = range === 7 ? 1 : 7;
  const barCount = range / step;
  const bars = new Array<number>(barCount);
  const barDates = new Array<string>(barCount);
  const compactBarDates = new Array<string>(barCount);
  const barLabels = new Array<string>(barCount);
  let maxBar = 0;
  let logs = 0;
  let activeDays = 0;
  let best = 0;

  for (let i = 0; i < barCount; i++) {
    let sum = 0;
    const offset = i * step;
    for (let j = 0; j < step; j++) {
      const value = counts[offset + j];
      sum += value;
      logs += value;
      if (value) activeDays++;
      best = Math.max(best, value);
    }
    bars[i] = sum;
    if (sum > maxBar) maxBar = sum;
    barDates[i] = dateLabel(days[offset]);
    const day = days[offset];
    const sameMonth = i > 0 && day.slice(0, 7) === days[offset - step].slice(0, 7);
    compactBarDates[i] = step === 1 && sameMonth ? String(Number(day.slice(-2))) : barDates[i];
    barLabels[i] = `${barDates[i]}: ${sum} logs`;
  }

  return {
    step,
    perActivityInRange,
    bars,
    barDates,
    compactBarDates,
    barLabels,
    maxBar,
    chartAriaLabel: barLabels.join(", "),
    startLabel: dateLabel(start),
    todayLabel: dateLabel(today),
    logs,
    activeDays,
    best,
  };
}
