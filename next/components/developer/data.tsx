"use client";

import { useState } from "react";
import { Download, FileUp } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { backupSchema, type Backup, type DeletedMode } from "@/lib/developer/backup";
import { Empty } from "./shared";

export type ImportResult = {
  history: { id: string; name: string; deletedAt: string | null; status: string }[];
  achievements: { id: string; name: string; status: string }[];
  applied: boolean; revision?: string;
};

function saveFile(blob: Blob, file: string) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url; link.download = file; link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1_000);
}

export function DataPanel({ demo, download, upload }: {
  demo: boolean; download: (format: "json" | "zip") => Promise<Blob>;
  upload: (input: { backup: Backup; deleted: DeletedMode; apply: boolean; revision?: string }) => Promise<ImportResult>;
}) {
  const [backup, setBackup] = useState<Backup>();
  const [deleted, setDeleted] = useState<DeletedMode | "">("");
  const [result, setResult] = useState<ImportResult>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ area: "import" | "export"; message: string }>();
  async function run(area: "import" | "export", action: () => Promise<void>) {
    setBusy(true);
    setError(undefined);
    try { await action(); }
    catch (error) { setError({ area, message: (error as Error).message }); }
    finally { setBusy(false); }
  }
  const includesDeleted = backup?.history.some(row => row.deletedAt) ?? false;
  const mode = deleted || (includesDeleted ? "" : "skip");
  const changes = result?.history.filter(item => item.status.startsWith("will import")).length ?? 0;
  return <div className="dev-stack">
    <div className="dev-section-heading"><div><h2>Account data</h2><p>Download your account history or preview an import before making changes.</p></div></div>
    <section className="dev-panel dev-form"><h3><Download size={17} /> Export</h3>
      <p className="dev-muted">{demo ? "Download a sample backup with active and deleted activities." : "Includes active and archived activities, achievements, settings and integration records. Credentials and device-only data are excluded."}</p>
      {error?.area === "export" && <p className="dev-error" role="alert">{error.message}</p>}
      <div className="dev-actions">{(["zip", "json"] as const).map(format =>
        <Button key={format} variant={format === "zip" ? "default" : "outline"} disabled={busy} onClick={() => void run("export", async () => {
          saveFile(await download(format), `logit-${demo ? "sample" : "backup"}.${format}`);
        })}>{format === "zip" ? "Download JSON + CSV ZIP" : "Download JSON"}</Button>,
      )}</div>
    </section>
    <section className="dev-panel dev-form"><h3><FileUp size={17} /> Import activities and achievements</h3>
      <p className="dev-muted">Choose a LogIt JSON or ZIP backup. Existing records stay as they are. Connection, embed, reminder and audit records are included for reference in the export.</p>
      <label className="dev-field"><span>Backup file (up to 4 MB)</span>
        <Input type="file" accept=".json,.zip,application/json,application/zip" disabled={busy} onChange={event => {
          const file = event.currentTarget.files?.[0];
          setBackup(undefined); setResult(undefined); setDeleted(""); setError(undefined);
          if (!file) return;
          void run("import", async () => {
            if (file.size > 4_000_000) throw new Error("Choose a backup under 4 MB.");
            let content: string;
            if (file.name.toLowerCase().endsWith(".zip")) {
              const { strFromU8, unzipSync } = await import("fflate");
              const entries = unzipSync(new Uint8Array(await file.arrayBuffer()), {
                filter: file => file.name === "logit.json" && file.originalSize <= 3_700_000,
              });
              if (!entries["logit.json"] || entries["logit.json"].length > 3_700_000) throw new Error("The ZIP needs a logit.json under 3.7 MB.");
              content = strFromU8(entries["logit.json"]);
            } else content = await file.text();
            let json: unknown;
            try { json = JSON.parse(content); }
            catch { throw new Error("Choose a valid LogIt JSON backup or a ZIP containing logit.json."); }
            const parsed = backupSchema.safeParse(json);
            if (!parsed.success) {
              const [section, index] = parsed.error.issues[0]?.path ?? [];
              if (typeof index === "number" && (section === "history" || section === "achievements")) {
                throw new Error(`Check ${section === "history" ? "activity" : "achievement"} row ${index + 1} in the backup.`);
              }
              throw new Error("Choose a valid LogIt backup with up to 450 activities and achievements.");
            }
            setBackup(parsed.data);
          });
        }} />
      </label>
      {error?.area === "import" && <p className="dev-error" role="alert">{error.message}</p>}
      {backup && <>
        <p className="dev-muted">{backup.history.length} activities · {backup.history.filter(item => item.deletedAt).length} deleted · {backup.achievements.length} achievements</p>
        {includesDeleted && <label className="dev-field"><span>What should happen to the deleted records in this file?</span>
          <select aria-label="What should happen to the deleted records in this file?" value={deleted} disabled={busy} onChange={event => { setDeleted(event.target.value as DeletedMode | ""); setResult(undefined); }}>
            <option value="">Choose how to import deleted records</option>
            <option value="skip">Skip deleted records</option><option value="archive">Import into the archive</option>
            <option value="active">Import as active where the ID is unused</option>
          </select>
        </label>}
        {!mode && <p className="dev-muted">Select how to handle deleted records to preview the import.</p>}
        <div className="dev-actions">
          <Button variant="outline" disabled={busy || !mode} onClick={() => {
            if (mode) void run("import", async () => { setResult(await upload({ backup, deleted: mode, apply: false })); });
          }}>Preview import</Button>
          {result && !result.applied && <Button disabled={busy || !mode || !(changes || result.achievements.some(item => item.status === "will import"))} onClick={() => {
            if (mode) void run("import", async () => { setResult(await upload({ backup, deleted: mode, apply: true, revision: result.revision })); });
          }}>{demo ? "Apply to demo" : "Apply import"}</Button>}
        </div>
      </>}
      {result ? <div className="dev-import-result">
        <p role="status">{result.applied ? (demo ? "Import applied in this demo." : "Import applied.") : "Review which records will be imported."}</p>
        {result.history.map((item, i) => <div className="dev-preview-row" key={`${item.id}-${i}`}><div><strong>{item.name}</strong>
          {item.deletedAt && <small>Deleted {item.deletedAt.slice(0, 10)}</small>}</div><span>{item.status}</span></div>)}
        {result.achievements.map((item, i) => <div className="dev-preview-row" key={`${item.id}-achievement-${i}`}><div><strong>{item.name}</strong><small>Achievement</small></div><span>{item.status}</span></div>)}
      </div> : <Empty>Import preview will appear here.</Empty>}
    </section>
  </div>;
}
