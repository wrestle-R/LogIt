import { createHash, randomBytes, timingSafeEqual } from "node:crypto";
import { FieldValue, type DocumentData, type Firestore } from "firebase-admin/firestore";
import { z } from "zod";
import { firebaseAdmin } from "../firebase-admin";
import { dayKey } from "../model.mjs";
import { activityStats, id, increments, type Activity, type Batch, type ConnectionDetails } from "./schema";

export class ApiError extends Error {
  constructor(public status: number, message: string) { super(message); }
}
export function fail(status: number, message: string): never { throw new ApiError(status, message); }
export const privateHeaders = { "Cache-Control": "no-store" };
export const json = (data: unknown, status = 200) => Response.json(data, { status, headers: privateHeaders });
export function requestError(error: unknown) {
  if (error instanceof ApiError) return json({ error: error.message }, error.status);
  if (error instanceof z.ZodError) return json({ error: error.issues.map(issue => issue.path.join(".") + " " + issue.message).join("; ").slice(0, 500) }, 400);
  if (error instanceof SyntaxError) return json({ error: "Invalid request body" }, 400);
  return json({ error: "Developer tools are unavailable. Check Firebase Admin configuration and connectivity." }, 503);
}
export async function bodyText(request: Request, limit = 64_000) {
  const reader = request.body?.getReader();
  if (!reader) fail(400, "Request body required");
  const decoder = new TextDecoder();
  let bytes = 0;
  let text = "";
  try {
    while (true) {
      const next = await reader.read();
      if (next.done) return text + decoder.decode();
      bytes += next.value.byteLength;
      if (bytes > limit) { await reader.cancel(); fail(413, "Request is too large"); }
      text += decoder.decode(next.value, { stream: true });
    }
  } finally { reader.releaseLock(); }
}
export async function body(request: Request, limit?: number): Promise<unknown> {
  return JSON.parse(await bodyText(request, limit));
}
export const hash = (input: string) => createHash("sha256").update(input).digest("hex");
export function matchesHash(value: string, stored: string) {
  const expected = Buffer.from(stored, "hex");
  const actual = Buffer.from(hash(value), "hex");
  return expected.length === actual.length && timingSafeEqual(expected, actual);
}
export const randomId = () => randomBytes(18).toString("base64url");
export function bearer(request: Request) {
  return request.headers.get("authorization")?.match(/^Bearer ([\w.-]{1,8192})$/i)?.[1];
}
export function ownerRef(db: Firestore, uid: string) { return db.collection("logitDeveloper").doc(uid); }
export async function signedIn(request: Request) {
  const token = bearer(request);
  if (!token) fail(401, "Sign in to continue");
  const { auth, db } = firebaseAdmin();
  const identity = await auth.verifyIdToken(token, true).catch(() => fail(401, "Sign in again to continue"));
  return {
    db, uid: identity.uid,
    account: { email: identity.email ?? null, name: typeof identity.name === "string" ? identity.name : null,
      emailVerified: identity.email_verified === true },
  };
}
export async function requireEnabled(db: Firestore, uid: string) {
  const config = await ownerRef(db, uid).get();
  if (!config.get("enabled")) fail(403, "Turn on Developer tools in Settings");
  return config;
}
export async function ownActivities(db: Firestore, uid: string, ids: string[]) {
  const docs = await db.getAll(...ids.map(activity => db.collection("habits").doc(activity)));
  return docs.map(doc => {
    if (doc.get("userId") !== uid) fail(404, "An activity is unavailable");
    return { id: doc.id, ...(doc.data() as Activity) };
  });
}

export type ConnectionKind = "api" | "mcp";
export type Connection = ConnectionDetails & {
  uid: string; kind: ConnectionKind; secretHash: string; createdAt: number;
  revokedAt?: number; expiresAt?: number; resource?: string;
};
export type Grant = { id: string; uid: string; kind: ConnectionKind; resource?: string; expiresAt?: number; scopes: ConnectionDetails["scopes"] };
export const requestLimit = 120;
export const connections = (db: Firestore) => db.collection("logitConnections");
export function newSecret(kind: ConnectionKind, id: string) {
  return `logit_${kind}.${id}.${randomBytes(32).toString("base64url")}`;
}
export function publicConnection(key: DocumentData, id: string) {
  return {
    id, name: key.name as string, activities: key.activities as string[], scopes: key.scopes as ConnectionDetails["scopes"],
    kind: key.kind as ConnectionKind, createdAt: key.createdAt as number, revokedAt: (key.revokedAt ?? null) as number | null,
    expiresAt: (key.expiresAt ?? null) as number | null,
    requests: (key.requests ?? 0) as number, errors: (key.errors ?? 0) as number,
    limited: (key.limited ?? 0) as number, lastUse: (key.lastUse ?? null) as number | null,
    windowRequests: key.window === Math.floor(Date.now() / 3_600_000) ? key.windowRequests as number : 0,
    limit: requestLimit,
  };
}
export async function authenticate(db: Firestore, secret: string | undefined, kind: ConnectionKind, resource?: string): Promise<Grant> {
  const parts = secret?.match(/^logit_(api|mcp)\.([\w-]{24})\.[\w-]{43}$/);
  if (!parts || parts[1] !== kind) fail(401, "Invalid connection token");
  const doc = await connections(db).doc(parts[2]).get();
  const key = doc.data() as Connection | undefined;
  if (!key || key.kind !== kind || key.revokedAt || (key.expiresAt && Date.now() >= key.expiresAt)
    || key.resource !== resource || !matchesHash(secret!, key.secretHash)) fail(401, "Connection expired or revoked");
  return { id: doc.id, uid: key.uid, kind, resource, expiresAt: key.expiresAt, scopes: key.scopes };
}

