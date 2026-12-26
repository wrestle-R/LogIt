const dayFormatters = new Map();

export function dayKey(date = new Date(), timeZone) {
  if (!timeZone) {
    const month = String(date.getMonth() + 1).padStart(2, "0");
    const day = String(date.getDate()).padStart(2, "0");
    return `${date.getFullYear()}-${month}-${day}`;
  }
  let formatter = dayFormatters.get(timeZone);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat("en-CA", {
      timeZone, year: "numeric", month: "2-digit", day: "2-digit",
    });
    if (dayFormatters.size >= 64) dayFormatters.clear();
    dayFormatters.set(timeZone, formatter);
  }
  const parts = Object.fromEntries(formatter.formatToParts(date).map(({ type, value }) => [type, value]));
  return `${parts.year}-${parts.month}-${parts.day}`;
}
export function count(habit, day) {
  return Math.max(
    Number(habit.dailyCounts?.[day] || 0),
    habit.completions?.includes(day) ? 1 : 0,
  );
}
export function total(habit) {
  const daily = habit.dailyCounts;
  const completions = habit.completions?.length ? new Set(habit.completions) : null;
  const days = new Set(completions || []);
  if (daily) for (const day of Object.keys(daily)) days.add(day);
  let sum = 0;
  for (const day of days) {
    sum += Math.max(Number(daily?.[day] || 0), completions?.has(day) ? 1 : 0);
  }
  return sum;
}
export function change(habit, day, delta) {
  const next = Math.max(0, count(habit, day) + delta);
  return {
    ...habit,
    dailyCounts: { ...habit.dailyCounts, [day]: next },
    completions: next
      ? [...new Set([...(habit.completions || []), day])]
      : (habit.completions || []).filter((d) => d !== day),
  };
}
export function streak(habit, today = dayKey()) {
  const daily = habit.dailyCounts;
  const completions = habit.completions?.length ? new Set(habit.completions) : null;
  let n = 0;
  const cursor = new Date(`${today}T00:00:00Z`);
  while (true) {
    const day = cursor.toISOString().slice(0, 10);
    if (!(Math.max(Number(daily?.[day] || 0), completions?.has(day) ? 1 : 0) > 0)) break;
    n++;
    cursor.setUTCDate(cursor.getUTCDate() - 1);
  }
  return n;
}

export function shiftDay(day, offset) {
  const date = new Date(day + "T00:00:00Z");
  date.setUTCDate(date.getUTCDate() + offset);
  return date.toISOString().slice(0, 10);
}

export function monday(day) {
  return shiftDay(day, -((new Date(day + "T00:00:00Z").getUTCDay() + 6) % 7));
}

export function goalProgress(habit, day) {
  const goal = habit.goal;
  if (!goal || !["daily", "weekly"].includes(goal.period) || !Number.isInteger(goal.target) || goal.target < 1 || goal.target > 999) return null;
  const start = goal.period === "weekly" ? monday(day) : day;
  const days = goal.period === "weekly" ? 7 : 1;
  let logged = 0;
  for (let i = 0; i < days; i++) {
    const date = shiftDay(start, i);
    if (date <= day) logged += count(habit, date);
  }
  return { start, logged, target: goal.target, period: goal.period };
}

export function activityStats(habit, today) {
  const first = shiftDay(today, -27);
  const daily = habit.dailyCounts;
  const completions = habit.completions?.length ? new Set(habit.completions) : null;
  const dayCount = (day) => Math.max(Number(daily?.[day] || 0), completions?.has(day) ? 1 : 0);
  const allDays = new Set(completions || []);
  if (daily) for (const day of Object.keys(daily)) allDays.add(day);
  const days = [...allDays].filter(day => day <= today && dayCount(day) > 0).sort();
  const recent = days.filter(day => day >= first);
  return {
    first: days[0],
    activeDays: days.length,
    recentDays: recent.length,
    recentLogs: recent.reduce((sum, day) => sum + dayCount(day), 0),
    weeks: Array.from({length: 4}, (_, i) => {
      const start = shiftDay(today, -27 + i * 7);
      const end = shiftDay(start, 6);
      return recent.filter(day => day >= start && day <= end).reduce((sum, day) => sum + dayCount(day), 0);
    }),
  };
}

export function reminderProgress(habit, day) {
  const progress = goalProgress(habit, day);
  if (!progress || progress.logged >= progress.target || habit.goal.since > day) return null;
  if (progress.period === "weekly" && new Date(day + "T00:00:00Z").getUTCDay() !== 0) return null;
  return progress;
}

export function leastUsedColour(colours, size) {
  const counts = Array(size).fill(0);
  for (const colour of colours) counts[Math.min(size - 1, Math.max(0, colour))]++;
  return counts.indexOf(Math.min(...counts));
}
