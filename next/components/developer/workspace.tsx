"use client";

import Image from "next/image";
import type { User } from "firebase/auth";
import { Activity as PanelActivity, useCallback, useEffect, useState } from "react";
import { Archive, ArrowLeft, FlaskConical, LayoutGrid, Moon, Plug, Sun, Trophy } from "lucide-react";
import { Button } from "@/components/ui/button";
import { backupZip, planHistory, type Backup, type DeletedMode } from "@/lib/developer/backup";
import { embedSchema, sampleActivities, type EmbedConfig } from "@/lib/developer/embeds";
import { achievementProgress, achievementSchema, keySchema, type Achievement, type Activity } from "@/lib/developer/schema";
import { dayKey, shiftDay } from "@/lib/model.mjs";
import { DataPanel, type ImportResult } from "./data";
import { GalleryPanel } from "./gallery";
import { AchievementsPanel, ConnectionsPanel, SandboxPanel } from "./panels";
import { fetchOwner, useIdentity, useLogItTheme } from "./shared";
import type { Overview } from "./types";

const tabs = [
  ["embeds", "Embeds", LayoutGrid], ["achievements", "Achievements", Trophy],
  ["sandbox", "Sandbox", FlaskConical], ["connections", "Connections", Plug], ["data", "Account data", Archive],
] as const;
type Tab = typeof tabs[number][0];
function currentTab(): Tab {
  const hash = typeof location === "undefined" ? "" : location.hash.slice(1);
  return tabs.find(item => item[0] === hash)?.[0] ?? "embeds";
}
function demoOverview(activities: Map<string, Activity>): Overview {
  const achievement: Achievement = { name: "28 days of reading", activityId: "sample-0", metric: "activeDays", threshold: 28 };
  return { timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
    activities: [...activities].map(([id, activity]) => ({ id, name: activity.name })),
    connections: [], embeds: [], achievements: [{ ...achievement, id: "sample-achievement",
      status: achievementProgress(activities.get("sample-0")!, achievement) }] };
}

export default function Workspace({ demo = false }: { demo?: boolean }) {
  const { user, error } = useIdentity(demo);
  return <WorkspaceBody key={user?.uid ?? "signed-out"} user={user} demo={demo} identityError={error} />;
}