type Operation =
  | { type: "increment"; batch: Batch; retry: string }
  | { type: "list" }
  | { type: "stats"; id: string }
  | { type: "invalid"; error: ApiError };

export async function useConnection(db: Firestore, grant: Grant, operation: Operation, now = new Date()) {
  const ref = connections(db).doc(grant.id);
  const settings = ownerRef(db, grant.uid);
  const time = now.getTime();
  const eventId = randomId();
  const retry = operation.type === "increment" ? ref.collection("requests").doc(hash(operation.retry)) : null;
  const fingerprint = operation.type === "increment" ? hash(JSON.stringify(operation.batch)) : null;
  const result = await db.runTransaction(async transaction => {
    const [keyDoc, config] = await transaction.getAll(ref, settings);
    const key = keyDoc.data() as Connection | undefined;
    if (!key || key.uid !== grant.uid || key.revokedAt || key.kind !== grant.kind || key.resource !== grant.resource
      || (key.expiresAt && time >= key.expiresAt)) fail(401, "Connection expired or revoked");
    if (!config.get("enabled")) fail(403, "Developer tools are off");
    const receipt = retry ? await transaction.get(retry) : null;
    const window = Math.floor(time / 3_600_000);
    const used = keyDoc.get("window") === window ? Number(keyDoc.get("windowRequests") ?? 0) : 0;
    if (receipt?.exists && receipt.get("fingerprint") === fingerprint) {
      transaction.update(ref, { requests: FieldValue.increment(1), lastUse: time });
      return { data: receipt.get("result") as unknown };
    }
    if (used >= requestLimit) {
      transaction.update(ref, { requests: FieldValue.increment(1), limited: FieldValue.increment(1), errors: FieldValue.increment(1), lastUse: time });
      return { error: new ApiError(429, "Hourly request limit reached") };
    }
    const usage = { requests: FieldValue.increment(1), lastUse: time, window, windowRequests: used + 1 };
    function reject(status: number, message: string) {
      transaction.update(ref, { ...usage, errors: FieldValue.increment(1) });
      return { error: new ApiError(status, message) };
    }
    if (operation.type === "invalid") return reject(operation.error.status, operation.error.message);
    if (receipt?.exists) return reject(409, "Idempotency key already used with a different batch");
    const permission = operation.type === "increment" ? "write" : "read";
    if (!key.scopes.includes(permission)) return reject(403, `Missing ${permission} permission`);
    const ids = operation.type === "increment" ? [...new Set(operation.batch.entries.map(item => item.activityId))]
      : operation.type === "stats" ? [id.parse(operation.id)] : key.activities;
    if (ids.some(id => !key.activities.includes(id))) return reject(403, "Activity is outside this connection’s permissions");
    const docs = await transaction.getAll(...ids.map(id => db.collection("habits").doc(id)));
    const activities = new Map(docs.filter(doc => doc.get("userId") === grant.uid).map(doc => [doc.id, doc.data() as Activity]));
    const timeZone = config.get("timeZone") as string | undefined;
    if (operation.type === "list") {
      transaction.update(ref, usage);
      return { data: { activities: [...activities].map(([id, activity]) => ({ id, name: activity.name })) } };
    }
    if (activities.size !== ids.length) return reject(404, "Activity is unavailable");
    if (!timeZone) return reject(409, "Open Developer tools to set your account timezone");
    if (operation.type === "stats") {
      transaction.update(ref, usage);
      return { data: activityStats(activities.get(operation.id)!, dayKey(now, timeZone)) };
    }
    const updates = increments(operation.batch, activities, timeZone, now);
    const entries = updates.map(({ id, day, delta, count }) => ({ activityId: id, day, delta, count }));
    const data = { entries };
    for (const update of updates) transaction.update(db.collection("habits").doc(update.id), update.patch);
    transaction.create(retry!, { fingerprint, result: data, createdAt: time });
    transaction.create(settings.collection("events").doc(eventId), { connectionId: grant.id, via: key.kind, entries, createdAt: time });
    transaction.update(ref, usage);
    return { data };
  });
  if (result.error) throw result.error;
  return result.data;
}

export function siteOrigin(request: Request) {
  const configured = process.env.LOGIT_PUBLIC_ORIGIN;
  if (configured) {
    const url = new URL(configured);
    const local = process.env.NODE_ENV !== "production" && url.protocol === "http:" && ["127.0.0.1", "localhost"].includes(url.hostname);
    if ((!local && url.protocol !== "https:") || url.origin !== configured) fail(503, "Set LOGIT_PUBLIC_ORIGIN to the public HTTPS origin");
    return url.origin;
  }
  const url = new URL(request.url);
  if (process.env.NODE_ENV === "production") fail(503, "Set LOGIT_PUBLIC_ORIGIN for MCP");
  return url.origin;
}
