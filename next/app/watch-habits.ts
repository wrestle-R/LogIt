import { collection, onSnapshot, query, where } from "firebase/firestore";
import { db } from "@/lib/firebase-db";
import type { Habit } from "./dashboard-shared";

export function watchHabits(
  uid: string,
  setHabits: React.Dispatch<React.SetStateAction<Habit[]>>,
  setLoaded: (loaded: boolean) => void,
  setSnapshotStatus: (status: string) => void,
  setSyncError: (message: string) => void,
) {
  return onSnapshot(
    query(collection(db, "habits"), where("userId", "==", uid)),
    { includeMetadataChanges: true },
    (snapshot) => {
      setSnapshotStatus(snapshot.metadata.fromCache ? "Showing saved data · waiting for server" :
        snapshot.metadata.hasPendingWrites ? "Syncing…" : "Last server sync · " + new Date().toLocaleTimeString());
      setHabits((prev) => {
        if (prev.length === 0) {
          return snapshot.docs
            .map((d) => ({ ...d.data(), id: d.id }) as Habit)
            .sort((a, b) => (a.order || 0) - (b.order || 0));
        }
        const changes = snapshot.docChanges();
        if (changes.length === 0 && snapshot.docs.length === prev.length) {
          return prev;
        }
        const changedIds = new Set<string>();
        for (const c of changes) {
          if (c.type === "added" || c.type === "modified") changedIds.add(c.doc.id);
        }
        const prevById = new Map(prev.map((h) => [h.id, h]));
        const next = snapshot.docs
          .map((d) => {
            if (!changedIds.has(d.id)) {
              const existing = prevById.get(d.id);
              if (existing) return existing;
            }
            return { ...d.data(), id: d.id } as Habit;
          })
          .sort((a, b) => (a.order || 0) - (b.order || 0));
        if (next.length === prev.length && next.every((h, i) => h === prev[i])) {
          return prev;
        }
        return next;
      });
      setLoaded(true);
      setSyncError("");
    },
    (error) => {
      setLoaded(true);
      setSyncError(error.message);
    },
  );
}
