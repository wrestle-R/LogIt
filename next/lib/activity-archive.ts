import {
  collection, doc, getDocsFromServer, query, runTransaction, serverTimestamp, where,
  type Firestore, type Timestamp,
} from "firebase/firestore";

export type ArchiveEntry = { id: string; name: string; deletedAt: Timestamp };
export type ArchiveAccount = { db: Firestore; uid: string; current: () => string | undefined };

function checkAccount(account: ArchiveAccount) {
  if (account.current() !== account.uid) throw new Error("Account changed. Sign in again.");
}

export function archiveProblem(error: unknown) {
  switch ((error as { code?: string })?.code) {
    case "permission-denied": return "Access denied. Check your account or the server’s archive permissions.";
    case "unauthenticated": return "Sign in again to continue.";
    case "deadline-exceeded":
    case "unavailable": return "Can’t reach LogIt. Check your connection and retry.";
    default: return "Couldn’t confirm the change. Refresh and try again.";
  }
}

export async function noLongerActive(account: ArchiveAccount, id: string) {
  checkAccount(account);
  const result = await getDocsFromServer(query(collection(account.db, "habits"),
    where("userId", "==", account.uid)));
  checkAccount(account);
  return !result.docs.some(row => row.id === id) && !result.metadata.hasPendingWrites && !result.metadata.fromCache;
}

export async function archiveActivity(account: ArchiveAccount, id: string) {
  const { db, uid } = account;
  const live = doc(db, "habits", id);
  try {
    await runTransaction(db, async tx => {
      const row = await tx.get(live);
      checkAccount(account);
      if (!row.exists()) return;
      if (row.get("userId") !== uid) throw new Error("Account changed");
      tx.set(doc(db, "logitArchivedHabits", id), { userId: uid, deletedAt: serverTimestamp(), activity: row.data() });
      tx.delete(live);
    });
  } catch (error) {
    if ((error as {code?: string}).code !== "permission-denied" || !await noLongerActive(account, id)) throw error;
  }
}

export async function readArchive(account: ArchiveAccount): Promise<ArchiveEntry[]> {
  checkAccount(account);
  const result = await getDocsFromServer(query(collection(account.db, "logitArchivedHabits"), where("userId", "==", account.uid)));
  checkAccount(account);
  return result.docs.map(row => ({ id: row.id, name: String(row.get("activity.name") || "Activity"),
    deletedAt: row.get("deletedAt") as Timestamp })).sort((a, b) => b.deletedAt.toMillis() - a.deletedAt.toMillis());
}

export async function changeArchive(account: ArchiveAccount, entry: ArchiveEntry, action: "restore" | "purge") {
  const { db, uid } = account;
  const ref = doc(db, "logitArchivedHabits", entry.id);
  await runTransaction(db, async tx => {
    const row = await tx.get(ref);
    checkAccount(account);
    if (row.get("userId") !== uid || !entry.deletedAt.isEqual(row.get("deletedAt"))) throw new Error("Archive changed");
    if (action === "restore") tx.set(doc(db, "habits", entry.id), row.get("activity"));
    tx.delete(ref);
  });
}
