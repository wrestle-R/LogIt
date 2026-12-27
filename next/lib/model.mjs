const dayFormatters = new Map();
const TWO_DIGITS = Array.from({ length: 100 }, (_, i) => String(i).padStart(2, "0"));
const MONTH_DAYS = [0, 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
const completionSetCache = new WeakMap();

function isLeapYear(y) {
  return y % 4 === 0 && (y % 100 !== 0 || y % 400 === 0);
}

function daysInMonth(y, m) {
  return m === 2 && isLeapYear(y) ? 29 : MONTH_DAYS[m];
}

function parseDay(day) {
  if (typeof day !== "string" || day.length !== 10 || day.charCodeAt(4) !== 45 || day.charCodeAt(7) !== 45) {
    return null;
  }
  const y = Number(day.slice(0, 4));
  const m = Number(day.slice(5, 7));
  const d = Number(day.slice(8, 10));
  if (!Number.isInteger(y) || !Number.isInteger(m) || !Number.isInteger(d) || m < 1 || m > 12 || d < 1 || d > daysInMonth(y, m)) {
    return null;
  }
  return [y, m, d];
}

function formatDay(y, m, d) {
  const year = y >= 0 && y < 10000 ? String(y).padStart(4, "0") : String(y);
  return `${year}-${TWO_DIGITS[m]}-${TWO_DIGITS[d]}`;
}

function daysFromCivil(y, m, d) {
  const yr = y - (m <= 2 ? 1 : 0);
  const era = Math.floor(yr / 400);
  const yoe = yr - era * 400;
  const doy = Math.floor((153 * (m + (m > 2 ? -3 : 9)) + 2) / 5) + d - 1;
  const doe = yoe * 365 + Math.floor(yoe / 4) - Math.floor(yoe / 100) + doy;
  return era * 146097 + doe - 719468;
}

function civilFromDays(z) {
  const z0 = z + 719468;
  const era = Math.floor(z0 / 146097);
  const doe = z0 - era * 146097;
  const yoe = Math.floor((doe - Math.floor(doe / 1460) + Math.floor(doe / 36524) - Math.floor(doe / 146096)) / 365);
  const y0 = yoe + era * 400;
  const doy = doe - (365 * yoe + Math.floor(yoe / 4) - Math.floor(yoe / 100));
  const mp = Math.floor((5 * doy + 2) / 153);
  const d = doy - Math.floor((153 * mp + 2) / 5) + 1;
  const m = mp + (mp < 10 ? 3 : -9);
  return [y0 + (m <= 2 ? 1 : 0), m, d];
}

function cacheCompletionSet(completions, set) {
  const len = completions.length;
  completionSetCache.set(completions, { len, first: completions[0], last: completions[len - 1], set });
}

export function getCompletionSet(completions) {
  if (!completions?.length) return null;
  const cached = completionSetCache.get(completions);
  const len = completions.length;
  const first = completions[0];
  const last = completions[len - 1];
  if (cached && cached.len === len && cached.first === first && cached.last === last) {
    return cached.set;
  }
  const set = new Set(completions);
  cacheCompletionSet(completions, set);
  return set;
}

export function dayKey(date = new Date(), timeZone) {
  if (!timeZone) {
    return `${date.getFullYear()}-${TWO_DIGITS[date.getMonth() + 1]}-${TWO_DIGITS[date.getDate()]}`;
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
  return countWithDates(habit, day);
}

export function countWithDates(habit, day, dates) {
  const daily = habit.dailyCounts;
  const n = daily && Object.hasOwn(daily, day) ? Number(daily[day] || 0) : 0;
  if (n >= 1 || Number.isNaN(n)) return n;
  const set = dates === undefined ? getCompletionSet(habit.completions) : dates;
  return Math.max(0, n, set?.has(day) ? 1 : 0);
}

export function total(habit) {
  const daily = habit.dailyCounts;
  const completions = habit.completions;
  let sum = 0;
  if (daily) {
    for (const day in daily) {
      if (!Object.hasOwn(daily, day)) continue;
      const n = Number(daily[day] || 0);
      if (n > 0 || Number.isNaN(n)) sum += n;
    }
  }
  const set = getCompletionSet(completions);
  if (set) {
    for (const day of set) {
      const d = daily && Object.hasOwn(daily, day) ? Number(daily[day] || 0) : 0;
      if (d < 1) sum += 1 - (d > 0 ? d : 0);
    }
  }
  return sum;
}

function applyChangeInPlace(habit, day, delta, draft) {
  const next = Math.max(0, countWithDates(habit, day, draft) + delta);
  habit.dailyCounts[day] = next;
  const existing = (habit.completions ??= []);
  const dates = draft ?? getCompletionSet(existing);
  if (next) {
    if (!draft && dates?.has(day) && dates.size === existing.length) return;
    draft ??= new Set(dates);
    draft.add(day);
  } else if (dates?.has(day)) {
    // Undo alone must preserve duplicate legacy entries for unrelated days.
    if (!draft && dates.size !== existing.length) {
      habit.completions = existing.filter(d => d !== day);
      return;
    }
    draft ??= new Set(dates);
    draft.delete(day);
  }
  return draft;
}

function finishChanges(result, dates) {
  if (dates) {
    result.completions = [...dates];
    cacheCompletionSet(result.completions, dates);
  }
  return result;
}

export function change(habit, day, delta) {
  const result = { ...habit, dailyCounts: { ...habit.dailyCounts } };
  const dates = applyChangeInPlace(result, day, delta);
  return finishChanges(result, dates);
}

export function projectLogs(habit, ops) {
  // Replay in order, copying the snapshot's dates only on a membership change.
  let result = habit;
  let dates;
  for (const op of ops) {
    if (habit.logOps?.[op.id]) continue;
    if (result === habit) result = { ...habit, dailyCounts: { ...habit.dailyCounts } };
    dates = applyChangeInPlace(result, op.day, op.delta, dates);
  }
  return finishChanges(result, dates);
}

export function streak(habit, today = dayKey()) {
  const daily = habit.dailyCounts;
  const completions = habit.completions;
  let completionSet = null;
  let n = 0;
  const parsed = parseDay(today);
  if (!parsed) {
    const cursor = new Date(`${today}T00:00:00Z`);
    while (true) {
      const day = cursor.toISOString().slice(0, 10);
      const dc = daily && Object.hasOwn(daily, day) ? Number(daily[day] || 0) : 0;
      if (Number.isNaN(dc)) break;
      if (dc <= 0) {
        if (!completions?.length) break;
        if (!completionSet) completionSet = getCompletionSet(completions);
        if (!completionSet.has(day)) break;
      }
      n++;
      cursor.setUTCDate(cursor.getUTCDate() - 1);
    }
    return n;
  }
  let [y, m, d] = parsed;
  while (true) {
    const day = formatDay(y, m, d);
    const dc = daily && Object.hasOwn(daily, day) ? Number(daily[day] || 0) : 0;
    if (Number.isNaN(dc)) break;
    if (dc <= 0) {
      if (!completions?.length) break;
      if (!completionSet) completionSet = getCompletionSet(completions);
      if (!completionSet.has(day)) break;
    }
    n++;
    d--;
    if (d === 0) {
      m--;
      if (m === 0) {
        m = 12;
        y--;
      }
      d = daysInMonth(y, m);
    }
  }
  return n;
}

export function shiftDay(day, offset) {
  const parsed = parseDay(day);
  if (parsed && Number.isInteger(offset)) {
    if (offset === 0) return day;
    const [y, m, d] = civilFromDays(daysFromCivil(parsed[0], parsed[1], parsed[2]) + offset);
    return formatDay(y, m, d);
  }
  const date = new Date(day + "T00:00:00Z");
  date.setUTCDate(date.getUTCDate() + offset);
  return date.toISOString().slice(0, 10);
}

export function dayRange(start, length) {
  if (length <= 0) return [];
  const days = new Array(length);
  const parsed = parseDay(start);
  if (!parsed) {
    for (let i = 0; i < length; i++) days[i] = shiftDay(start, i);
    return days;
  }
  let [y, m, d] = parsed;
  let maxDay = daysInMonth(y, m);
  for (let i = 0; i < length; i++) {
    days[i] = formatDay(y, m, d);
    d++;
    if (d > maxDay) {
      d = 1;
      m++;
      if (m > 12) {
        m = 1;
        y++;
      }
      maxDay = daysInMonth(y, m);
    }
  }
  return days;
}

export function monday(day) {
  const parsed = parseDay(day);
  if (parsed) {
    const z = daysFromCivil(parsed[0], parsed[1], parsed[2]);
    const back = ((z + 3) % 7 + 7) % 7;
    if (back === 0) return day;
    const [y, m, d] = civilFromDays(z - back);
    return formatDay(y, m, d);
  }
  return shiftDay(day, -((new Date(day + "T00:00:00Z").getUTCDay() + 6) % 7));
}

export function goalProgress(habit, day) {
  const goal = habit.goal;
  if (!goal || !["daily", "weekly"].includes(goal.period) || !Number.isInteger(goal.target) || goal.target < 1 || goal.target > 999) return null;
  if (goal.period === "daily") {
    return { start: day, logged: count(habit, day), target: goal.target, period: goal.period };
  }
  const start = monday(day);
  let logged = 0;
  const parsed = parseDay(start);
  if (parsed) {
    let [y, m, d] = parsed;
    for (let i = 0; i < 7; i++) {
      const date = formatDay(y, m, d);
      if (date > day) break;
      logged += count(habit, date);
      d++;
      if (d > daysInMonth(y, m)) {
        d = 1;
        m++;
        if (m > 12) {
          m = 1;
          y++;
        }
      }
    }
  } else {
    for (let i = 0; i < 7; i++) {
      const date = shiftDay(start, i);
      if (date <= day) logged += count(habit, date);
    }
  }
  return { start, logged, target: goal.target, period: goal.period };
}

export function activityStats(habit, today) {
  const firstWindow = shiftDay(today, -27);
  const w1 = shiftDay(today, -20);
  const w2 = shiftDay(today, -13);
  const w3 = shiftDay(today, -6);
  const daily = habit.dailyCounts;
  const completions = getCompletionSet(habit.completions);
  let first;
  let activeDays = 0;
  let recentDays = 0;
  let recentLogs = 0;
  const weeks = [0, 0, 0, 0];

  const visit = (day, c) => {
    if (day > today || !(c > 0)) return;
    activeDays++;
    if (!first || day < first) first = day;
    if (day >= firstWindow) {
      recentDays++;
      recentLogs += c;
      if (day < w1) weeks[0] += c;
      else if (day < w2) weeks[1] += c;
      else if (day < w3) weeks[2] += c;
      else weeks[3] += c;
    }
  };

  if (daily) {
    for (const day in daily) {
      if (!Object.hasOwn(daily, day)) continue;
      const n = Number(daily[day] || 0);
      if (Number.isNaN(n)) continue;
      const c = Math.max(n, completions?.has(day) ? 1 : 0);
      visit(day, c);
    }
  }
  if (completions) {
    for (const day of completions) {
      if (daily && Object.hasOwn(daily, day)) continue;
      visit(day, 1);
    }
  }

  return {
    first,
    activeDays,
    recentDays,
    recentLogs,
    weeks,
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
