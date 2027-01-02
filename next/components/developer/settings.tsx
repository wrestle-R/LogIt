"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import type { User } from "firebase/auth";
import { ChevronRight, Settings } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { fetchOwner } from "./shared";
import "./developer.css";
import { ActivityArchive } from "../activity-archive";

export function DeveloperSettings({ user, demo, wrappedReplay }: { user: User | null; demo: boolean; wrappedReplay?: ReactNode | (() => ReactNode) }) {
  const [open, setOpen] = useState(false);
  const [archive, setArchive] = useState(false);
  const [advanced, setAdvanced] = useState(false);
  const [enabled, setEnabled] = useState<boolean | undefined>();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const saving = useRef(false);
  useEffect(() => {
    if (!open || !advanced || !user || saving.current) return;
    let active = true;
    setEnabled(undefined);
    setError("");
    void fetchOwner(user, "/api/developer/settings").then(response => response.json()).then(settings => {
      if (active) {
        setEnabled(settings.enabled);
        setError("");
      }
    }).catch(error => { if (active) setError(error.message); });
    return () => { active = false; };
  }, [open, advanced, user, attempt]);

  async function toggle() {
    if (!user) return;
    if (enabled && !window.confirm("Turn off Developer tools? Public embeds and integrations will stop until you turn it on again.")) return;
    saving.current = true;
    setPending(true);
    setError("");
    try {
      const result = await fetchOwner(user, "/api/developer/settings", { enabled: !enabled,
        detectedZone: Intl.DateTimeFormat().resolvedOptions().timeZone }).then(response => response.json());
      setEnabled(result.enabled);
    } catch (error) { setError((error as Error).message); }
    finally {
      saving.current = false;
      setPending(false);
    }
  }

  return <Dialog open={open} onOpenChange={value => { setOpen(value); setArchive(false); }}>
      <DialogTrigger asChild><Button className="dev-settings-trigger" variant="outline" size="icon" aria-label="Settings"><Settings /></Button></DialogTrigger>
      <DialogContent className="dev-settings-dialog">
        <DialogHeader><DialogTitle>Settings</DialogTitle><DialogDescription>Manage optional LogIt features.</DialogDescription></DialogHeader>
        {user && !demo && <Button variant="ghost" aria-expanded={archive} className="justify-between" onClick={() => {
          setArchive(!archive); setAdvanced(false);
        }}>Archived activities <ChevronRight className={archive ? "rotate-90" : ""} /></Button>}
        {archive && user && open && <ActivityArchive uid={user.uid} />}
        {open ? (typeof wrappedReplay === "function" ? wrappedReplay() : wrappedReplay) : null}
        <Button variant="ghost" className="justify-between" aria-expanded={advanced} aria-controls="developer-advanced" onClick={() => { setAdvanced(!advanced); setArchive(false); }}>
          Advanced <ChevronRight className={advanced ? "rotate-90" : ""} />
        </Button>
        {advanced && <div id="developer-advanced" className="dev-settings">
          <strong>Developer tools</strong>
          <p className="dev-muted">Share charts, connect automations and download account data.</p>
          {error && <p className="dev-error" role="alert">{error}</p>}
          {error && enabled === undefined && <Button variant="outline" onClick={() => setAttempt(value => value + 1)}>Try again</Button>}
          {demo && process.env.NODE_ENV !== "production" && <Button asChild variant="outline"><a href="/developer/demo">Open local demo</a></Button>}
          {user && <div className="dev-actions">
            {enabled === undefined && !error && <span role="status">Loading…</span>}
            {enabled !== undefined && <Button variant={enabled ? "outline" : "default"} disabled={pending} onClick={toggle}>
              {pending ? "Saving…" : enabled ? "Turn off" : "Turn on Developer tools"}
            </Button>}
            {enabled && <Button asChild><a href="/developer">Open Developer tools</a></Button>}
          </div>}
        </div>}
      </DialogContent>
    </Dialog>;
}
