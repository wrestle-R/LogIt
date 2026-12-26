import { test } from "node:test";
import assert from "node:assert/strict";
import { StatisticsRequestTracker } from "./statistics-request";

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
