import { FieldPath, FieldValue, type DocumentSnapshot, type Firestore } from "firebase-admin/firestore";
import { dayKey } from "../model.mjs";
import { nextDayBoundary, publicProjection, renderSvg, type EmbedConfig, type Projection } from "./embeds";
import { fail, hash, ownerRef, randomId } from "./server";
import type { Achievement, Activity } from "./schema";

export const embeds = (db: Firestore) => db.collection("logitEmbeds");
export type SavedEmbed = EmbedConfig & {
  uid: string; revokedAt?: number; createdAt: number; lastUse?: number; leases?: Lease[];
  usage?: Partial<Record<"iframe" | "svg" | "json" | "streams" | "streamErrors" | "streamLimited", number>>;
};
const streamDuration = 240_000;
const streamLimit = 20;
type Lease = { id: string; expiresAt: number };
export function activeLeases(value: unknown, now = Date.now()): Lease[] {
  return Array.isArray(value) ? value.filter(item => item.expiresAt > now) : [];
}

async function readPublic(db: Firestore, id: string) {
  const doc = await embeds(db).doc(id).get();
  const config = doc.data() as SavedEmbed | undefined;
  if (!config || config.revokedAt) fail(404, "Embed is unavailable");
  const owner = ownerRef(db, config.uid);
  const [profile, ...related] = await db.getAll(owner,
    ...(config.achievementId ? [owner.collection("achievements").doc(config.achievementId)] : []),
    ...config.activities.map(activity => db.collection("habits").doc(activity.id)),
  );
  if (!profile.get("enabled")) fail(404, "Embed is unavailable");
  const achievement = config.achievementId ? related.shift() : undefined;
  const docs = related;
  const activities = new Map(docs.filter(doc => doc.get("userId") === config.uid).map(doc => [doc.id, doc.data() as Activity]));
  const projection = publicProjection(config, activities, dayKey(new Date(), profile.get("timeZone") ?? "UTC"),
    achievement?.data() as Achievement | undefined);
  return { doc, config, projection };
}

export async function fetchProjection(db: Firestore, id: string, format: string) {
  const { doc, projection } = await readPublic(db, id);
  await doc.ref.update({ [`usage.${format}`]: FieldValue.increment(1), lastUse: Date.now() });
  return projection;
}

const streamHeaders = {
  "Content-Type": "text/event-stream; charset=utf-8", "Cache-Control": "no-store, no-transform",
  "X-Accel-Buffering": "no", "Access-Control-Allow-Origin": "*",
};
const revokedEvent = "event: revoked\ndata: {}\n\n";

