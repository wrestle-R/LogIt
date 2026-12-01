import { createHash, randomBytes } from "node:crypto";
import { z } from "zod";
import type { Firestore } from "firebase-admin/firestore";
import { activityIds, title } from "./schema";
import { connections, fail, hash, matchesHash, newSecret, ownerRef, randomId, requireEnabled, siteOrigin } from "./server";

export const scopeNames = ["activities:read", "counts:write"] as const;
const scope = z.enum(scopeNames);
export type OAuthScope = z.infer<typeof scope>;
const requester = z.string().regex(/^[a-f0-9]{64}$/);
const redirect = z.url().max(2048).refine(value => {
  const url = new URL(value);
  return !url.hash && !url.username && !url.password
    && (url.protocol === "https:" || (url.protocol === "http:" && ["127.0.0.1", "[::1]"].includes(url.hostname)));
}, "Use an HTTPS redirect or an HTTP loopback IP");
const registration = z.object({
  client_name: title.default("MCP client"),
  redirect_uris: z.array(redirect).min(1).max(8),
  token_endpoint_auth_method: z.literal("none").default("none"),
  grant_types: z.tuple([z.literal("authorization_code")]).default(["authorization_code"]),
  response_types: z.tuple([z.literal("code")]).default(["code"]),
});

export async function register(db: Firestore, input: unknown) {
  const metadata = registration.parse(input);
  const id = hash(JSON.stringify(metadata));
  const ref = db.collection("logitOAuthClients").doc(id);
  await db.runTransaction(async transaction => {
    if ((await transaction.get(ref)).exists) return;
    const bucket = db.collection("logitOAuthRegistrationWindows").doc(String(Math.floor(Date.now() / 3_600_000)));
    const counter = await transaction.get(bucket);
    const count = counter.get("registrations") ?? 0;
    if (count >= 300) fail(429, "Registration limit reached");
    transaction.create(ref, metadata);
    transaction.set(bucket, { registrations: count + 1 });
  });
  return { client_id: id, ...metadata };
}

const authorization = z.object({
  client_id: requester, redirect_uri: redirect, response_type: z.literal("code"),
  code_challenge_method: z.literal("S256"), code_challenge: z.string().regex(/^[\w-]{43}$/),
  state: z.string().max(1024).optional(), scope: z.string().max(150).default("activities:read"),
  resource: z.string().max(2048).optional(),
});
export function resourceUrl(request: Request) { return siteOrigin(request) + "/api/mcp"; }
export async function authorizationRequest(db: Firestore, request: Request, data: unknown) {
  const auth = authorization.parse(data);
  const resource = resourceUrl(request);
  if (auth.resource && auth.resource !== resource) fail(400, "Unknown resource");
  const requestedScopes = [...new Set(scope.array().min(1).parse(auth.scope.trim().split(/\s+/)))];
  const client = (await db.collection("logitOAuthClients").doc(auth.client_id).get()).data();
  if (!client?.redirect_uris.includes(auth.redirect_uri)) fail(400, "Redirect is not registered for this client");
  return { auth, resource, requestedScopes, name: client.client_name as string };
}

export async function consent(db: Firestore, uid: string, request: Request, data: unknown) {
  const input = z.object({
    authorization: authorization, decision: z.enum(["allow", "deny"]),
    activities: activityIds.optional(), scopes: scope.array().min(1).max(2).optional(),
  }).strict().parse(data);
  const { auth, name, resource, requestedScopes } = await authorizationRequest(db, request, input.authorization);
  const callback = new URL(auth.redirect_uri);
  if (auth.state !== undefined) callback.searchParams.set("state", auth.state);
  callback.searchParams.set("iss", siteOrigin(request));
  if (input.decision === "deny") {
    callback.searchParams.set("error", "access_denied");
    return { callback: callback.toString() };
  }
  if (!input.activities?.length || !input.scopes?.length || input.scopes.some(item => !requestedScopes.includes(item))) {
    fail(400, "Choose the activities and permissions to grant");
  }
  const code = randomBytes(32).toString("base64url");
  await db.runTransaction(async transaction => {
    const [profile, ...activities] = await transaction.getAll(ownerRef(db, uid),
      ...input.activities!.map(id => db.collection("habits").doc(id)));
    if (!profile.get("enabled")) fail(403, "Turn on Developer tools in Settings");
    if (activities.some(doc => doc.get("userId") !== uid)) fail(404, "An activity is unavailable");
    transaction.create(db.collection("logitOAuthCodes").doc(hash(code)), {
      uid, clientId: auth.client_id, resource, name, redirect: auth.redirect_uri, challenge: auth.code_challenge,
      activities: input.activities, scopes: [...new Set(input.scopes)], expiresAt: Date.now() + 5 * 60_000,
    });
  });
  callback.searchParams.set("code", code);
  return { callback: callback.toString() };
}

const exchangeParams = z.object({
  grant_type: z.literal("authorization_code"), client_id: requester, redirect_uri: redirect,
  code: z.string().regex(/^[\w-]{43}$/), code_verifier: z.string().regex(/^[\w.~\-]{43,128}$/),
  resource: z.string().max(2048).optional(),
});
export async function exchange(db: Firestore, request: Request, data: unknown) {
  const input = exchangeParams.parse(data);
  const resource = resourceUrl(request);
  if (input.resource && input.resource !== resource) fail(400, "Unknown resource");
  const ref = db.collection("logitOAuthCodes").doc(hash(input.code));
  const id = randomId();
  const secret = newSecret("mcp", id);
  const challenge = createHash("sha256").update(input.code_verifier).digest("base64url");
  const expiresIn = 3600;
  const result = await db.runTransaction(async transaction => {
    const doc = await transaction.get(ref);
    const code = doc.data();
    if (!code || code.expiresAt <= Date.now() || code.clientId !== input.client_id
      || code.resource !== resource || code.redirect !== input.redirect_uri
      || !matchesHash(challenge, hash(code.challenge))) fail(400, "Authorization code is invalid or expired");
    const profile = await transaction.get(ownerRef(db, code.uid));
    if (!profile.get("enabled")) fail(400, "Authorization is unavailable");
    const scopes = (code.scopes as OAuthScope[]).map(scope => scope === "activities:read" ? "read" : "write");
    const now = Date.now();
    transaction.delete(ref);
    transaction.create(connections(db).doc(id), {
      uid: code.uid, name: code.name, activities: code.activities, kind: "mcp", scopes,
      clientId: code.clientId, resource, createdAt: now, expiresAt: now + expiresIn * 1000, secretHash: hash(secret),
    });
    return { scope: code.scopes.join(" ") as string };
  });
  return { access_token: secret, token_type: "Bearer", expires_in: expiresIn, ...result };
}

export async function consentDetails(db: Firestore, uid: string, request: Request, data: unknown) {
  const details = await authorizationRequest(db, request, data);
  const profile = await requireEnabled(db, uid);
  const activities = await db.collection("habits").where("userId", "==", uid).get();
  return { name: details.name, requestedScopes: details.requestedScopes, redirectOrigin: new URL(details.auth.redirect_uri).origin,
    timeZone: profile.get("timeZone") ?? null, activities: activities.docs.map(doc => ({ id: doc.id, name: doc.get("name") as string })) };
}
