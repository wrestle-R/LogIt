"use client";

import Image from "next/image";
import type { User } from "firebase/auth";
import dynamic from "next/dynamic";
import { Activity as PanelActivity, useCallback, useEffect, useState } from "react";
import { Archive, ArrowLeft, FlaskConical, LayoutGrid, Moon, Plug, Sun, Trophy } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { Backup, DeletedMode } from "@/lib/developer/backup";
import type { EmbedConfig } from "@/lib/developer/embeds";
import type { Activity } from "@/lib/developer/schema";
import { dayKey, shiftDay } from "@/lib/model.mjs";
import type { ImportResult } from "./data";
import { fetchOwner, useLogItTheme } from "./shared";
import type { Overview } from "./types";

const GalleryPanel = dynamic(() => import("./gallery").then((m) => ({ default: m.GalleryPanel })), {
  loading: () => <p className="dev-empty" role="status">Loading embeds…</p>,
});
const AchievementsPanel = dynamic(() => import("./panels").then((m) => ({ default: m.AchievementsPanel })), {
  loading: () => <p className="dev-empty" role="status">Loading achievements…</p>,
});
const SandboxPanel = dynamic(() => import("./panels").then((m) => ({ default: m.SandboxPanel })), {
  loading: () => <p className="dev-empty" role="status">Loading sandbox…</p>,
});
const ConnectionsPanel = dynamic(() => import("./panels").then((m) => ({ default: m.ConnectionsPanel })), {
  loading: () => <p className="dev-empty" role="status">Loading connections…</p>,
});
const DataPanel = dynamic(() => import("./data").then((m) => ({ default: m.DataPanel })), {
  loading: () => <p className="dev-empty" role="status">Loading account data…</p>,
});

const tabs = [
  ["embeds", "Embeds", LayoutGrid], ["achievements", "Achievements", Trophy],
  ["sandbox", "Sandbox", FlaskConical], ["connections", "Connections", Plug], ["data", "Account data", Archive],
] as const;
type Tab = typeof tabs[number][0];

function currentTab(): Tab {
  const hash = typeof location === "undefined" ? "" : location.hash.slice(1);
  return tabs.find((item) => item[0] === hash)?.[0] ?? "embeds";
}

