import { FieldValue, type Firestore } from "firebase-admin/firestore";
import { z } from "zod";
import { achievementProgress, achievementSchema, id, keySchema, zone, type Achievement } from "./schema";
import { embedSchema } from "./embeds";
import { activeLeases, embeds, type SavedEmbed } from "./embed-server";
import { connections, fail, hash, newSecret, ownActivities, ownerRef, publicConnection, randomId, requireEnabled } from "./server";

export async function settings(db: Firestore, uid: string) {
  const doc = await ownerRef(db, uid).get();
  return { enabled: doc.get("enabled") === true, timeZone: doc.get("timeZone") ?? null };
}
const settingsSchema = z.object({
  enabled: z.boolean().optional(), detectedZone: zone.optional(), confirmChange: z.boolean().optional(),
}).strict();

export async function changeSettings(db: Firestore, uid: string, input: unknown) {
  const { enabled, detectedZone, confirmChange } = settingsSchema.parse(input);
  const ref = ownerRef(db, uid);
  return db.runTransaction(async transaction => {
    const doc = await transaction.get(ref);
    const wasEnabled = doc.get("enabled") === true;
    const savedZone = doc.get("timeZone") as string | undefined;
    const timeZone = (detectedZone && (!savedZone || confirmChange) ? detectedZone : savedZone) ?? null;
    const current = { enabled: enabled ?? wasEnabled, timeZone };
    if (current.enabled !== wasEnabled || timeZone !== (savedZone ?? null)) transaction.set(ref, current, { merge: true });
    return current;
  });
}

export async function overview(db: Firestore, uid: string) {
  const config = await requireEnabled(db, uid);
  const [all, grants, charts, achievements] = await Promise.all([
    db.collection("habits").where("userId", "==", uid).get(),
    connections(db).where("uid", "==", uid).get(),
    embeds(db).where("uid", "==", uid).get(),
    config.ref.collection("achievements").get(),
  ]);
  const data = new Map(all.docs.map(doc => [doc.id, { id: doc.id, ...doc.data(), name: doc.get("name") as string }]));
  return {
    timeZone: config.get("timeZone") as string | null,
    activities: [...data.values()].map(({ id, name }) => ({ id, name })),
    connections: grants.docs.map(doc => publicConnection(doc.data(), doc.id)).sort((a, b) => b.createdAt - a.createdAt),
    embeds: charts.docs.map(doc => {
      const { leases, uid: _uid, ...data } = doc.data() as SavedEmbed;
      return { ...data, id: doc.id, live: activeLeases(leases).length };
    }),
    achievements: achievements.docs.map(doc => {
      const item = doc.data() as Achievement;
      const activity = data.get(item.activityId);
      return { ...item, id: doc.id, status: activity ? achievementProgress(activity, item) : null };
    }),
  };
}

export async function changeConnection(db: Firestore, uid: string, input: unknown) {
  await requireEnabled(db, uid);
  const mutation = z.discriminatedUnion("op", [
    z.object({ op: z.literal("revoke"), id }).strict(),
    z.object({ op: z.literal("create"), connection: keySchema }).strict(),
  ]).parse(input);
  if (mutation.op === "revoke") {
    const ref = connections(db).doc(mutation.id);
    await db.runTransaction(async transaction => {
      const doc = await transaction.get(ref);
      if (doc.get("uid") !== uid) fail(404, "Connection is unavailable");
      if (!doc.get("revokedAt")) transaction.update(ref, { revokedAt: Date.now() });
    });
    return { revoked: true };
  }
  const { connection } = mutation;
  await ownActivities(db, uid, connection.activities);
  const keyId = randomId();
  const secret = newSecret("api", keyId);
  await connections(db).doc(keyId).create({ ...connection, uid, kind: "api", secretHash: hash(secret), createdAt: Date.now() });
  return { id: keyId, secret };
}

export async function changeEmbed(db: Firestore, uid: string, input: unknown) {
  const profile = await requireEnabled(db, uid);
  const mutation = z.discriminatedUnion("op", [
    z.object({ op: z.literal("revoke"), id }).strict(),
    z.object({ op: z.literal("save"), id: id.optional(), config: embedSchema }).strict(),
    z.object({ op: z.literal("preview"), config: embedSchema }).strict(),
  ]).parse(input);
  if (mutation.op !== "revoke") {
    const activities = await ownActivities(db, uid, mutation.config.activities.map(activity => activity.id));
    const achievementId = mutation.config.achievementId;
    const achievement = achievementId ? (await profile.ref.collection("achievements").doc(achievementId).get()).data() as Achievement | undefined : undefined;
    if (achievementId && achievement?.activityId !== mutation.config.activities[0].id) fail(400, "Choose an achievement for the selected activity");
    if (mutation.op === "preview") return { activities, achievement };
  }
  const chartId = mutation.id ?? randomId();
  const ref = embeds(db).doc(chartId);
  await db.runTransaction(async transaction => {
    const doc = await transaction.get(ref);
    if (mutation.id && (doc.get("uid") !== uid || doc.get("revokedAt"))) fail(404, "Embed is unavailable");
    if (mutation.op === "revoke") transaction.update(ref, { revokedAt: Date.now() });
    else if (mutation.id) {
      transaction.update(ref, { ...mutation.config, achievementId: mutation.config.achievementId ?? FieldValue.delete() });
    } else transaction.create(ref, { ...mutation.config, uid, createdAt: Date.now() });
  });
  return { id: chartId };
}

export async function changeAchievement(db: Firestore, uid: string, input: unknown) {
  const owner = await requireEnabled(db, uid);
  const mutation = z.discriminatedUnion("op", [
    z.object({ op: z.literal("delete"), id }).strict(),
    z.object({ op: z.literal("save"), id: id.optional(), achievement: achievementSchema }).strict(),
  ]).parse(input);
  const ref = owner.ref.collection("achievements").doc(mutation.id ?? randomId());
  if (mutation.op === "delete") await ref.delete();
  else {
    await ownActivities(db, uid, [mutation.achievement.activityId]);
    if (mutation.id) {
      await db.runTransaction(async transaction => {
        if (!(await transaction.get(ref)).exists) fail(404, "This achievement was deleted. Cancel the edit to start a new one.");
        transaction.update(ref, mutation.achievement);
      });
    } else await ref.create(mutation.achievement);
  }
  return { id: ref.id };
}
