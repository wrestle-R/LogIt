import { archiveActivity, changeArchive, readArchive } from "../activity-archive";
import assert from "node:assert/strict";
import { createHash, randomUUID } from "node:crypto";
import { before, test } from "node:test";
import { deleteApp, initializeApp } from "firebase/app";
import {
  connectFirestoreEmulator, doc, getDocFromServer, getFirestore, deleteDoc, setDoc, runTransaction, serverTimestamp, terminate,
} from "firebase/firestore";
import { firebaseAdmin } from "../firebase-admin";
import { GET as publicEmbed } from "../../app/embed/[id]/[format]/route";
import { POST as postCounts } from "../../app/api/v1/counts/route";
import { GET as getDeveloper, POST as postDeveloper } from "../../app/api/developer/[action]/route";
import { POST as postOAuth } from "../../app/api/oauth/[action]/route";
import { POST as postMcp } from "../../app/api/mcp/route";
import { GET as protectedMetadata } from "../../app/.well-known/oauth-protected-resource/route";
import { GET as issuerMetadata } from "../../app/.well-known/oauth-authorization-server/route";
import { backupSchema } from "./backup";
import { exportAccount, importAccount } from "./backup-server";
import { liveProjection } from "./embed-server";
import { changeAchievement, changeConnection, changeEmbed, changeSettings, overview } from "./manage";
import { consent, exchange, register } from "./oauth";
import { batchSchema } from "./schema";
import { authenticate, connections, hash, ownerRef, requestLimit, useConnection } from "./server";

const base = "http://localhost:3034";
const endpoint = base + "/api/mcp";
function unique() { return randomUUID(); }
before(() => {
  assert.match(process.env.FIRESTORE_EMULATOR_HOST ?? "", /^(localhost|127\.0\.0\.1):\d+$/, "Tests require a local Firestore emulator");
  assert.ok((process.env.GCLOUD_PROJECT ?? "demo-logit").startsWith("demo-"), "Use a demo-only project ID");
  assert.notEqual(process.env.NODE_ENV, "production");
  assert.ok(!process.env.LOGIT_PUBLIC_ORIGIN, "Run emulator tests without LOGIT_PUBLIC_ORIGIN");
});

async function fixture() {
  const { db } = firebaseAdmin();
  const uid = unique();
  const activityId = unique();
  const other = unique();
  const activity = db.collection("habits").doc(activityId);
  await Promise.all([
    activity.create({ name: "Private Reading", userId: uid, completions: ["2026-11-30"], dailyCounts: {} }),
    db.collection("habits").doc(other).create({ name: "Other owner", userId: "other" }),
    changeSettings(db, uid, { enabled: true, detectedZone: "Asia/Kolkata" }),
  ]);
  const { id, secret } = await changeConnection(db, uid, {
    op: "create", connection: { name: "Test key", activities: [activityId], scopes: ["write"] },
  }) as { id: string; secret: string };
  return { db, uid, activityId, activity, other, id, secret };
}

const counts = (secret: string, key: string, body: unknown) => postCounts(new Request(base + "/api/v1/counts", {
  method: "POST", headers: { Authorization: "Bearer " + secret, "Idempotency-Key": key, "Content-Type": "application/json" },
  body: JSON.stringify(body),
}));