export async function liveProjection(db: Firestore, id: string, request: Request, svg: boolean) {
  const ref = embeds(db).doc(id);
  const lease = { id: randomId(), expiresAt: Date.now() + streamDuration };
  const initial = await db.runTransaction(async transaction => {
    const doc = await transaction.get(ref);
    const config = doc.data() as SavedEmbed | undefined;
    if (!config || config.revokedAt) return null;
    const profile = await transaction.get(ownerRef(db, config.uid));
    if (!profile.get("enabled")) return null;
    const leases = activeLeases(doc.get("leases"));
    if (leases.length >= streamLimit) {
      transaction.update(ref, { "usage.streamLimited": FieldValue.increment(1) });
      return false;
    }
    transaction.update(ref, { leases: [...leases, lease], "usage.streams": FieldValue.increment(1), lastUse: Date.now() });
    return config;
  });
  if (initial === null) return svg
    ? new Response(revokedEvent, { headers: streamHeaders })
    : new Response(null, { status: 204 });
  if (initial === false) fail(429, "Live connection limit reached");

  const encoder = new TextEncoder();
  const owner = ownerRef(db, initial.uid);
  const permanent: (() => void)[] = [];
  let selected: (() => void)[] = [];
  let timer: ReturnType<typeof setTimeout>;
  let lifetime: ReturnType<typeof setTimeout>;
  let stopped = false;
  let last = request.headers.get("last-event-id") ?? new URL(request.url).searchParams.get("since");
  let cleanup = () => {};
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      let config: SavedEmbed;
      let profile: DocumentSnapshot | undefined;
      let subscribed = "";
      let visibleConfig = "";
      let snapshots: DocumentSnapshot[] | undefined;
      let achievement: DocumentSnapshot | undefined;
      const send = (value: string) => {
        if (stopped) return;
        if ((controller.desiredSize ?? 0) <= 0) { close("slow client"); return; }
        controller.enqueue(encoder.encode(value));
      };
      function close(reason?: string) {
        if (stopped) return;
        stopped = true;
        clearTimeout(timer);
        clearTimeout(lifetime);
        permanent.forEach(unsubscribe => unsubscribe());
        selected.forEach(unsubscribe => unsubscribe());
        request.signal.removeEventListener("abort", cleanup);
        try { controller.close(); } catch { /* already cancelled */ }
        void ref.update({
          leases: FieldValue.arrayRemove(lease),
          ...(reason ? { "usage.streamErrors": FieldValue.increment(1) } : {}),
        }).catch(() => { /* Expired leases are ignored on the next read. */ });
      }
      function revoked() {
        if (!stopped) send(revokedEvent);
        close();
      }
      function emit() {
        if (stopped || !profile || !config || !snapshots ||
          (config.achievementId && !achievement)) return;
        const timeZone = profile.get("timeZone") ?? "UTC";
        const now = Date.now();
        const activities = new Map(snapshots.filter(doc => doc.get("userId") === config.uid)
          .map(doc => [doc.id, doc.data() as Activity]));
        const state = publicProjection(config, activities, dayKey(new Date(now), timeZone), achievement?.data() as Achievement | undefined);
        const data = svg ? JSON.stringify(renderSvg(state)) : JSON.stringify(state);
        const fingerprint = hash(data);
        if (last !== fingerprint) {
          last = fingerprint;
          send(`id: ${fingerprint}\nevent: change\ndata: ${data}\n\n`);
        }
        if (stopped) return;
        clearTimeout(timer);
        // A single timer at the account's date boundary. No network read is needed.
        timer = setTimeout(emit, nextDayBoundary(now, timeZone) - now);
      }
      const failed = () => close("listener failed");
      cleanup = () => close();
      request.signal.addEventListener("abort", cleanup, { once: true });
      if (request.signal.aborted) { cleanup(); return; }
      lifetime = setTimeout(cleanup, streamDuration - 500);
      send(": LogIt live stream\n\n");
      permanent.push(owner.onSnapshot(doc => {
        if (!doc.get("enabled")) { revoked(); return; }
        if (profile && profile.get("timeZone") === doc.get("timeZone")) return;
        profile = doc;
        emit();
      }, failed));
      permanent.push(ref.onSnapshot(doc => {
        const next = doc.data() as SavedEmbed | undefined;
        if (!next || next.revokedAt || next.uid !== initial.uid) { revoked(); return; }
        // Usage writes update this document too. Only changes to the selection
        // require new listeners. The public fingerprint filters all other writes.
        const signature = JSON.stringify([next.title, next.template, next.activities, next.field, next.footer, next.achievementId, next.theme]);
        if (signature === visibleConfig) return;
        visibleConfig = signature;
        config = next;
        const nextSelection = JSON.stringify([config.activities.map(item => item.id), config.achievementId]);
        if (subscribed === nextSelection) { emit(); return; }
        subscribed = nextSelection;
        selected.forEach(unsubscribe => unsubscribe());
        snapshots = undefined;
        achievement = undefined;
        selected = [db.collection("habits").where(FieldPath.documentId(), "in", config.activities.map(item => item.id))
          .onSnapshot(snapshot => {
            if (subscribed !== nextSelection) return;
            snapshots = snapshot.docs;
            emit();
          }, failed)];
        if (config.achievementId) selected.push(owner.collection("achievements").doc(config.achievementId).onSnapshot(doc => {
          if (subscribed !== nextSelection) return;
          achievement = doc;
          emit();
        }, failed));
      }, failed));
    },
    cancel() { cleanup(); },
  }, { highWaterMark: 4 });
  return new Response(stream, { headers: streamHeaders });
}

export function iframe(projection: Projection, id: string) {
  const nonce = randomId();
  const uri = "data:image/svg+xml," + encodeURIComponent(renderSvg(projection)).replaceAll("'", "%27");
  const fingerprint = hash(JSON.stringify(renderSvg(projection)));
  return new Response(`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>LogIt embed</title>
    <style nonce="${nonce}">html,body{margin:0;background:transparent;color-scheme:light dark}img{display:block;width:100%;height:auto}img[hidden]{display:none}p{margin:0;padding:12px;background:Canvas;color:CanvasText;font:14px system-ui,sans-serif}</style>
    <img alt="LogIt activity chart" src="${uri}"><p hidden>Embed is unavailable.</p>
    <script nonce="${nonce}">
    const chart = document.querySelector("img");
    const status = document.querySelector("p");
    let last = "${fingerprint}";
    let delay = 3000;
    function connect() {
      const stream = new EventSource("/embed/${id}/live?format=svg&since=" + encodeURIComponent(last));
      stream.addEventListener("open", () => {
        delay = 3000;
        status.hidden = true;
      });
      stream.addEventListener("change", event => {
        last = event.lastEventId;
        chart.src = "data:image/svg+xml," + encodeURIComponent(JSON.parse(event.data));
      });
      stream.addEventListener("revoked", () => {
        stream.close();
        chart.hidden = true;
        status.textContent = "Embed is unavailable.";
        status.hidden = false;
      });
      stream.addEventListener("error", () => {
        status.textContent = "Reconnecting live updates…";
        status.hidden = false;
        if (stream.readyState !== EventSource.CLOSED) return;
        setTimeout(connect, delay);
        delay = Math.min(delay * 2, 60000);
      });
    }
    connect();
    </script></html>`, { headers: {
    "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store",
    "Content-Security-Policy": `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'nonce-${nonce}'; img-src data:; connect-src 'self'; frame-ancestors *; base-uri 'none'`,
    "Referrer-Policy": "no-referrer",
  } });
}
