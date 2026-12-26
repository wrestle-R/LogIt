"use client";

import { useRef, useState } from "react";
import { Braces, KeyRound, Link2, Play, Radio, RefreshCw } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { dayKey } from "@/lib/model.mjs";
import { sampleActivities } from "@/lib/developer/embeds";
import { batchSchema, increments, retryKey, type Achievement, type Activity } from "@/lib/developer/schema";
import { Chart } from "./gallery";
import { ActivityChoices, CopyValue, Empty, TextField } from "./shared";
import { ConfirmAction } from "./confirm-action";
import type { Overview } from "./types";

const metrics = { counts: "Total counts", activeDays: "Active days", streak: "Best streak" };

export function AchievementsPanel({ overview, change }: {
  overview: Overview; change: (data: unknown) => Promise<unknown>;
}) {
  const [name, setName] = useState("");
  const [activityId, setActivityId] = useState("");
  const [metric, setMetric] = useState<Achievement["metric"]>("counts");
  const [threshold, setThreshold] = useState("100");
  const [editing, setEditing] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const editor = useRef<HTMLFormElement>(null);
  const selectedActivity = overview.activities.find(activity => activity.id === activityId);
  async function save(data: unknown) {
    setError("");
    setBusy(true);
    try {
      await change(data);
      setEditing(undefined);
      setName("");
    } catch (error) { setError((error as Error).message); }
    finally { setBusy(false); }
  }
  return <div className="dev-stack">
    <div className="dev-section-heading"><div><h2>Achievements</h2><p>Set a milestone for an activity. It stays private until you publish an achievement embed.</p></div></div>
    <form ref={editor} id="achievement-editor" className="dev-form dev-panel" noValidate onSubmit={event => {
      event.preventDefault();
      if (!name.trim()) { setError("Enter an achievement name."); return; }
      const target = Number(threshold);
      if (!Number.isInteger(target) || target < 1 || target > 1_000_000) {
        setError("Enter a whole-number threshold from 1 to 1,000,000.");
        return;
      }
      if (!activityId) { setError("Choose an activity."); return; }
      void save({ op: "save", id: editing, achievement: { name: name.trim(), activityId, metric, threshold: target } });
    }}>
      <h3>{editing ? "Edit achievement" : "New achievement"}</h3>
      <TextField label="Achievement name" value={name} onChange={value => { setName(value); setError(""); }} placeholder="Read 100 times" />
      <div className="dev-field-grid">
        <label className="dev-field"><span>Activity</span><select aria-label="Activity" required value={activityId} onChange={event => { setActivityId(event.target.value); setError(""); }}>
          <option value="">Choose an activity</option>
          {overview.activities.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
        </select>{selectedActivity && selectedActivity.name.length > 30 &&
          <small className="dev-muted">{selectedActivity.name}</small>}</label>
        <label className="dev-field"><span>Measure</span><select aria-label="Measure" value={metric} onChange={event => { setMetric(event.target.value as Achievement["metric"]); setError(""); }}>
          {Object.entries(metrics).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
        </select></label>
        <label className="dev-field"><span>Threshold</span><Input type="number" min={1} max={1_000_000} required value={threshold} onChange={event => { setThreshold(event.target.value); setError(""); }} /></label>
      </div>
      <div className="dev-actions">
        <Button disabled={busy || !overview.activities.length}>{editing ? "Save changes" : "Create achievement"}</Button>
        {editing && <Button type="button" variant="outline" onClick={() => { setEditing(undefined); setName(""); setError(""); }}>Cancel</Button>}
      </div>
      {error && <p className="dev-error" role="alert">{error}</p>}
    </form>
    {!overview.achievements.length && <Empty>No achievements yet.</Empty>}
    {overview.achievements.map(item => <article key={item.id} className="dev-record">
      <div className="dev-record-main"><div><strong>{item.name}</strong><p>
        {overview.activities.find(activity => activity.id === item.activityId)?.name ?? "Unavailable activity"} · {metrics[item.metric]}
      </p></div><div className="dev-actions">
        <Button size="sm" variant="outline" onClick={() => {
          setError(""); setEditing(item.id); setName(item.name); setActivityId(item.activityId); setMetric(item.metric); setThreshold(String(item.threshold));
          editor.current?.scrollIntoView({ block: "start" });
          editor.current?.querySelector("input")?.focus({ preventScroll: true });
        }}>Edit</Button>
        <ConfirmAction label="Delete" title={`Delete “${item.name}”?`}
          description="Its achievement embeds will stop showing progress." disabled={busy}
          onConfirm={() => void save({ op: "delete", id: item.id })} />
      </div></div>
      {item.status && <div className="dev-progress">
        <progress value={Math.min(item.status.progress, item.threshold)} max={item.threshold} aria-label={item.name} />
        <small>{item.status.progress} / {item.threshold} {item.status.reached && "· Reached"}</small>
      </div>}
    </article>)}
  </div>;
}

function lastUse(time?: number | null) {
  return time ? new Date(time).toLocaleString() : "Never";
}

export function ConnectionsPanel({ overview, change, reload, demo }: {
  overview: Overview; change: (data: unknown) => Promise<{ id?: string; secret?: string }>; reload: () => Promise<unknown>; demo: boolean;
}) {
  const [name, setName] = useState("");
  const [selected, setSelected] = useState<string[]>([]);
  const [keyReveal, setKeyReveal] = useState<{ id: string; secret: string }>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  async function run(action: () => Promise<unknown>) {
    setBusy(true);
    setError("");
    try { await action(); }
    catch (error) { setError((error as Error).message); }
    finally { setBusy(false); }
  }
  return <div className="dev-stack">
    <div className="dev-section-heading"><div><h2>Connections & usage</h2><p>Manage what each integration can access and see when it was used.</p></div>
      <Button variant="outline" disabled={busy} onClick={() => void run(reload)}><RefreshCw />Refresh</Button></div>
    <div className="dev-two-up">
      <form className="dev-panel dev-form" noValidate onSubmit={event => {
        event.preventDefault();
        if (!name.trim()) { setError("Enter a key name."); return; }
        void run(async () => {
          const result = await change({ op: "create", connection: { name: name.trim(), activities: selected, scopes: ["write"] } });
          if (result.id && result.secret) setKeyReveal({ id: result.id, secret: result.secret });
          setName(""); setSelected([]);
        });
      }}>
        <h3><KeyRound size={17} /> Add an API key</h3>
        <TextField label="Key name" value={name} onChange={value => { setName(value); setError(""); }} placeholder="My shortcut" />
        <fieldset><legend>Activities this key can increment</legend>
          <ActivityChoices activities={overview.activities} selected={selected} select={ids => { setSelected(ids); setError(""); }} />
        </fieldset>
        {!selected.length && overview.activities.length > 0 && <p className="dev-muted">Select at least one activity.</p>}
        {error && <p className="dev-error" role="alert">{error}</p>}
        <Button disabled={busy || !selected.length || !!keyReveal}>Create key</Button>
        {keyReveal && <div className="dev-once" role="status">
          <p>{demo ? "This demo key only illustrates what a new key looks like." : "Copy this key now. LogIt only shows it once."}</p>
          <CopyValue key={keyReveal.id} label="API key" value={keyReveal.secret} />
          <Button type="button" size="sm" variant="ghost" onClick={() => setKeyReveal(undefined)}>Done</Button>
        </div>}
      </form>
      <section className="dev-panel dev-form"><h3><Link2 size={17} /> Connect an MCP client</h3>
        <p className="dev-muted">Add this endpoint in your client. LogIt will ask which activities and permissions to grant.</p>
        {overview.mcpEndpoint ? <CopyValue label="MCP endpoint" value={overview.mcpEndpoint} />
          : <p className="dev-muted">{demo ? "Live connections require a signed-in account." : "The MCP endpoint is unavailable. Check the public origin configuration."}</p>}
        <div className="dev-callout"><strong>REST increments</strong><p>Send a bearer key and an Idempotency-Key to <code>POST /api/v1/counts</code>. Each key can make 120 new requests per hour.</p></div>
      </section>
    </div>
    <section className="dev-stack" aria-label="API and MCP connections">
      <div className="dev-section-heading"><h3>API keys & MCP grants</h3></div>
      {!overview.connections.length && <Empty>Connections will appear when you create a key or authorize an MCP client.</Empty>}
      {overview.connections.map(item => {
        const expired = item.expiresAt && item.expiresAt < Date.now();
        return <article key={item.id} className="dev-record">
          <div className="dev-record-main"><div><strong>{item.name}</strong><p>{item.kind === "api" ? "API key" : "MCP"} · {item.scopes.join(", ")} · {item.revokedAt ? "Revoked" : expired ? "Expired" : "Active"}</p></div>
            {!item.revokedAt && !expired && <ConfirmAction label="Revoke" title={`Revoke “${item.name}”?`}
              description="Requests using this connection will stop working." disabled={busy} onConfirm={() => void run(async () => {
                await change({ op: "revoke", id: item.id });
                setKeyReveal(current => current?.id === item.id ? undefined : current);
              })} />}
          </div>
          <p>{item.activities.map(id => overview.activities.find(activity => activity.id === id)?.name ?? "Deleted activity").join(", ")}</p>
          {item.kind === "api" && !item.revokedAt && <details className="dev-id-list">
            <summary>Activity IDs</summary>
            {!demo && item.activities.length > 0 && <>
              <p>Set LOGIT_API_KEY to your key and LOGIT_EVENT_ID to a unique ID of 8–128 letters, digits, dots, underscores, colons or hyphens. Reuse the ID when retrying the same event.</p>
              <CopyValue label="Example curl request" value={`curl -X POST '${location.origin}/api/v1/counts' -H "Authorization: Bearer $LOGIT_API_KEY" -H "Idempotency-Key: $LOGIT_EVENT_ID" -H 'Content-Type: application/json' -d '${JSON.stringify({ entries: [{ activityId: item.activities[0], count: 1 }] })}'`} />
            </>}
            {item.activities.map(id => <CopyValue key={id} label={overview.activities.find(activity => activity.id === id)?.name ?? "Deleted activity"} value={id} />)}
          </details>}
          <div className="dev-usage"><span>{item.requests} requests</span><span>{item.errors} errors</span>
            <span>{item.limited} rate-limited</span><span>{item.windowRequests} / {item.limit} this hour</span><span>Last used {lastUse(item.lastUse)}</span></div>
        </article>;
      })}
    </section>
    <section className="dev-stack" aria-label="Embed connections">
      <div className="dev-section-heading"><h3><Radio size={16} /> Embed connections</h3></div>
      {!overview.embeds.length && <Empty>Embed usage starts when a public link is opened.</Empty>}
      {overview.embeds.map(item => <article key={item.id} className="dev-record">
        <div className="dev-record-main"><div><strong>{item.title}</strong><p>{item.revokedAt ? "Revoked" : "Public link"}</p></div>
          <span className="dev-meta">{item.live} open live streams</span></div>
        <div className="dev-usage"><span>{item.usage?.iframe ?? 0} iframe loads</span><span>{item.usage?.svg ?? 0} SVG reads</span>
          <span>{item.usage?.json ?? 0} JSON reads</span><span>{item.usage?.streams ?? 0} stream opens</span>
          <span>{item.usage?.streamErrors ?? 0} stream errors</span><span>{item.usage?.streamLimited ?? 0} limited</span><span>Last used {lastUse(item.lastUse)}</span></div>
      </article>)}
      {overview.embeds.length > 0 && <p className="dev-muted">Live streams are measured at refresh. Connections that drop unexpectedly may stay visible until their lease expires.</p>}
    </section>
  </div>;
}

const requestExample = JSON.stringify({ entries: [{ activityId: "sample-0", count: 1 }] }, null, 2);

export function SandboxPanel({ timeZone }: { timeZone: string | null }) {
  const today = dayKey(new Date(), timeZone ?? undefined);
  const [activities, setActivities] = useState(() => sampleActivities(today));
  const [body, setBody] = useState(requestExample);
  const [retry, setRetry] = useState("example-request-1");
  const [chartActivity, setChartActivity] = useState("sample-0");
  const [response, setResponse] = useState<{ status: number; data: unknown }>();
  const [receipts, setReceipts] = useState(new Map<string, { batch: string; data: unknown }>());
  function run() {
    try {
      const batch = batchSchema.parse(JSON.parse(body));
      const key = retryKey.parse(retry);
      const signature = JSON.stringify(batch);
      const prior = receipts.get(key);
      if (prior) {
        if (prior.batch === signature) setChartActivity(batch.entries[0].activityId);
        setResponse(prior.batch === signature ? { status: 200, data: prior.data }
          : { status: 409, data: { error: "Idempotency key already used with a different batch" } });
        return;
      }
      if (batch.entries.some(item => !activities.has(item.activityId))) {
        setResponse({ status: 404, data: { error: "Sample activity is unavailable" } });
        return;
      }
      const updates = increments(batch, activities, timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone, new Date());
      const next = new Map(activities);
      for (const item of updates) next.set(item.id, { ...next.get(item.id)!, ...item.patch });
      const data = { entries: updates.map(({ id, day, delta, count }) => ({ activityId: id, day, delta, count })) };
      setActivities(next);
      setChartActivity(batch.entries[0].activityId);
      setReceipts(new Map(receipts).set(key, { batch: signature, data }));
      setResponse({ status: 200, data });
    } catch {
      setResponse({ status: 400, data: { error: "Send valid JSON with 1–20 positive increments and an Idempotency-Key." } });
    }
  }
  const chartName = activities.get(chartActivity)!.name;
  return <div className="dev-stack">
    <div className="dev-section-heading"><div><h2>Sandbox</h2><p>Run an increment against sample activities and watch the chart update. This runs in your browser.</p></div></div>
    <div className="dev-two-up">
      <form className="dev-panel dev-form" onSubmit={event => { event.preventDefault(); run(); }}>
        <h3><Braces size={17} /> POST /api/v1/counts</h3>
        <TextField label="Idempotency-Key" value={retry} onChange={setRetry} maxLength={128} />
        <label className="dev-field"><span>JSON body</span><textarea className="dev-code" spellCheck={false} rows={9} value={body} onChange={event => setBody(event.target.value)} /></label>
        <div className="dev-actions"><Button><Play />Run sample request</Button><Button type="button" variant="outline" onClick={() => {
          setActivities(sampleActivities(today)); setReceipts(new Map()); setResponse(undefined); setBody(requestExample); setRetry("example-request-1"); setChartActivity("sample-0");
        }}>Reset</Button></div>
        <p className="dev-muted">Sample IDs: sample-0, sample-1, sample-2</p>
      </form>
      <section className="dev-panel dev-form">
        <h3>Sample chart</h3>
        <Chart config={{ template: "bars", title: chartName + " · daily counts", activities: [{ id: chartActivity, title: chartName }], field: "daily", footer: false }}
          activities={activities} today={today} />
        <h3>Response</h3>
        {response ? <pre className="dev-code" role="status">{response.status}{"\n"}{JSON.stringify(response.data, null, 2)}</pre>
          : <Empty>Run a request to see its response.</Empty>}
      </section>
    </div>
  </div>;
}