test("REST batch is scoped, atomic, defaults to one, persists no plaintext, and stops on revoke", async () => {
  const { db, uid, activityId, activity, other, id, secret } = await fixture();
  const denied = await counts(secret, "denied-ops", { entries: [{ activityId }, { activityId: other, count: 4 }] });
  assert.equal(denied.status, 403);
  assert.deepEqual((await activity.get()).get("dailyCounts"), {});
  assert.equal((await counts(secret, "invalid-ops", { entries: [{ activityId, count: -1 }] })).status, 400);
  const payload = { entries: [{ activityId }, { activityId, count: 2 }] };
  const replies = await Promise.all([counts(secret, "same-run", payload), counts(secret, "same-run", payload)]);
  assert.deepEqual(replies.map(reply => reply.status), [200, 200]);
  const [first, second] = await Promise.all(replies.map(reply => reply.json()));
  assert.deepEqual(first, second);
  assert.equal(first.entries[0].count, 3);
  assert.equal(first.entries[0].delta, 3);
  assert.equal((await counts(secret, "same-run", { entries: [{ activityId }] })).status, 409);
  assert.equal((await ownerRef(db, uid).collection("events").get()).size, 1);
  const stored = (await connections(db).doc(id).get()).data()!;
  assert.equal(stored.secretHash, hash(secret));
  assert.ok(!JSON.stringify(stored).includes(secret));
  const usage = (await overview(db, uid)).connections[0];
  assert.deepEqual({ calls: usage.requests, errors: usage.errors, used: usage.windowRequests }, { calls: 5, errors: 3, used: 4 });
  await changeConnection(db, uid, { op: "revoke", id });
  assert.equal((await counts(secret, "fresh-run", payload)).status, 401);
});

test("retry across midnight keeps the original date and timezone changes require consent", async () => {
  const { db, uid, activityId, activity, id, secret } = await fixture();
  const grant = await authenticate(db, secret, "api");
  const operation = { type: "increment" as const, batch: batchSchema.parse({ entries: [{ activityId }] }), retry: "across-midnight" };
  assert.equal((await changeSettings(db, uid, { detectedZone: "America/New_York" })).timeZone,
    new Intl.DateTimeFormat("en", { timeZone: "Asia/Kolkata" }).resolvedOptions().timeZone);
  const before = await useConnection(db, grant, operation, new Date("2026-12-01T18:29:59Z"));
  const after = await useConnection(db, grant, operation, new Date("2026-12-01T18:30:01Z"));
  assert.deepEqual(before, after);
  assert.deepEqual((await activity.get()).get("dailyCounts"), { "2026-12-01": 1 });
  assert.equal((await changeSettings(db, uid, { detectedZone: "America/New_York", confirmChange: true })).timeZone, "America/New_York");
  await connections(db).doc(id).update({ window: Math.floor(Date.now() / 3_600_000), windowRequests: requestLimit });
  assert.deepEqual(await (await counts(secret, operation.retry, operation.batch)).json(), before);
  assert.equal((await counts(secret, "fresh-run", { entries: [{ activityId }] })).status, 429);
  const usage = (await overview(db, uid)).connections[0];
  assert.equal(usage.limited, 1);
});

async function oauthGrant(uid: string, activityId: string, approved: ("activities:read" | "counts:write")[]) {
  const { db } = firebaseAdmin();
  const request = new Request(base + "/api/oauth/token");
  const redirect_uri = "https://client.example/callback";
  const registration = await register(db, { client_name: "Test MCP", redirect_uris: [redirect_uri] });
  const verifier = "A".repeat(50);
  const challenge = createHash("sha256").update(verifier).digest("base64url");
  const authorization = { client_id: registration.client_id, redirect_uri, response_type: "code",
    code_challenge_method: "S256", code_challenge: challenge, state: "keep-this-state",
    resource: endpoint, scope: "activities:read counts:write" };
  await assert.rejects(consent(db, uid, request, { authorization: { ...authorization, redirect_uri: "https://wrong.example" }, decision: "allow",
    activities: [activityId], scopes: approved }), /Redirect is not registered/);
  const result = await consent(db, uid, request, { authorization, decision: "allow", activities: [activityId], scopes: approved });
  const callback = new URL(result.callback);
  assert.equal(callback.searchParams.get("state"), "keep-this-state");
  assert.equal(callback.searchParams.get("iss"), base);
  const input = { grant_type: "authorization_code", redirect_uri, client_id: registration.client_id, code: callback.searchParams.get("code"),
    code_verifier: verifier, resource: endpoint };
  await assert.rejects(exchange(db, request, { ...input, resource: base + "/other" }), /Unknown resource/);
  await assert.rejects(exchange(db, request, { ...input, code_verifier: "B".repeat(50) }), /invalid or expired/);
  const token = await exchange(db, request, input);
  await assert.rejects(exchange(db, request, input), /invalid or expired/);
  assert.equal(token.scope, approved.join(" "));
  return token.access_token;
}

