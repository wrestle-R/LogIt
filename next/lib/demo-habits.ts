import type { Habit } from "@/app/dashboard-shared";
import { dayKey, shiftDay } from "./model.mjs";

// Stable patterns keep the public preview and the local demo in sync.
export const examples = [
  { name: "Reading", color: 0, streak: 12 },
  { name: "Walking", color: 2, streak: 6 },
  { name: "Journaling", color: 6, streak: 4 },
];

export function sampleCount(index: number, daysAgo: number) {
  if (daysAgo === 0) return 0;
  if (daysAgo === examples[index].streak + 1) return 0;
  const seed = Math.sin(daysAgo * 57 + index * 71) * 12345;
  const value = seed - Math.floor(seed);
  const chance = daysAgo <= examples[index].streak ? 1 : 0.81 - daysAgo / 850;
  return value < chance ? Math.floor(value / chance * 4) + 1 : 0;
}

export function demoHabits(): Habit[] {
  const today = dayKey();
  return examples.map(({ name, color }, order) => {
    const dailyCounts: Record<string, number> = {};
    for (let ago = 363; ago > 0; ago--) {
      const logs = sampleCount(order, ago);
      if (logs) dailyCounts[shiftDay(today, -ago)] = logs;
    }
    return { id: "example-" + order, userId: "demo", name, color, order,
      dailyCounts, completions: Object.keys(dailyCounts) };
  });
}
