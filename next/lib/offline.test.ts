import { test, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { enqueue, queued, flush, project, reconcilePending } from "./offline";
class MemoryStorage {
  data = new Map<string, string>();
  get length() {
    return this.data.size;
  }
  key(i: number) {
    return [...this.data.keys()][i] ?? null;
  }
  getItem(k: string) {
    return this.data.get(k) ?? null;
  }
  setItem(k: string, v: string) {
    this.data.set(k, v);
  }
  removeItem(k: string) {
    this.data.delete(k);
  }
}
let storage: MemoryStorage;
beforeEach(() => {
  storage = new MemoryStorage();
  Object.defineProperty(globalThis, "localStorage", {
    configurable: true,
    value: storage,
  });
  Object.defineProperty(globalThis, "navigator", {
    configurable: true,
    value: { onLine: true },
  });
});
test("queue is durable and separated by account", () => {
  enqueue("a", "h", "2026-11-14", 1);
  enqueue("b", "h", "2026-11-14", 1);
  assert.equal(queued("a").length, 1);
  assert.equal(queued("b").length, 1);
  assert.equal(storage.length, 2);
});
test("offline flush leaves operations intact", async () => {
  Object.defineProperty(navigator, "onLine", {
    value: false,
    configurable: true,
  });
  enqueue("a", "h", "2026-11-14", 1);
  let calls = 0;
  await flush(
    "a",
    async () => {
      calls++;
    },
    () => {},
  );
  assert.equal(calls, 0);
  assert.equal(queued("a").length, 1);
});
test("failed sync retains operations for retry", async () => {
  enqueue("a", "h", "2026-11-14", 1);
  await assert.rejects(
    flush(
      "a",
      async () => {
        throw Error("offline");
      },
      () => {},
    ),
  );
  assert.equal(queued("a").length, 1);
  await flush(
    "a",
    async () => {},
    () => {},
  );
  assert.equal(queued("a").length, 0);
});
test("operations arriving during sync are not lost", async () => {
  enqueue("a", "h", "2026-11-14", 1);
  let applied = 0;
  await flush(
    "a",
    async () => {
      applied++;
      if (applied === 1) enqueue("a", "h", "2026-11-14", 1);
    },
    () => {},
  );
  assert.equal(applied, 2);
  assert.equal(queued("a").length, 0);
});
test("projection skips server-acknowledged operations", () => {
  const op = enqueue("a", "h", "2026-11-14", 1);
  const h = {
    id: "h",
    completions: [],
    dailyCounts: { "2026-11-14": 2 },
    logOps: { [op.id]: true },
  };
  assert.equal(project([h], queued("a"))[0].dailyCounts["2026-11-14"], 2);
});
test("projection keeps the base references when no operation needs applying", () => {
  const op = enqueue("a", "h", "2026-11-14", 1);
  const h = { id: "h", logOps: { [op.id]: true } };
  const other = { id: "other" };
  const base = [h, other];
  assert.equal(project(base, []), base);
  assert.equal(project(base, queued("a")), base);
});
test("projection applies queued completion and undo without duplicates", () => {
  const completion = enqueue("a", "h", "2026-11-14", 1, "completion");
  const undo = enqueue("a", "h", "2026-11-14", -1, "undo");
  localStorage.setItem(`logit-op:a:${completion.id}`, JSON.stringify({ ...completion, createdAt: 1 }));
  localStorage.setItem(`logit-op:a:${undo.id}`, JSON.stringify({ ...undo, createdAt: 2 }));
  const h = {
    id: "h",
    completions: [] as string[],
    dailyCounts: {} as Record<string, number>,
  };
  const result = project([h], queued("a"))[0];
  assert.equal(result.dailyCounts["2026-11-14"], 0);
  assert.deepEqual(result.completions, []);
});
test("an acknowledged log stays visible until the live activity includes it", async () => {
  const day = "2026-11-14";
  const op = enqueue("a", "h", day, 1);
  const habit = { id: "h", userId: "a", dailyCounts: { [day]: 1 }, completions: [day] };
  const pending = queued("a");
  await flush("a", async () => {}, () => {});
  assert.deepEqual(queued("a"), []);

  const waiting = reconcilePending("a", pending, queued("a"), [habit]);
  assert.equal(waiting, pending);
  assert.equal(project([habit], waiting)[0].dailyCounts[day], 2);

  const updated = { ...habit, dailyCounts: { [day]: 2 }, logOps: { [op.id]: true } };
  assert.equal(project([updated], waiting)[0], updated);
  assert.deepEqual(reconcilePending("a", waiting, [], [updated]), []);
});
test("new undo and redo taps stay in order as snapshots catch up", () => {
  const day = "2026-11-14";
  const habit = { id: "h", userId: "a", dailyCounts: { [day]: 0 }, completions: [] };
  const log = enqueue("a", "h", day, 1);
  const undo = enqueue("a", "h", day, -1);
  const redo = enqueue("a", "h", day, 1);
  const pending = reconcilePending("a", [log, undo], [undo, redo], [habit]);
  assert.deepEqual(pending, [log, undo, redo]);
  assert.equal(project([habit], pending)[0].dailyCounts[day], 1);

  const first = { ...habit, dailyCounts: { [day]: 1 }, logOps: { [log.id]: true } };
  const rest = reconcilePending("a", pending, [redo], [first]);
  assert.deepEqual(rest, [undo, redo]);
  assert.equal(project([first], rest)[0].dailyCounts[day], 1);

  const last = { ...first, logOps: { [log.id]: true, [undo.id]: true, [redo.id]: true } };
  const beforeDequeue = reconcilePending("a", rest, [redo], [last]);
  assert.equal(project([last], beforeDequeue)[0], last);
  assert.deepEqual(reconcilePending("a", beforeDequeue, [], [last]), []);
});
test("pending projections cannot follow a deleted activity or a different account", () => {
  const op = enqueue("a", "h", "2026-11-14", 1);
  const other = { id: "h", userId: "b" };
  assert.deepEqual(reconcilePending("a", [op], [], []), []);
  assert.deepEqual(reconcilePending("a", [op], [], [other]), []);
  assert.deepEqual(reconcilePending("b", [op], [], [other]), []);
});
test("queued edits preserve the snapshot and apply in order across days", () => {
  const day = "2026-11-14";
  const past = "2026-11-13";
  const habit = Object.freeze({
    id: "h",
    completions: Object.freeze([past, day]),
    dailyCounts: Object.freeze({ [day]: 2 }),
    logOps: { saved: true },
  });
  const other = { ...habit, id: "other" };
  const edit = (id: string, day: string, delta: number) => ({
    id, day, delta, owner: "a", habit: "h",
  });
  const edits = [
    edit("undo", past, -1),
    edit("saved", day, 1),
    edit("undo-again", past, -1),
    edit("log", day, 1),
    edit("restore", past, 1),
  ];
  const [projected, untouched] = project([habit, other], edits);

  assert.deepEqual(projected.dailyCounts, { [day]: 3, [past]: 1 });
  assert.deepEqual(projected.completions, [day, past]);
  assert.equal(untouched, other);
  assert.deepEqual(habit.dailyCounts, { [day]: 2 });
  assert.deepEqual(habit.completions, [past, day]);
});

test("replaying offline edits keeps legacy dates and independent projections intact", () => {
  const first = "2026-11-14";
  const second = "2026-11-15";
  const third = "2026-11-16";
  const habit = { id: "h", completions: [first, first, second], dailyCounts: {} };
  const edit = (day: string, delta: number) => enqueue("a", "h", day, delta);

  const removed = project([habit], [edit(second, -1), edit(second, -1)])[0];
  assert.deepEqual(removed.completions, [first, first]);

  const replayed = project([habit], [
    edit(third, 1), edit(first, -1), edit(first, -1), edit(first, 1), edit(third, -1),
  ])[0];
  assert.deepEqual(replayed.completions, [second, first]);
  assert.deepEqual(replayed.dailyCounts, { [first]: 1, [third]: 0 });

  const again = project([habit], [edit(second, 1), edit(first, 1)])[0];
  assert.deepEqual(again.dailyCounts, { [first]: 2, [second]: 2 });
  assert.deepEqual(habit.completions, [first, first, second]);
  assert.deepEqual(removed.completions, [first, first]);
});

test("flush sends the remaining queue in order after each successful sync", async () => {
  const ops = [
    enqueue("a", "h1", "2026-11-14", 1, "op-1"),
    enqueue("a", "h2", "2026-11-15", 1, "op-2"),
    enqueue("a", "h1", "2026-11-16", -1, "op-3"),
  ];
  ops.forEach((op, idx) => {
    localStorage.setItem(`logit-op:a:${op.id}`, JSON.stringify({ ...op, createdAt: idx + 1 }));
  });
  const applied: string[] = [];
  const snapshots: string[][] = [];
  await flush(
    "a",
    async (op) => {
      applied.push(op.id);
    },
    (remaining) => {
      snapshots.push(remaining.map((op) => op.id));
    },
  );
  assert.deepEqual(applied, ["op-1", "op-2", "op-3"]);
  assert.deepEqual(snapshots, [["op-2", "op-3"], ["op-3"], []]);
  assert.equal(queued("a").length, 0);
});

test("a second tab can replace a waiting operation without changing storage length", async () => {
  const save = (id: string, createdAt: number) => {
    const op = { id, owner: "a", habit: "h", day: "2026-11-14", delta: 1, createdAt };
    storage.setItem(`logit-op:a:${id}`, JSON.stringify(op));
  };
  save("first", 1);
  save("next", 3);
  save("removed", 4);
  const applied: string[] = [];
  const snapshots: string[][] = [];
  await flush("a", async ({ id }) => {
    applied.push(id);
    if (id === "first") {
      storage.removeItem("logit-op:a:removed");
      save("inserted", 2);
    }
  }, remaining => snapshots.push(remaining.map(op => op.id)));
  assert.deepEqual(applied, ["first", "inserted", "next"]);
  assert.deepEqual(snapshots, [["inserted", "next"], ["next"], []]);
  assert.deepEqual(queued("a"), []);
});

test("flush picks up external storage insertions, skips removed ops, and stops when offline", async () => {
  localStorage.setItem("logit-op:a:b", JSON.stringify({ id: "b", owner: "a", habit: "h", day: "2026-11-14", delta: 1, createdAt: 10 }));
  localStorage.setItem("logit-op:a:c", JSON.stringify({ id: "c", owner: "a", habit: "h", day: "2026-11-14", delta: 1, createdAt: 20 }));
  localStorage.setItem("logit-op:a:d", JSON.stringify({ id: "d", owner: "a", habit: "h", day: "2026-11-14", delta: 1, createdAt: 30 }));
  const applied: string[] = [];
  await flush(
    "a",
    async (op) => {
      applied.push(op.id);
      if (op.id === "b") {
        localStorage.setItem("logit-op:a:early", JSON.stringify({ id: "early", owner: "a", habit: "h", day: "2026-11-14", delta: 1, createdAt: 1 }));
      }
      if (op.id === "early") {
        localStorage.removeItem("logit-op:a:c");
        Object.defineProperty(navigator, "onLine", { value: false, configurable: true });
      }
    },
    () => {},
  );
  assert.deepEqual(applied, ["b", "early"]);
  assert.deepEqual(queued("a").map((op) => op.id), ["d"]);
});

test("reconcilePending preserves awaiting ops across multiple habits and stops once acknowledged", () => {
  const op1 = { id: "op1", owner: "a", habit: "h1", day: "2026-11-14", delta: 1 };
  const op2 = { id: "op2", owner: "a", habit: "h2", day: "2026-11-14", delta: 1 };
  const op3 = { id: "op3", owner: "a", habit: "h1", day: "2026-11-15", delta: 1 };
  const h1 = { id: "h1", userId: "a", logOps: {} as Record<string, boolean> };
  const h2 = { id: "h2", userId: "a", logOps: { op2: true } };
  const h1Dup = { id: "h1", userId: "a", logOps: { op1: true } };
  const reconciled = reconcilePending("a", [op1, op2], [op3], [h1, h2, h1Dup]);
  assert.deepEqual(reconciled, [op1, op3]);
});
