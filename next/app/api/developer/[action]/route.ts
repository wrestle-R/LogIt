import { z } from "zod";
import { backupSchema, backupZip, deletedMode } from "@/lib/developer/backup";
import { exportAccount, importAccount } from "@/lib/developer/backup-server";
import { changeAchievement, changeConnection, changeEmbed, changeSettings, overview, settings } from "@/lib/developer/manage";
import { resourceUrl } from "@/lib/developer/oauth";
import { body, fail, json, requestError, requireEnabled, signedIn } from "@/lib/developer/server";

type Context = RouteContext<"/api/developer/[action]">;

export async function GET(request: Request, context: Context) {
  try {
    const { action } = await context.params;
    const { db, uid, account } = await signedIn(request);
    if (action === "settings") return json(await settings(db, uid));
    if (action === "overview") {
      let mcpEndpoint: string | null = null;
      try { mcpEndpoint = resourceUrl(request); } catch { /* The other panels can run without an MCP origin. */ }
      return json({ ...await overview(db, uid), mcpEndpoint });
    }
    if (action === "export") {
      await requireEnabled(db, uid);
      const backup = { ...await exportAccount(db, uid), account };
      const response = new URL(request.url).searchParams.get("format") === "json"
        ? { data: JSON.stringify(backup, null, 2), type: "application/json", extension: "json" }
        : { data: Buffer.from(backupZip(backup)), type: "application/zip", extension: "zip" };
      return new Response(response.data, { headers: { "Content-Type": response.type, "Cache-Control": "no-store",
        "Content-Disposition": `attachment; filename="logit-backup.${response.extension}"` } });
    }
    fail(404, "Action unavailable");
  } catch (error) { return requestError(error); }
}

export async function POST(request: Request, context: Context) {
  try {
    const { action } = await context.params;
    const { db, uid } = await signedIn(request);
    const input = await body(request, action === "import" ? 4_000_000 : undefined);
    if (action === "settings") return json(await changeSettings(db, uid, input));
    if (action === "connections") return json(await changeConnection(db, uid, input));
    if (action === "embeds") return json(await changeEmbed(db, uid, input));
    if (action === "achievements") return json(await changeAchievement(db, uid, input));
    if (action === "import") {
      await requireEnabled(db, uid);
      const { backup, deleted, apply, revision } = z.object({ backup: backupSchema, deleted: deletedMode, apply: z.boolean(), revision: z.string().regex(/^[a-f0-9]{64}$/).optional() }).strict().parse(input);
      return json(await importAccount(db, uid, backup, deleted, apply, revision));
    }
    fail(404, "Action unavailable");
  } catch (error) { return requestError(error); }
}