async function mcp(token: string, method: string, params: unknown = {}) {
  const response = await postMcp(new Request(endpoint, { method: "POST",
    headers: { Authorization: "Bearer " + token, "Content-Type": "application/json",
      Accept: "application/json, text/event-stream", "MCP-Protocol-Version": "2025-06-18" },
    body: JSON.stringify({ jsonrpc: "2.0", method, params, id: 1 }),
  }));
  const raw = await response.text();
  const data = raw.startsWith("event:") ? raw.split("\n").find(line => line.startsWith("data:"))?.slice(5).trim() : raw;
  return { status: response.status, body: data ? JSON.parse(data) : null };
}

test("MCP discovery, OAuth PKCE, scope filtering, shared receipts, and revoke work through the MCP transport", async () => {
  const { db, uid, activityId, activity, secret } = await fixture();
  const challenge = await postMcp(new Request(endpoint, { method: "POST" }));
  assert.equal(challenge.status, 401);
  const metadataUrl = challenge.headers.get("www-authenticate")?.match(/resource_metadata="([^"]+)"/)?.[1];
  assert.equal(metadataUrl, base + "/.well-known/oauth-protected-resource/api/mcp");
  const [resource, issuer] = await Promise.all([protectedMetadata(new Request(endpoint)).json(), (await issuerMetadata(new Request(endpoint))).json()]);
  assert.equal(resource.resource, endpoint);
  assert.equal(issuer.issuer, base);
  assert.deepEqual(issuer.code_challenge_methods_supported, ["S256"]);

  const token = await oauthGrant(uid, activityId, ["activities:read", "counts:write"]);
  const listing = await mcp(token, "tools/list");
  assert.equal(listing.status, 200, JSON.stringify(listing));
  assert.deepEqual(listing.body.result.tools.map((item: { name: string }) => item.name).sort(), ["add_count", "get_activity_stats", "list_activities"]);
  const result = await mcp(token, "tools/call", { name: "list_activities", arguments: {} });
  assert.deepEqual(JSON.parse(result.body.result.content[0].text), { activities: [{ id: activityId, name: "Private Reading" }] });
  const { body: first } = await mcp(token, "tools/call", { name: "add_count", arguments: { entries: [{ activityId }], idempotencyKey: "mcp-retry" } });
  const { body: replay } = await mcp(token, "tools/call", { name: "add_count", arguments: { entries: [{ activityId }], idempotencyKey: "mcp-retry" } });
  assert.deepEqual(first, replay);
  assert.equal(JSON.parse(first.result.content[0].text).entries[0].count, 1);
  assert.equal((await counts(token, "mcp-retry", { entries: [{ activityId }] })).status, 401);
  assert.equal((await mcp(secret, "tools/list")).status, 401);
  const rest = await counts(secret, "mcp-retry", { entries: [{ activityId }] });
  assert.equal((await rest.json()).entries[0].count, 2, "receipts must be scoped to the connection");
  assert.equal(Object.values((await activity.get()).get("dailyCounts")).reduce((a, b) => Number(a) + Number(b), 0), 2);
  assert.deepEqual((await ownerRef(db, uid).collection("events").get()).docs.map(doc => doc.get("via")).sort(), ["api", "mcp"]);

  const readonly = await oauthGrant(uid, activityId, ["activities:read"]);
  const onlyReads = await mcp(readonly, "tools/list");
  assert.deepEqual(onlyReads.body.result.tools.map((item: {name: string}) => item.name).sort(), ["get_activity_stats", "list_activities"]);
  const id = (await authenticate(db, readonly, "mcp", endpoint)).id;
  await changeConnection(db, uid, { op: "revoke", id });
  assert.equal((await mcp(readonly, "tools/list")).status, 401);
});