function WorkspaceBody({ user, demo, identityError }: { user?: User | null; demo: boolean; identityError: string }) {
  const theme = useLogItTheme();
  const [tab, setTab] = useState<Tab>("embeds");
  const [activities, setActivities] = useState(() => demo ? sampleActivities() : new Map<string, Activity>());
  const [archives, setArchives] = useState<Backup["history"]>([]);
  const [data, setData] = useState<Overview | null>(() => demo ? demoOverview(activities) : null);
  const [enabled, setEnabled] = useState<boolean>();
  const [error, setError] = useState("");
  const [detected, setDetected] = useState("");
  const [dismissed, setDismissed] = useState(false);

  useEffect(() => {
    const update = () => setTab(currentTab());
    update();
    window.addEventListener("hashchange", update);
    return () => window.removeEventListener("hashchange", update);
  }, []);

  const request = useCallback(async (action: string, payload?: unknown) => {
    if (!user) throw new Error("Sign in to continue");
    return fetchOwner(user, "/api/developer/" + action, payload);
  }, [user]);

  const reload = useCallback(async () => {
    if (demo || !user) return;
    setError("");
    const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    const profile = await request("settings").then(value => value.json());
    setEnabled(profile.enabled);
    if (!profile.enabled) return;
    if (!profile.timeZone) await request("settings", { detectedZone: timezone });
    setDetected(timezone);
    setData(await request("overview").then(value => value.json()));
  }, [demo, request, user]);

  useEffect(() => {
    if (!user || demo) return;
    setData(null); setEnabled(undefined);
    void reload().catch(error => setError(error.message));
  }, [user, reload, demo]);

  const current = data;
  async function save(action: string, input: unknown) {
    const result = await request(action, input).then(value => value.json());
    if ((input as { op?: string }).op !== "preview") void reload().catch(error => setError(error.message));
    return result;
  }

  async function saveDemoEmbed(input: { op: string; id?: string; config?: EmbedConfig }) {
    if (input.op === "revoke") {
      setData(state => state && ({ ...state, embeds: state.embeds.map(item => item.id === input.id ? { ...item, revokedAt: Date.now() } : item) }));
      return {};
    }
    const config = embedSchema.parse(input.config);
    const achievement = current?.achievements.find(item => item.id === config.achievementId);
    if (config.achievementId && achievement?.activityId !== config.activities[0].id) throw new Error("Choose an achievement for the public activity.");
    if (input.op === "preview") return { achievement, activities: config.activities.flatMap(({ id }) => {
      const activity = activities.get(id);
      return activity ? [{ ...activity, id }] : [];
    }) };
    const id = input.id ?? crypto.randomUUID();
    setData(state => state && ({ ...state, embeds: [{ ...config, id, createdAt: Date.now(), live: 0 }, ...state.embeds.filter(item => item.id !== id)] }));
    return { id };
  }

  async function changeDemoConnection(input: unknown) {
    const payload = input as { op: string; id?: string; connection?: unknown };
    if (payload.op === "revoke") {
      setData(state => state && ({ ...state, connections: state.connections.map(item => item.id === payload.id ? { ...item, revokedAt: Date.now() } : item) }));
      return {};
    }
    const key = keySchema.parse(payload.connection);
    const id = crypto.randomUUID();
    setData(state => state && ({ ...state, connections: [{ ...key, id, kind: "api", createdAt: Date.now(), revokedAt: null, expiresAt: null,
      lastUse: null, errors: 0, limited: 0, requests: 0, windowRequests: 0, limit: 120 }, ...state.connections] }));
    return { id, secret: "demo_key_" + id };
  }

  async function changeDemoAchievement(input: unknown) {
    const payload = input as { op: string; id?: string; achievement?: unknown };
    const id = payload.id ?? crypto.randomUUID();
    if (payload.op === "delete") {
      setData(state => state && ({ ...state, achievements: state.achievements.filter(item => item.id !== id) }));
      return {};
    }
    const achievement = achievementSchema.parse(payload.achievement);
    const activity = activities.get(achievement.activityId);
    if (!activity) throw new Error("Choose an activity.");
    const item = { ...achievement, id, status: achievementProgress(activity, achievement) };
    setData(state => state && ({ ...state, achievements: [item, ...state.achievements.filter(item => item.id !== id)] }));
    return {};
  }

  function sampleBackup(): Backup {
    const moved = { id: "sample-deleted", deletedAt: new Date().toISOString(), activity: { name: "Evening walk", dailyCounts: { [shiftDay(dayKey(), -3)]: 2 } } };
    return { format: "logit.backup.v1", history: [...activities].map(([id, activity]) => ({ id, activity }))
      .concat(archives.length ? archives : [moved]),
      achievements: current?.achievements.map(({ status: _status, ...item }) => item) ?? [] };
  }

  async function download(format: "json" | "zip") {
    if (!demo) return request("export?format=" + format).then(response => response.blob());
    const backup = sampleBackup();
    return format === "json" ? new Blob([JSON.stringify(backup, null, 2)], { type: "application/json" })
      : new Blob([new Uint8Array(backupZip(backup))], { type: "application/zip" });
  }

  async function upload(input: { backup: Backup; deleted: DeletedMode; apply: boolean; revision?: string }): Promise<ImportResult> {
    if (!demo) {
      const result = await request("import", input).then(response => response.json());
      if (result.applied) void reload().catch(error => setError(error.message));
      return result;
    }
    const occupied = new Map([...activities].map(([id, activity]) => [id, { deleted: false, row: { id, activity } }]));
    for (const row of archives) occupied.set(row.id, { deleted: true, row });
    const history = planHistory(input.backup, occupied, input.deleted);
    const next = new Map(activities);
    const nextArchive = [...archives];
    input.backup.history.forEach((row, i) => {
      if (history[i].status === "will import as active") next.set(row.id, row.activity);
      if (history[i].status === "will import to archive") nextArchive.push(row);
    });
    const seen = new Set<string>();
    const imported: Overview["achievements"] = [];
    const archivedIds = new Set(nextArchive.map(row => row.id));
    const achievements = input.backup.achievements.map(item => {
      const activity = next.get(item.activityId);
      const status = seen.has(item.id) ? "duplicate in file" : current?.achievements.some(existing => existing.id === item.id)
        ? "already present or conflict" : activity || archivedIds.has(item.activityId) ? "will import" : "activity unavailable";
      if (status === "will import") imported.push({ ...item, status: activity ? achievementProgress(activity, item) : null });
      seen.add(item.id);
      return { id: item.id, name: item.name, status };
    });
    if (input.apply) {
      setActivities(next); setArchives(nextArchive);
      setData(state => state && ({ ...state, activities: [...next].map(([id, item]) => ({ id, name: item.name })),
        achievements: [...state.achievements, ...imported] }));
    }
    return { history, achievements, applied: input.apply };
  }

  return <main className="shell dev-shell">
    <header className="dev-header">
      <a className="wordmark" href="/"><Image src="/logo.svg" alt="" width={28} height={28} />LogIt</a>
      <div className="dev-actions">
        <Button asChild variant="ghost" size="sm"><a href="/"><ArrowLeft />Dashboard</a></Button>
        <Button variant="ghost" size="icon" aria-label={theme.dark ? "Use light theme" : "Use dark theme"} onClick={theme.toggle}>
          {theme.dark ? <Sun /> : <Moon />}
        </Button>
      </div>
    </header>
    <div className="dev-title"><h1>Developer tools</h1>{demo && <span className="dev-demo">Local demo</span>}</div>
    {demo && <p className="dev-muted">Sample activities · Changes last until you reload.</p>}
    {(identityError || error) && <div className="dev-callout" role="alert"><p>{identityError || error}</p>
      {user && <Button size="sm" variant="outline" onClick={() => void reload().catch(error => setError(error.message))}>Try again</Button>}</div>}
    {!demo && !identityError && !error && (user === null ? <div className="dev-panel dev-form">
        <p>Sign in on the dashboard to use Developer tools.</p>
        <Button asChild><a href="/">Go to dashboard</a></Button>
      </div>
      : enabled === false ? <div className="dev-panel"><p>Enable Developer tools under Settings → Advanced.</p></div>
        : !data && <p className="dev-empty" role="status">Loading Developer tools…</p>)}
    {data && (demo || user) && enabled !== false && <>
      {!demo && detected && data.timeZone && detected !== data.timeZone && !dismissed && <div className="dev-callout">
        <p>Your browser reports {detected}. Switch the timezone for new automation logs and public charts?</p>
        <div className="dev-actions"><Button size="sm" onClick={async () => {
          try { await request("settings", { detectedZone: detected, confirmChange: true }); await reload(); }
          catch (error) { setError((error as Error).message); }
        }}>Switch timezone</Button>
        <Button size="sm" variant="outline" onClick={() => setDismissed(true)}>Keep {data.timeZone}</Button></div>
      </div>}
      <nav aria-label="Developer tools sections" className="dev-nav">
        {tabs.map(([id, label, Icon]) => <a key={id} href={"#" + id} aria-current={tab === id ? "page" : undefined}><Icon size={17} />{label}</a>)}
      </nav>
      <div className="dev-content">
        <PanelActivity mode={tab === "embeds" ? "visible" : "hidden"}><GalleryPanel overview={data} demo={demo} save={demo ? saveDemoEmbed : input => save("embeds", input)} /></PanelActivity>
        <PanelActivity mode={tab === "achievements" ? "visible" : "hidden"}><AchievementsPanel overview={data} change={demo ? changeDemoAchievement : input => save("achievements", input)} /></PanelActivity>
        <PanelActivity mode={tab === "sandbox" ? "visible" : "hidden"}><SandboxPanel timeZone={data.timeZone} /></PanelActivity>
        <PanelActivity mode={tab === "connections" ? "visible" : "hidden"}><ConnectionsPanel overview={data} demo={demo} change={demo ? changeDemoConnection : input => save("connections", input)} reload={reload} /></PanelActivity>
        <PanelActivity mode={tab === "data" ? "visible" : "hidden"}><DataPanel demo={demo} download={download} upload={upload} /></PanelActivity>
      </div>
    </>}
  </main>;
}