export function WorkspaceBody({ user, demo, identityError }: { user?: User | null; demo: boolean; identityError: string }) {
  const theme = useLogItTheme();
  const [tab, setTab] = useState<Tab>("embeds");
  const [visited, setVisited] = useState<ReadonlySet<Tab>>(() => new Set<Tab>(["embeds"]));
  const [activities, setActivities] = useState<Map<string, Activity>>(() => new Map());
  const [archives, setArchives] = useState<Backup["history"]>([]);
  const [data, setData] = useState<Overview | null>(null);
  const [enabled, setEnabled] = useState<boolean>();
  const [error, setError] = useState("");
  const [detected, setDetected] = useState("");
  const [dismissed, setDismissed] = useState(false);

  useEffect(() => {
    const update = () => {
      const next = currentTab();
      setTab(next);
      setVisited((prev) => (prev.has(next) ? prev : new Set([...prev, next])));
    };
    update();
    window.addEventListener("hashchange", update);
    return () => window.removeEventListener("hashchange", update);
  }, []);

  useEffect(() => {
    if (!demo) return;
    let active = true;
    void Promise.all([
      import("@/lib/developer/embeds"),
      import("@/lib/developer/schema"),
    ]).then(([{ sampleActivities }, { achievementProgress }]) => {
      if (!active) return;
      const sample = sampleActivities();
      const achievement = { name: "28 days of reading", activityId: "sample-0", metric: "activeDays" as const, threshold: 28 };
      setActivities(sample);
      setData({
        timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
        activities: [...sample].map(([id, activity]) => ({ id, name: activity.name })),
        connections: [],
        embeds: [],
        achievements: [{
          ...achievement,
          id: "sample-achievement",
          status: achievementProgress(sample.get("sample-0")!, achievement),
        }],
      });
    });
    return () => { active = false; };
  }, [demo]);

  const request = useCallback(async (action: string, payload?: unknown) => {
    if (!user) throw new Error("Sign in to continue");
    return fetchOwner(user, "/api/developer/" + action, payload);
  }, [user]);

  const reload = useCallback(async () => {
    if (demo || !user) return;
    setError("");
    const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    const profile = await request("settings").then((value) => value.json());
    setEnabled(profile.enabled);
    if (!profile.enabled) return;
    if (!profile.timeZone) await request("settings", { detectedZone: timezone });
    setDetected(timezone);
    setData(await request("overview").then((value) => value.json()));
  }, [demo, request, user]);

  useEffect(() => {
    if (!user || demo) return;
    setData(null); setEnabled(undefined);
    void reload().catch((error) => setError(error.message));
  }, [user, reload, demo]);

  const current = data;
  async function save(action: string, input: unknown) {
    const result = await request(action, input).then((value) => value.json());
    if ((input as { op?: string }).op !== "preview") void reload().catch((error) => setError(error.message));
    return result;
  }

  async function saveDemoEmbed(input: { op: string; id?: string; config?: EmbedConfig }) {
    if (input.op === "revoke") {
      setData((state) => state && ({ ...state, embeds: state.embeds.map((item) => item.id === input.id ? { ...item, revokedAt: Date.now() } : item) }));
      return {};
    }
    const { embedSchema } = await import("@/lib/developer/embeds");
    const config = embedSchema.parse(input.config);
    const achievement = current?.achievements.find((item) => item.id === config.achievementId);
    if (config.achievementId && achievement?.activityId !== config.activities[0].id) throw new Error("Choose an achievement for the public activity.");
    if (input.op === "preview") return { achievement, activities: config.activities.flatMap(({ id }) => {
      const activity = activities.get(id);
      return activity ? [{ ...activity, id }] : [];
    }) };
    const id = input.id ?? crypto.randomUUID();
    setData((state) => state && ({ ...state, embeds: [{ ...config, id, createdAt: Date.now(), live: 0 }, ...state.embeds.filter((item) => item.id !== id)] }));
    return { id };
  }

  async function changeDemoConnection(input: unknown) {
    const payload = input as { op: string; id?: string; connection?: unknown };
    if (payload.op === "revoke") {
      setData((state) => state && ({ ...state, connections: state.connections.map((item) => item.id === payload.id ? { ...item, revokedAt: Date.now() } : item) }));
      return {};
    }
    const { keySchema } = await import("@/lib/developer/schema");
    const key = keySchema.parse(payload.connection);
    const id = crypto.randomUUID();
    setData((state) => state && ({ ...state, connections: [{ ...key, id, kind: "api", createdAt: Date.now(), revokedAt: null, expiresAt: null,
      lastUse: null, errors: 0, limited: 0, requests: 0, windowRequests: 0, limit: 120 }, ...state.connections] }));
    return { id, secret: "demo_key_" + id };
  }

  async function changeDemoAchievement(input: unknown) {
    const payload = input as { op: string; id?: string; achievement?: unknown };
    const id = payload.id ?? crypto.randomUUID();
    if (payload.op === "delete") {
      setData((state) => state && ({ ...state, achievements: state.achievements.filter((item) => item.id !== id) }));
      return {};
    }
    const { achievementProgress, achievementSchema } = await import("@/lib/developer/schema");
    const achievement = achievementSchema.parse(payload.achievement);
    const activity = activities.get(achievement.activityId);
    if (!activity) throw new Error("Choose an activity.");
    const item = { ...achievement, id, status: achievementProgress(activity, achievement) };
    setData((state) => state && ({ ...state, achievements: [item, ...state.achievements.filter((item) => item.id !== id)] }));
    return {};
  }

  function sampleBackup(): Backup {
    const moved = { id: "sample-deleted", deletedAt: new Date().toISOString(), activity: { name: "Evening walk", dailyCounts: { [shiftDay(dayKey(), -3)]: 2 } } };
    return { format: "logit.backup.v1", history: [...activities].map(([id, activity]) => ({ id, activity }))
      .concat(archives.length ? archives : [moved]),
      achievements: current?.achievements.map(({ status: _status, ...item }) => item) ?? [] };
  }

  async function download(format: "json" | "zip") {
    if (!demo) return request("export?format=" + format).then((response) => response.blob());
    const backup = sampleBackup();
    if (format === "json") return new Blob([JSON.stringify(backup, null, 2)], { type: "application/json" });
    const { backupZip } = await import("@/lib/developer/backup");
    return new Blob([new Uint8Array(backupZip(backup))], { type: "application/zip" });
  }

  async function upload(input: { backup: Backup; deleted: DeletedMode; apply: boolean; revision?: string }): Promise<ImportResult> {
    if (!demo) {
      const result = await request("import", input).then((response) => response.json());
      if (result.applied) void reload().catch((error) => setError(error.message));
      return result;
    }
    const [{ planHistory }, { achievementProgress }] = await Promise.all([
      import("@/lib/developer/backup"),
      import("@/lib/developer/schema"),
    ]);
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
    const archivedIds = new Set(nextArchive.map((row) => row.id));
    const achievements = input.backup.achievements.map((item) => {
      const activity = next.get(item.activityId);
      const status = seen.has(item.id) ? "duplicate in file" : current?.achievements.some((existing) => existing.id === item.id)
        ? "already present or conflict" : activity || archivedIds.has(item.activityId) ? "will import" : "activity unavailable";
      if (status === "will import") imported.push({ ...item, status: activity ? achievementProgress(activity, item) : null });
      seen.add(item.id);
      return { id: item.id, name: item.name, status };
    });
    if (input.apply) {
      setActivities(next); setArchives(nextArchive);
      setData((state) => state && ({ ...state, activities: [...next].map(([id, item]) => ({ id, name: item.name })),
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
      {user && <Button size="sm" variant="outline" onClick={() => void reload().catch((error) => setError(error.message))}>Try again</Button>}</div>}
    {!demo && !identityError && !error && (enabled === false ? <div className="dev-panel"><p>Enable Developer tools under Settings → Advanced.</p></div>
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
        {visited.has("embeds") && <PanelActivity mode={tab === "embeds" ? "visible" : "hidden"}><GalleryPanel overview={data} demo={demo} save={demo ? saveDemoEmbed : (input) => save("embeds", input)} /></PanelActivity>}
        {visited.has("achievements") && <PanelActivity mode={tab === "achievements" ? "visible" : "hidden"}><AchievementsPanel overview={data} change={demo ? changeDemoAchievement : (input) => save("achievements", input)} /></PanelActivity>}
        {visited.has("sandbox") && <PanelActivity mode={tab === "sandbox" ? "visible" : "hidden"}><SandboxPanel timeZone={data.timeZone} /></PanelActivity>}
        {visited.has("connections") && <PanelActivity mode={tab === "connections" ? "visible" : "hidden"}><ConnectionsPanel overview={data} demo={demo} change={demo ? changeDemoConnection : (input) => save("connections", input)} reload={reload} /></PanelActivity>}
        {visited.has("data") && <PanelActivity mode={tab === "data" ? "visible" : "hidden"}><DataPanel demo={demo} download={download} upload={upload} /></PanelActivity>}
      </div>
    </>}
  </main>;
}