const wait = (ms: number) => new Promise(resolve => setTimeout(resolve, ms));
async function within<T>(promise: Promise<T>, ms = 5000): Promise<T> {
  let timer: ReturnType<typeof setTimeout>;
  try {
    return await Promise.race([promise, new Promise<never>((_, reject) => { timer = setTimeout(() => reject(new Error("Timed out")), ms); })]);
  } finally { clearTimeout(timer!); }
}

test("embeds publish allowlisted views and live sends only changed projections", async () => {
  const { db, uid, activityId, activity, other } = await fixture();
  const config = { template: "total", title: "Public totals", activities: [{ id: activityId, title: "Books" }], field: "total", footer: false };
  await assert.rejects(changeEmbed(db, uid, { op: "save", config: { ...config, activities: [{ id: other, title: "Oops" }] } }), /unavailable/);
  const { id } = await changeEmbed(db, uid, { op: "save", config }) as { id: string };
  const read = (format: string) => publicEmbed(new Request(`${base}/embed/${id}/${format}`), { params: Promise.resolve({ id, format }) });
  assert.match((await read("svg")).headers.get("content-type")!, /svg/);
  const frame = await read("iframe");
  assert.match(frame.headers.get("content-security-policy")!, /frame-ancestors \*/);
  assert.match(await frame.text(), /EventSource/);
  const publicState = await (await read("json")).json();
  assert.deepEqual(publicState.series, [{ title: "Books", value: 1 }]);
  assert.ok(!JSON.stringify(publicState).includes(activityId));
  const broken = await read("bogus");
  assert.equal(broken.status, 404);
  const abort = new AbortController();
  const response = await liveProjection(db, id, new Request(`${base}/embed/${id}/live`, { signal: abort.signal }), false);
  const reader = response.body!.getReader();
  const decode = (event: ReadableStreamReadResult<Uint8Array>) => new TextDecoder().decode(event.value);
  try {
    assert.match(decode(await within(reader.read())), /^:/);
    const initial = decode(await within(reader.read()));
    assert.match(initial, /"value":1/);
    assert.equal((await overview(db, uid)).embeds[0].live, 1);
    const pending = reader.read();
    await activity.update({ name: "Changed private title", order: 20 });
    await db.collection("habits").doc(other).update({ dailyCounts: { "2026-11-30": 50 } });
    assert.equal(await Promise.race([pending.then(() => "emitted"), wait(375).then(() => "silent")]), "silent");
    await activity.update({ dailyCounts: { "2026-11-30": 4 } });
    const changed = decode(await within(pending));
    assert.match(changed, /"value":4/);
    assert.doesNotMatch(changed, /Changed private title/);
    await changeEmbed(db, uid, { op: "revoke", id });
    assert.match(decode(await within(reader.read())), /event: revoked/);
    assert.ok((await within(reader.read())).done);
    assert.equal((await read("json")).status, 404);
    const reconnect = await publicEmbed(new Request(`${base}/embed/${id}/live?format=svg`), {
      params: Promise.resolve({ id, format: "live" }),
    });
    assert.match(await reconnect.text(), /event: revoked/);
    const metrics = (await overview(db, uid)).embeds[0];
    assert.equal(metrics.usage?.streams, 1);
    assert.equal(metrics.usage?.json, 1);
  } finally { abort.abort(); await reader.cancel(); }
});

