import { Timestamp, type DocumentData, type Firestore } from "firebase-admin/firestore";
import { planHistory, historyRow, type Backup, type DeletedMode, type HistoryRow } from "./backup";
import { embeds } from "./embed-server";
import { connections, fail, hash, ownerRef, publicConnection } from "./server";

function serializeActivity(data: DocumentData) {
  const { userId: _owner, createdAt, ...values } = data;
  return { ...values, ...(createdAt instanceof Timestamp ? { createdAt: createdAt.toDate().toISOString() } : {}) };
}

export async function exportAccount(db: Firestore, uid: string): Promise<Backup> {
  const owner = ownerRef(db, uid);
  const [live, archived, profile, achievements, events, savedEmbeds, grants, reminders] = await Promise.all([
    db.collection("habits").where("userId", "==", uid).get(),
    db.collection("logitArchivedHabits").where("userId", "==", uid).get(),
    owner.get(), owner.collection("achievements").get(), owner.collection("events").get(),
    embeds(db).where("uid", "==", uid).get(), connections(db).where("uid", "==", uid).get(),
    db.collection("logitWebReminders").where("uid", "==", uid).get(),
  ]);
  return {
    format: "logit.backup.v1", exportedAt: new Date().toISOString(),
    history: [
      ...live.docs.map(doc => ({ id: doc.id, activity: serializeActivity(doc.data()) } as HistoryRow)),
      ...archived.docs.map(doc => ({ id: doc.id, deletedAt: doc.get("deletedAt").toDate().toISOString(),
        activity: serializeActivity(doc.get("activity")) } as HistoryRow)),
    ],
    achievements: achievements.docs.map(doc => ({ id: doc.id, ...doc.data() } as Backup["achievements"][number])),
    settings: profile.exists ? { timeZone: profile.get("timeZone") ?? null, developerTools: profile.get("enabled") === true } : {},
    auditEvents: events.docs.map(doc => ({ id: doc.id, ...doc.data() })),
    embeds: savedEmbeds.docs.map(doc => {
      const { uid: _uid, leases: _leases, ...config } = doc.data();
      return { ...config, id: doc.id };
    }),
    connections: grants.docs.map(doc => publicConnection(doc.data(), doc.id)),
    reminders: reminders.docs.map(doc => ({ timeZone: doc.get("timeZone") ?? null,
      lastEvening: doc.get("lastEvening") ?? null, lastMissed: doc.get("lastMissed") ?? null })),
  };
}

export async function importAccount(db: Firestore, uid: string, backup: Backup, mode: DeletedMode, apply: boolean, expected?: string) {
  return db.runTransaction(async transaction => {
    const owner = ownerRef(db, uid);
    const historyIds = [...new Set(backup.history.map(row => row.id))];
    const achievementIds = [...new Set(backup.achievements.map(row => row.id))];
    const live = db.collection("habits");
    const archive = db.collection("logitArchivedHabits");
    const [profile, ...snapshots] = await transaction.getAll(owner,
      ...historyIds.flatMap(id => [live.doc(id), archive.doc(id)]),
      ...achievementIds.map(id => owner.collection("achievements").doc(id)));
    const occupied = new Map<string, { deleted: boolean; row?: HistoryRow }>();
    for (const doc of snapshots.slice(0, historyIds.length * 2)) {
      if (!doc.exists) continue;
      const deleted = doc.ref.parent.id === archive.id;
      const own = doc.get("userId") === uid;
      const row = own ? historyRow.safeParse({ id: doc.id, activity: serializeActivity(deleted ? doc.get("activity") : doc.data()!) }) : null;
      occupied.set(doc.id, { deleted, row: row?.success ? row.data : undefined });
    }
    const history = planHistory(backup, occupied, mode);
    const activitiesInImport = new Set(history.filter(item => item.status.startsWith("will import")).map(item => item.id));
    const achievementActivityIds = [...new Set(backup.achievements.map(item => item.activityId))];
    const activityDocs = achievementActivityIds.length
      ? await transaction.getAll(...achievementActivityIds.flatMap(id => [live.doc(id), archive.doc(id)])) : [];
    const ownedActivities = new Set(activityDocs.filter(doc => doc.get("userId") === uid).map(doc => doc.id));
    const existingAchievements = new Set(snapshots.slice(historyIds.length * 2).filter(doc => doc.exists).map(doc => doc.id));
    const seen = new Set<string>();
    const achievements = backup.achievements.map(item => {
      const status = seen.has(item.id) ? "duplicate in file"
        : existingAchievements.has(item.id) ? "already present or conflict"
          : !ownedActivities.has(item.activityId) && !activitiesInImport.has(item.activityId) ? "activity unavailable"
            : "will import";
      seen.add(item.id);
      return { id: item.id, name: item.name, status };
    });
    const revision = hash(JSON.stringify([uid, backup.history, backup.achievements, mode, history, achievements]));
    if (apply) {
      if (revision !== expected) fail(409, "The import changed. Preview it again before applying.");
      // No overwrite, cross-account ID disclosure, or reactivation of existing archives.
      if (!profile.get("enabled")) fail(403, "Developer tools are off");
      for (const [i, row] of backup.history.entries()) {
        const status = history[i].status;
        if (!status.startsWith("will import")) continue;
        const { createdAt, ...values } = row.activity;
        const activity = { ...values, userId: uid, ...(createdAt ? { createdAt: Timestamp.fromDate(new Date(createdAt)) } : {}) };
        if (status === "will import to archive") transaction.create(archive.doc(row.id), {
          userId: uid, deletedAt: Timestamp.fromDate(new Date(row.deletedAt!)), activity,
        });
        else transaction.create(live.doc(row.id), activity);
      }
      for (const [i, item] of backup.achievements.entries()) {
        if (achievements[i].status !== "will import") continue;
        const { id, ...achievement } = item;
        transaction.create(owner.collection("achievements").doc(id), achievement);
      }
    }
    return { history, achievements, applied: apply, revision };
  });
}
