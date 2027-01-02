"use client";

import { useEffect, useState } from "react";
import { archiveProblem, changeArchive, readArchive, type ArchiveEntry } from "@/lib/activity-archive";
import { auth } from "@/lib/firebase-auth";
import { db } from "@/lib/firebase-db";
import { Button } from "./ui/button";

export function ActivityArchive({ uid }: { uid: string }) {
  const [entries, setEntries] = useState<ArchiveEntry[]>([]);
  const [purge, setPurge] = useState<string>();
  const [revision, refresh] = useState(0);
  const [pending, setPending] = useState(true);
  const [error, setError] = useState("");
  const [message, setMessage] = useState("");
  useEffect(() => {
    let active = true;
    setPending(true);
    setError("");
    setPurge(undefined);
    void readArchive({ db, uid, current: () => auth.currentUser?.uid })
      .then(rows => { if (active) setEntries(rows); })
      .catch(e => { if (active) setError(archiveProblem(e)); })
      .finally(() => { if (active) setPending(false); });
    return () => { active = false; };
  }, [uid, revision]);

  async function change(entry: ArchiveEntry, action: "restore" | "purge") {
    if (pending || (action === "purge" && purge !== entry.id)) return;
    setPending(true);
    setMessage("");
    setPurge(undefined);
    try {
      await changeArchive({ db, uid, current: () => auth.currentUser?.uid }, entry, action);
      setMessage(action === "restore" ? "Activity restored." : "Activity permanently deleted.");
      refresh(v => v + 1);
    } catch (e) {
      setError(archiveProblem(e));
      setPending(false);
    }
  }

  return <section className="grid gap-3 max-h-[55dvh] overflow-auto" aria-label="Archived activities">
    <p className="text-sm text-muted-foreground">Restore saved history here. Set up phone automations again after restoring.</p>
    {pending && <p role="status">Checking archive…</p>}
    {message && <p role="status">{message}</p>}
    {error ? <><p role="alert">{error}</p><Button variant="outline" onClick={() => refresh(v => v + 1)}>Refresh</Button></> :
      !pending && !entries.length ? <p>No archived activities.</p> :
      entries.map(row => <article key={row.id} className="grid gap-2 border-t pt-3">
        <strong className="break-all">{row.name}</strong>
        <time className="text-sm text-muted-foreground">{row.deletedAt.toDate().toLocaleString()}</time>
        {purge === row.id ? <>
          <p>Erase this activity and its archived log history forever? This cannot be undone.</p>
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" onClick={() => setPurge(undefined)}>Cancel</Button>
            <Button variant="destructive" disabled={pending} onClick={() => void change(row, "purge")}>Delete forever</Button>
          </div>
        </> : <div className="flex flex-wrap gap-2">
          <Button disabled={pending} onClick={() => void change(row, "restore")}>Restore</Button>
          <Button variant="ghost" className="text-destructive" disabled={pending} onClick={() => setPurge(row.id)}>Delete permanently</Button>
        </div>}
      </article>)}
  </section>;
}
