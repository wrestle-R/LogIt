import { createMcpHandler, withMcpAuth } from "mcp-handler";
import { z } from "zod";
import { firebaseAdmin } from "@/lib/firebase-admin";
import { resourceUrl } from "@/lib/developer/oauth";
import { batchSchema, id, retryKey } from "@/lib/developer/schema";
import { ApiError, authenticate, bearer, requestError, requireEnabled, useConnection, type Grant } from "@/lib/developer/server";

async function service(request: Request) {
  try {
    const resource = resourceUrl(request);
    const origin = new URL(resource).origin;
    // Keep the unauthenticated challenge available before Firebase is configured.
    if (!bearer(request)) return withMcpAuth(() => new Response(null), () => undefined,
      { required: true, resourceUrl: origin, resourceMetadataPath: "/.well-known/oauth-protected-resource/api/mcp" })(request);
    const { db } = firebaseAdmin();
    let grant: Grant | undefined;
    try {
      grant = await authenticate(db, bearer(request), "mcp", resource);
      await requireEnabled(db, grant.uid);
    } catch (error) {
      if (!(error instanceof ApiError)) throw error;
      grant = undefined;
    }
    async function run(operation: Parameters<typeof useConnection>[2]) {
      try {
        const result = await useConnection(db, grant!, operation);
        return { content: [{ type: "text" as const, text: JSON.stringify(result) }] };
      } catch (error) {
        return { isError: true, content: [{ type: "text" as const,
          text: error instanceof ApiError ? error.message : "LogIt is unavailable" }] };
      }
    }
    const endpoint = createMcpHandler(server => {
      if (grant?.scopes.includes("read")) {
        server.registerTool("list_activities", {
          description: "List the LogIt activities approved for this connection.",
          inputSchema: z.object({}).strict(), annotations: { readOnlyHint: true },
        }, () => run({ type: "list" }));
        server.registerTool("get_activity_stats", {
          description: "Read counts, active days and streaks for one approved activity.",
          inputSchema: z.object({ activityId: id }).strict(), annotations: { readOnlyHint: true },
        }, ({ activityId }) => run({ type: "stats", id: activityId }));
      }
      if (grant?.scopes.includes("write")) server.registerTool("add_count", {
        description: "Add positive counts to today's date in your account timezone. Reuse the same idempotency key for retries.",
        inputSchema: batchSchema.extend({ idempotencyKey: retryKey }),
        annotations: { destructiveHint: false, idempotentHint: true },
      }, ({ idempotencyKey, entries }) => run({ type: "increment", batch: { entries }, retry: idempotencyKey }));
    }, { serverInfo: { name: "logit", version: "1.0.0" }, maxSubscriptions: 0 });
    return withMcpAuth(endpoint, (_, token) => grant && token ? {
      token, clientId: grant.id, scopes: grant.scopes.map(scope => scope === "read" ? "activities:read" : "counts:write"),
      expiresAt: grant.expiresAt ? Math.floor(grant.expiresAt / 1000) : undefined,
    } : undefined, { required: true, resourceUrl: origin,
      resourceMetadataPath: "/.well-known/oauth-protected-resource/api/mcp" })(request);
  } catch (error) { return requestError(error); }
}

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, DELETE, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type, MCP-Protocol-Version, Mcp-Session-Id, Last-Event-ID",
  "Access-Control-Expose-Headers": "WWW-Authenticate, MCP-Protocol-Version, Mcp-Session-Id",
};

async function handle(request: Request) {
  const response = await service(request);
  const headers = new Headers(response.headers);
  for (const [key, value] of Object.entries(cors)) headers.set(key, value);
  return new Response(response.body, { status: response.status, statusText: response.statusText, headers });
}

export function OPTIONS() { return new Response(null, { status: 204, headers: cors }); }
export { handle as GET, handle as POST, handle as DELETE };
