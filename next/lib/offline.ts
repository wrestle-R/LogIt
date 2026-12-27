import { change } from "./model.mjs";
export type PendingLog = {
  id: string;
  owner: string;
  habit: string;
  day: string;
  delta: number;
};
export function queued(owner: string): PendingLog[] {
  const prefix = `logit-op:${owner}:`;
  const result: (PendingLog & { createdAt: number })[] = [];
  for (let i = 0; i < localStorage.length; i++) {
    const key = localStorage.key(i);
    if (!key?.startsWith(prefix)) continue;
    try {
      const x = JSON.parse(localStorage.getItem(key) || "null");
      if (
        x?.owner === owner &&
        typeof x.id === "string" &&
        typeof x.habit === "string" &&
        /^\d{4}-\d{2}-\d{2}$/.test(x.day) &&
        (x.delta === 1 || x.delta === -1)
      )
        result.push(x);
    } catch {}
  }
  return result.sort(
    (a, b) => a.createdAt - b.createdAt || a.id.localeCompare(b.id),
  );
}
export function enqueue(
  owner: string,
  habit: string,
  day: string,
  delta: number,
  id = crypto.randomUUID(),
) {
  const key = `logit-op:${owner}:${id}`;
  const existing = localStorage.getItem(key);
  if (existing !== null) return JSON.parse(existing) as PendingLog & { createdAt: number };
  const op = {
    id,
    owner,
    habit,
    day,
    delta,
    createdAt: Date.now() + (performance.now() % 1),
  };
  localStorage.setItem(key, JSON.stringify(op));
  return op;
}
// A successful transaction can leave storage before the live query catches up.
// Keep those earlier operations ahead of any new taps until the snapshot
// includes their IDs. Never replay them against a deleted or foreign activity.
export function reconcilePending(
  owner: string,
  previous: PendingLog[],
  queue: PendingLog[],
  habits: { id: string; userId?: string; logOps?: Record<string, boolean> }[],
): PendingLog[] {
  if (!previous.length) return queue;
  const queuedIds = new Set(queue.map((op) => op.id));
  const awaiting = previous.filter((op) => {
    if (op.owner !== owner || queuedIds.has(op.id)) return false;
    const habit = habits.find((h) => h.id === op.habit && h.userId === owner);
    return habit && !habit.logOps?.[op.id];
  });
  const next = awaiting.concat(queue);
  return next.length === previous.length && next.every((op, i) => op.id === previous[i].id && op.owner === previous[i].owner)
    ? previous
    : next;
}

export function project<
  T extends { id: string; logOps?: Record<string, boolean> },
>(base: T[], ops: PendingLog[]): T[] {
  if (ops.length === 0) return base;
  if (ops.length === 1) {
    const single = ops[0];
    let changed = false;
    const next = base.map((h) => {
      if (h.id !== single.habit || h.logOps?.[single.id]) return h;
      changed = true;
      return change(h, single.day, single.delta) as T;
    });
    return changed ? next : base;
  }
  const byHabit = new Map<string, PendingLog[]>();
  for (const op of ops) {
    let list = byHabit.get(op.habit);
    if (!list) {
      list = [];
      byHabit.set(op.habit, list);
    }
    list.push(op);
  }
  let changed = false;
  const next = base.map((h) => {
    const list = byHabit.get(h.id);
    if (!list) return h;
    let current = h;
    for (const op of list) {
      if (!current.logOps?.[op.id]) {
        current = change(current, op.day, op.delta) as T;
        changed = true;
      }
    }
    return current;
  });
  return changed ? next : base;
}
const running = new Map<string, Promise<void>>();
export function flush(
  owner: string,
  apply: (op: PendingLog) => Promise<void>,
  updated: () => void,
): Promise<void> {
  const active = running.get(owner);
  if (active) return active;
  const work = (async () => {
    while (navigator.onLine) {
      const op = queued(owner)[0];
      if (!op) break;
      await apply(op);
      localStorage.removeItem(`logit-op:${owner}:${op.id}`);
      updated();
    }
  })().finally(() => running.delete(owner));
  running.set(owner, work);
  return work;
}
