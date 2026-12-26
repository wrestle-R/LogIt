"use client";

import { memo, useMemo, useRef, useState } from "react";
import { Code2, Lock, Radio } from "lucide-react";
import { Button } from "@/components/ui/button";
import { dayKey } from "@/lib/model.mjs";
import { embedSchema, fields, gallery, publicProjection, renderSvg, sampleActivities, type EmbedConfig, type Template } from "@/lib/developer/embeds";
import type { Achievement, Activity } from "@/lib/developer/schema";
import { ActivityChoices, CheckOption, CopyValue, Empty, TextField } from "./shared";
import { ConfirmAction } from "./confirm-action";
import type { Overview } from "./types";

const categories = ["All", ...new Set(gallery.map(item => item[2]))];
const sampleAchievement: Achievement = { name: "100 reading logs", activityId: "sample-0", metric: "counts", threshold: 100 };

export function Chart({ config, activities, today, achievement }: {
  config: EmbedConfig; activities: ReadonlyMap<string, Activity>; today: string; achievement?: Achievement;
}) {
  const projection = publicProjection(config, activities, today, achievement);
  return <img className="dev-chart" data-appearance={config.theme ?? "dark"} decoding="async" src={"data:image/svg+xml," + encodeURIComponent(renderSvg(projection))} alt={config.title} />;
}

function sampleConfig(template: Template, names: Map<string, Activity>): EmbedConfig {
  return {
    template: template[0], title: template[1], field: template[3], footer: false,
    activities: [...names.entries()].slice(0, template[2] === "Multi-activity" ? 3 : 1)
      .map(([id, item]) => ({ id, title: item.name })),
    ...(template[3] === "milestone" ? { achievementId: "sample-achievement" } : {}),
  };
}

const SampleChart = memo(function SampleChart({ template, samples, today }: {
  template: Template; samples: Map<string, Activity>; today: string;
}) {
  return <Chart config={sampleConfig(template, samples)} activities={samples} achievement={sampleAchievement} today={today} />;
});

function focusEditor() {
  const editor = document.getElementById("embed-editor");
  editor?.scrollIntoView({ block: "start" });
  editor?.querySelector("input")?.focus({ preventScroll: true });
}

type Save = (data: { op: "save"; id?: string; config: EmbedConfig } | { op: "revoke"; id: string }
  | { op: "preview"; config: EmbedConfig }) => Promise<{ id?: string; activities?: (Activity & { id: string })[]; achievement?: Achievement }>;