test("rules enforce owner-only archive transactions and refuse hard delete or archive forgery", async () => {
  const { db, uid, activityId } = await fixture();
  const projectId = process.env.GCLOUD_PROJECT ?? "demo-logit";
  const [host, port] = process.env.FIRESTORE_EMULATOR_HOST!.split(":");
  const ownerApp = initializeApp({ projectId }, unique());
  const otherApp = initializeApp({ projectId }, unique());
  const owner = getFirestore(ownerApp);
  const other = getFirestore(otherApp);
  connectFirestoreEmulator(owner, host, Number(port), { mockUserToken: { sub: uid } });
  connectFirestoreEmulator(other, host, Number(port), { mockUserToken: { sub: "other" } });
  const live = doc(owner, "habits", activityId);
  const archive = doc(owner, "logitArchivedHabits", activityId);
  try {
    await assert.rejects(deleteDoc(live), { code: "permission-denied" });
    await assert.rejects(setDoc(archive, { userId: uid, deletedAt: serverTimestamp(), activity: { name: "Fake" } }), { code: "permission-denied" });
    await assert.rejects(getDocFromServer(doc(other, "habits", activityId)), { code: "permission-denied" });
    await runTransaction(owner, async transaction => {
      const data = (await transaction.get(live)).data();
      transaction.set(archive, { userId: uid, deletedAt: serverTimestamp(), activity: data });
      transaction.delete(live);
    });
    const archived = await getDocFromServer(archive);
    assert.equal(archived.get("activity.name"), "Private Reading");
    await assert.rejects(getDocFromServer(doc(other, "logitArchivedHabits", activityId)), { code: "permission-denied" });
    await assert.rejects(deleteDoc(doc(other, "logitArchivedHabits", activityId)), { code: "permission-denied" });
    await assert.rejects(runTransaction(owner, async tx => {
      tx.set(live, { userId: uid, name: "Modified restore" });
      tx.delete(archive);
    }), { code: "permission-denied" });
    await assert.rejects(setDoc(live, { userId: uid, name: "Resurrection" }), { code: "permission-denied" });
    const account = { db: owner, uid, current: () => uid };
    const original = archived.get("activity");
    await archiveActivity(account, activityId); // stale second device
    assert.equal((await db.collection("habits").doc(activityId).get()).exists, false);
    const [entry] = await readArchive(account);
    assert.equal(entry.name, "Private Reading");
    // Simulate a conflicting import. Neither record may silently replace the other.
    const conflicting = db.collection("habits").doc(activityId);
    await conflicting.create({ ...original, name: "Conflicting live activity" });
    await assert.rejects(archiveActivity(account, activityId), { code: "permission-denied" });
    await assert.rejects(changeArchive(account, entry, "restore"), { code: "permission-denied" });
    await assert.rejects(changeArchive(account, entry, "purge"), { code: "permission-denied" });
    assert.equal((await conflicting.get()).get("name"), "Conflicting live activity");
    await conflicting.delete();
    await assert.rejects(changeArchive({ ...account, current: () => "different" }, entry, "purge"));
    await changeArchive(account, entry, "restore");
    assert.deepEqual((await getDocFromServer(live)).data(), original);
    await archiveActivity(account, activityId);
    await assert.rejects(changeArchive(account, entry, "purge")); // stale confirmation
    const [fresh] = await readArchive(account);
    await changeArchive(account, fresh, "purge");
    assert.deepEqual(await readArchive(account), []);
    assert.equal((await db.collection("habits").doc(activityId).get()).exists, false);
  } finally {
    await Promise.all([terminate(owner), terminate(other)]);
    await Promise.all([deleteApp(ownerApp), deleteApp(otherApp)]);
  }
});

