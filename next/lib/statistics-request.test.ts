import { test } from "node:test";
import assert from "node:assert/strict";
import { StatisticsRequestTracker, createCachedLoader } from "./statistics-request";

test("an identity change invalidates the old request and permits a fresh request", async () => {
  const requests = new StatisticsRequestTracker();
  const oldRequestId = requests.begin();
  requests.invalidate();
  const newRequestId = requests.begin();
  const displayed: string[] = [];
  let finish!: () => void;
  const oldLoaded = new Promise<void>((resolve) => {
    finish = resolve;
  }).then(() => {
    if (requests.isCurrent(oldRequestId)) displayed.push("old-account");
    if (requests.isCurrent(newRequestId)) displayed.push("new-account");
  });

  finish();
  await oldLoaded;

  assert.deepEqual(displayed, ["new-account"]);
});

test("closing Statistics invalidates its in-flight module import", () => {
  const requests = new StatisticsRequestTracker();
  const requestId = requests.begin();

  requests.invalidate();

  assert.equal(requests.isCurrent(requestId), false);
});

test("cached loader exposes resolved component synchronously and deduplicates concurrent loads", async () => {
  let calls = 0;
  let resolveLoad!: (value: string) => void;
  const loader = createCachedLoader(() => {
    calls++;
    return new Promise<string>((resolve) => {
      resolveLoad = resolve;
    });
  });

  assert.equal(loader.get(), null);
  const first = loader.load();
  const second = loader.load();
  assert.equal(calls, 1);
  assert.equal(loader.get(), null);

  resolveLoad("StatisticsComponent");
  assert.equal(await first, "StatisticsComponent");
  assert.equal(await second, "StatisticsComponent");
  assert.equal(loader.get(), "StatisticsComponent");
  assert.equal(await loader.load(), "StatisticsComponent");
  assert.equal(calls, 1);
});

test("cached loader clears rejected loads so a retry re-imports", async () => {
  let calls = 0;
  const loader = createCachedLoader(async () => {
    calls++;
    if (calls === 1) throw new Error("network down");
    return "Recovered";
  });

  await assert.rejects(loader.load(), /network down/);
  assert.equal(loader.get(), null);
  assert.equal(await loader.load(), "Recovered");
  assert.equal(loader.get(), "Recovered");
  assert.equal(calls, 2);
});