export function GalleryPanel({ overview, demo, save }: { overview: Overview; demo: boolean; save: Save }) {
  const [category, setCategory] = useState("All");
  const [template, setTemplate] = useState<Template>(gallery[0]);
  const [publicTitle, setPublicTitle] = useState(gallery[0][1] as string);
  const [selection, setSelection] = useState<string[]>([]);
  const [titles, setTitles] = useState<Record<string, string>>({});
  const [fieldApproved, setFieldApproved] = useState(false);
  const [achievementId, setAchievementId] = useState("");
  const [footer, setFooter] = useState(false);
  const [theme, setTheme] = useState<NonNullable<EmbedConfig["theme"]>>("dark");
  const [editing, setEditing] = useState<string>();
  const [showLinks, setShowLinks] = useState<string>();
  const [preview, setPreview] = useState<{ config: EmbedConfig; activities: Map<string, Activity>; achievement?: Achievement }>();
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const today = dayKey(new Date(), overview.timeZone ?? undefined);
  const samples = useMemo(() => sampleActivities(today), [today]);
  const saved = overview.embeds.filter(item => !item.revokedAt);
  const selectedAchievements = overview.achievements.filter(item => item.activityId === selection[0]);
  const multi = template[2] === "Multi-activity";
  const options = category === "All" ? gallery : gallery.filter(item => item[2] === category);

  const draftVersion = useRef(0);
  function clearPreview() {
    draftVersion.current++;
    setPreview(undefined);
    setMessage("");
    setError("");
  }

  function select(item: Template) {
    draftVersion.current++;
    setTemplate(item);
    setPublicTitle(item[1]);
    setFieldApproved(false);
    setAchievementId("");
    setEditing(undefined);
    setPreview(undefined);
    setMessage("");
    setError("");
    if (item[2] !== "Multi-activity") setSelection(selection.slice(0, 1));
  }

  function edit(embed: Overview["embeds"][number]) {
    draftVersion.current++;
    setTemplate(gallery.find(item => item[0] === embed.template)!);
    setSelection(embed.activities.map(item => item.id));
    setTitles(Object.fromEntries(embed.activities.map(item => [item.id, item.title])));
    setPublicTitle(embed.title);
    setFieldApproved(false);
    setAchievementId(embed.achievementId ?? "");
    setFooter(embed.footer);
    setTheme(embed.theme ?? "dark");
    setEditing(embed.id);
    setPreview(undefined);
    setMessage("");
    setError("");
    focusEditor();
  }

  async function submit(op: "preview" | "save") {
    const version = draftVersion.current;
    setBusy(true);
    setError("");
    setMessage("");
    try {
      if (selection.length < (multi ? 2 : 1)) throw new Error(multi ? "Select at least two activities." : "Select a public activity.");
      if (!publicTitle.trim()) throw new Error("Enter a public chart title.");
      if (selection.some(id => !titles[id]?.trim())) throw new Error("Give each selected activity a public name.");
      if (template[3] === "milestone" && !achievementId) throw new Error("Choose an achievement for this chart.");
      if (!fieldApproved) throw new Error("Approve the public data checkbox.");
      const config = embedSchema.parse({ template: template[0], title: publicTitle, field: template[3],
        activities: selection.map(id => ({ id, title: titles[id] })),
        ...(template[3] === "milestone" ? { achievementId } : {}), footer, theme });
      const result = await save(op === "save" ? { op, id: editing, config } : { op, config });
      if (version !== draftVersion.current) return;
      if (result.activities) setPreview({ config, activities: new Map(result.activities.map(item => [item.id, item])), achievement: result.achievement });
      if (result.id) {
        setShowLinks(result.id);
        setEditing(result.id);
        setMessage(demo ? "Saved in this demo." : "Embed saved. Links are ready below.");
      }
    } catch (error) {
      if (version === draftVersion.current) setError((error as Error).message);
    }
    finally { setBusy(false); }
  }

  return <div className="dev-stack">
    <div className="dev-section-heading"><div><h2>Embed gallery</h2><p>Pick a chart, then choose exactly what goes public.</p></div><span className="dev-meta">{category === "All" ? `${gallery.length} charts` : `${options.length} of ${gallery.length} charts`}</span></div>
    <section id="embed-editor" className="dev-editor">
      <div className="dev-preview">
        <div className="dev-preview-head">
          <div><span className="dev-muted">{template[2]}</span><h3>{template[1]}</h3></div>
          <span className="dev-meta">{preview ? "Private preview" : "Sample data"}</span>
        </div>
        {preview ? <Chart {...preview} today={today} /> : <Chart config={{ ...sampleConfig(template, samples), theme }} activities={samples} achievement={sampleAchievement} today={today} />}
        <p><Lock size={14} /> {preview ? "Only you can see this preview." : "Sample charts share no account data."}</p>
      </div>
      <form className="dev-form" noValidate onSubmit={event => { event.preventDefault(); void submit("save"); }}>
        <h3>{editing ? "Edit embed" : "Configure embed"}</h3>
        <TextField label="Public chart title" value={publicTitle} onChange={value => { setPublicTitle(value); clearPreview(); }} />
        <fieldset><legend>{multi ? "Public activities (2–6)" : "Public activity"}</legend>
          {multi && <p className="dev-muted" aria-live="polite">{selection.length} selected · choose 2–6 activities</p>}
          <ActivityChoices activities={overview.activities} selected={selection} max={multi ? 6 : 1}
            select={ids => { setSelection(ids); setAchievementId(""); clearPreview(); }} />
          {selection.map(id => <TextField key={id} label={`Public name for ${overview.activities.find(item => item.id === id)?.name ?? "activity"}`}
            placeholder="Give it a public name" value={titles[id] ?? ""} onChange={title => {
              setTitles({ ...titles, [id]: title }); clearPreview();
            }} />)}
        </fieldset>
        {template[3] === "milestone" && <label className="dev-field"><span>Achievement</span>
          <select aria-label="Achievement" value={achievementId} onChange={event => { setAchievementId(event.target.value); clearPreview(); }} required>
            <option value="">Choose an achievement</option>
            {selectedAchievements.map(item => <option value={item.id} key={item.id}>{item.name}</option>)}
          </select>
        </label>}
        <label className="dev-field"><span>Embed appearance</span>
          <select aria-label="Embed appearance" value={theme} onChange={event => {
            const theme = event.target.value as NonNullable<EmbedConfig["theme"]>;
            draftVersion.current++;
            setTheme(theme);
            setMessage("");
            setError("");
            setPreview(current => current && ({ ...current, config: { ...current.config, theme } }));
          }}>
            <option value="dark">Dark</option><option value="light">Light</option><option value="transparent">Transparent</option>
          </select>
        </label>
        <CheckOption checked={fieldApproved} onChange={value => { setFieldApproved(value); clearPreview(); }}>Make {fields[template[3]].toLowerCase()} public</CheckOption>
        <CheckOption checked={footer} onChange={value => {
          draftVersion.current++;
          setFooter(value);
          setMessage("");
          setPreview(current => current && ({ ...current, config: { ...current.config, footer: value } }));
        }}>Show LogIt footer</CheckOption>
        <div className="dev-actions"><Button type="submit" disabled={busy}>{editing ? "Save changes" : "Publish embed"}</Button>
          <Button variant="outline" type="button" disabled={busy} onClick={() => void submit("preview")}>Preview</Button>
          {editing && <Button variant="ghost" type="button" onClick={() => select(template)}>New embed</Button>}
        </div>
        {error && <p className="dev-error" role="alert">{error}</p>}
        {message && <div className="dev-actions"><p role="status">{message}</p>
          <Button type="button" variant="outline" size="sm" onClick={() => {
            document.getElementById("saved-embeds")?.scrollIntoView({ block: "start" });
            document.getElementById("saved-embeds")?.focus({ preventScroll: true });
          }}>View saved links</Button>
        </div>}
      </form>
    </section>

    <section aria-labelledby="chart-library" className="dev-stack">
      <div className="dev-section-heading"><h3 id="chart-library">Chart library</h3></div>
      <div className="dev-filters" aria-label="Chart category">{categories.map(item =>
        <Button type="button" key={item} size="sm" variant={category === item ? "secondary" : "ghost"}
          aria-pressed={category === item} onClick={() => setCategory(item)}>{item}</Button>)}</div>
      <div className="dev-gallery">
        {options.map(item => <button type="button" className="dev-template" key={item[0]}
          aria-pressed={item[0] === template[0]} onClick={() => {
            select(item);
            focusEditor();
          }}>
          <SampleChart template={item} samples={samples} today={today} />
          <span>{item[1]}</span>
        </button>)}
      </div>
    </section>

    <section aria-labelledby="saved-embeds-title" id="saved-embeds" tabIndex={-1} className="dev-stack">
      <div className="dev-section-heading"><h3 id="saved-embeds-title">Saved embeds</h3></div>
      {!saved.length && <Empty>Published embeds will appear here.</Empty>}
      {saved.map(item => {
        const base = demo ? "" : `${location.origin}/embed/${item.id}`;
        return <article className="dev-record" key={item.id}>
          <div className="dev-record-main"><div><strong>{item.title}</strong><p>{fields[item.field]} · {item.activities.map(activity => activity.title).join(", ")}</p></div>
            <div className="dev-actions">
              <Button size="sm" variant="outline" onClick={() => setShowLinks(showLinks === item.id ? undefined : item.id)}><Code2 />Links</Button>
              <Button size="sm" variant="outline" onClick={() => edit(item)}>Edit</Button>
              <ConfirmAction label="Revoke" title={`Revoke “${item.title}”?`}
                description="Its existing public links will stop working." disabled={busy} onConfirm={() => {
                  const version = draftVersion.current;
                  setBusy(true);
                  void save({ op: "revoke", id: item.id })
                    .then(() => { if (version === draftVersion.current && editing === item.id) select(template); })
                    .catch(error => { if (version === draftVersion.current) setError((error as Error).message); })
                    .finally(() => setBusy(false));
                }} />
            </div></div>
          {showLinks === item.id && (demo ? <p className="dev-muted">The demo saves the configuration locally. Sign in to publish links.</p>
            : <div className="dev-links">
              <p className="dev-muted"><Radio size={14} /> Anyone with a link can read the selected public data.</p>
              <CopyValue label="Iframe markup" value={`<iframe src="${base}/iframe" title="LogIt chart" width="400" height="240" style="max-width:100%;box-sizing:border-box;border:0" loading="lazy"></iframe>`} />
              <CopyValue label="SVG" value={base + "/svg"} /><CopyValue label="JSON" value={base + "/json"} />
              <CopyValue label="Live event stream" value={base + "/live"} />
            </div>)}
        </article>;
      })}
    </section>
  </div>;
}