test("full account export includes archived records and safe reminder fields; import applies preview without overwrite", async () => {
  const { db, uid, activityId, id, other, secret } = await fixture();
  await changeAchievement(db, uid, { op: "save", achievement: { name: "Ten logs", activityId, metric: "counts", threshold: 10 } });
  const embed = await changeEmbed(db, uid, {
    op: "save", config: { template: "total", title: "Public total", activities: [{ id: activityId, title: "Books" }], field: "total", footer: false },
  });
  await db.collection("logitWebReminders").doc(unique()).create({
    uid, timeZone: "UTC", lastEvening: "2026-12-01", subscription: { endpoint: "private-endpoint", keys: { auth: "private-auth" } },
  });
  const initial = await exportAccount(db, uid);
  const deletedId = unique();
  const sleepSummaries = { "2026-11-29": { bedtime: 18000000, wakeTime: 40000000, edited: true, healthConnect: false } };
  const backup = backupSchema.parse({ ...initial, history: [...initial.history,
    { id: deletedId, deletedAt: "2026-11-30T00:00:00.000Z", activity: { name: "W".repeat(201), description: "Legacy description", sleepSummaries } },
    { id: other, activity: { name: "Conflict" } },
  ], achievements: [
    ...initial.achievements, { id: unique(), name: "Archived milestone", activityId: deletedId, metric: "counts", threshold: 10 },
  ] });
  const preview = await importAccount(db, uid, backup, "archive", false);
  assert.deepEqual(preview.history.map(item => item.status), ["already present", "will import to archive", "conflict"]);
  await assert.rejects(importAccount(db, uid, backup, "active", true, preview.revision), /Preview it again/);
  await importAccount(db, uid, backup, "archive", true, preview.revision);
  const output = await exportAccount(db, uid);
  assert.equal(output.history.find(item => item.id === deletedId)?.deletedAt, "2026-11-30T00:00:00.000Z");
  assert.ok(output.achievements.some(item => item.name === "Ten logs"));
  assert.ok(output.achievements.some(item => item.name === "Archived milestone" && item.activityId === deletedId));
  const archived = output.history.find(item => item.id === deletedId)!.activity;
  assert.equal(archived.name.length, 201);
  assert.equal(archived.description, "Legacy description");
  assert.deepEqual(archived.sleepSummaries, sleepSummaries);
  assert.deepEqual(output.reminders, [{ timeZone: "UTC", lastEvening: "2026-12-01", lastMissed: null }]);
  for (const secretValue of ["private-endpoint", "private-auth", "secretHash", secret]) assert.ok(!JSON.stringify(output).includes(secretValue));
  assert.equal((output.connections as { id: string }[])[0].id, id);
  assert.equal((output.embeds as { id: string }[])[0].id, embed.id);
  const again = await importAccount(db, uid, backup, "archive", false);
  assert.deepEqual(again.history.map(row => row.status), ["already present", "already present", "conflict"]);
});

test("owner routes require verified Firebase identity and OAuth consent carries that owner's activities", {
  skip: !process.env.FIREBASE_AUTH_EMULATOR_HOST,
}, async () => {
  const host = process.env.FIREBASE_AUTH_EMULATOR_HOST;
  assert.match(host ?? "", /^(localhost|127\.0\.0\.1):\d+$/);
  const { db } = firebaseAdmin();
  async function user() {
    const response = await fetch(`http://${host}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo-key`, {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email: `${unique()}@example.test`, password: unique(), returnSecureToken: true }),
    });
    assert.equal(response.status, 200);
    return await response.json() as { localId: string; idToken: string };
  }
  const [owner, stranger] = await Promise.all([user(), user()]);
  const activityId = unique();
  await db.collection("habits").doc(activityId).create({ userId: owner.localId, name: "Owner's data" });
  async function developer(action: string, token?: string, payload?: unknown) {
    const request = new Request(base + "/api/developer/" + action, {
      method: payload ? "POST" : "GET", headers: token ? { Authorization: "Bearer " + token } : {},
      body: payload ? JSON.stringify(payload) : undefined,
    });
    return (payload ? postDeveloper : getDeveloper)(request, { params: Promise.resolve({ action: action.split("?")[0] }) });
  }
  assert.equal((await developer("settings")).status, 401);
  assert.equal((await developer("settings", "invalid")).status, 401);
  assert.deepEqual(await (await developer("settings", owner.idToken)).json(), { enabled: false, timeZone: null });
  assert.equal((await developer("export", owner.idToken)).status, 403);
  assert.equal((await developer("settings", owner.idToken, { enabled: true, detectedZone: "UTC" })).status, 200);
  await developer("settings", stranger.idToken, { enabled: true, detectedZone: "UTC" });
  assert.deepEqual((await (await developer("overview", owner.idToken)).json()).activities, [{ id: activityId, name: "Owner's data" }]);
  assert.deepEqual((await (await developer("overview", stranger.idToken)).json()).activities, []);
  assert.equal((await developer("connections", stranger.idToken, { op: "create",
    connection: { name: "Invalid", activities: [activityId], scopes: ["write"] } })).status, 404);
  assert.equal((await developer("export", owner.idToken)).headers.get("content-type"), "application/zip");
  const jsonBackup = await (await developer("export?format=json", owner.idToken)).json();
  assert.equal(jsonBackup.history[0].id, activityId);
  assert.deepEqual((await (await developer("export?format=json", stranger.idToken)).json()).history, []);
  assert.equal((await developer("import", owner.idToken, { backup: jsonBackup, deleted: "skip", apply: true })).status, 409);

  async function oauth(action: string, payload: unknown, token?: string) {
    return postOAuth(new Request(base + "/api/oauth/" + action, {
      method: "POST", headers: {
        "Content-Type": action === "token" ? "application/x-www-form-urlencoded" : "application/json",
        ...(token ? { Authorization: "Bearer " + token } : {}),
      }, body: action === "token" ? new URLSearchParams(payload as Record<string, string>) : JSON.stringify(payload),
    }), { params: Promise.resolve({ action }) });
  }
  const redirects = ["https://client.example/callback"];
  const client = await oauth("register", { redirect_uris: redirects, client_name: "OAuth test" });
  assert.equal(client.status, 201);
  const { client_id } = await client.json();
  const code_verifier = "C".repeat(48);
  const authorization = { client_id, redirect_uri: redirects[0], response_type: "code", code_challenge_method: "S256",
    code_challenge: createHash("sha256").update(code_verifier).digest("base64url"), resource: endpoint, state: unique() };
  const detail = await oauth("details", authorization, owner.idToken);
  assert.equal(detail.status, 200);
  assert.equal((await detail.json()).activities[0].id, activityId);
  const decision = { authorization, decision: "allow", activities: [activityId], scopes: ["activities:read"] };
  assert.equal((await oauth("consent", decision, stranger.idToken)).status, 404);
  const allowed = await oauth("consent", decision, owner.idToken);
  assert.equal(allowed.status, 200);
  const code = new URL((await allowed.json()).callback).searchParams.get("code");
  const tokenResponse = await oauth("token", { grant_type: "authorization_code", code, code_verifier, client_id,
    redirect_uri: redirects[0], resource: endpoint });
  assert.equal(tokenResponse.status, 200);
  const { access_token } = await tokenResponse.json();
  const result = await mcp(access_token, "tools/call", { name: "get_activity_stats", arguments: { activityId } });
  assert.deepEqual(JSON.parse(result.body.result.content[0].text), { today: 0, total: 0, activeDays: 0, streak: 0, longestStreak: 0 });
});

test("an edit cannot recreate a deleted achievement", async () => {
  const { db, uid, activityId } = await fixture();
  const achievement = { name: "Ten logs", activityId, metric: "counts", threshold: 10 };
  const { id } = await changeAchievement(db, uid, { op: "save", achievement });
  await changeAchievement(db, uid, { op: "delete", id });
  await assert.rejects(changeAchievement(db, uid, { op: "save", id, achievement }), /achievement was deleted/);
  assert.equal((await ownerRef(db, uid).collection("achievements").doc(id).get()).exists, false);
});
