import { firebaseAdmin } from "@/lib/firebase-admin";
import { fetchProjection, iframe, liveProjection } from "@/lib/developer/embed-server";
import { renderSvg } from "@/lib/developer/embeds";
import { fail, requestError } from "@/lib/developer/server";

export const maxDuration = 300;

export async function GET(request: Request, context: RouteContext<"/embed/[id]/[format]">) {
  try {
    const { id, format } = await context.params;
    if (!/^[\w-]{24}$/.test(id) || !["iframe", "svg", "json", "live"].includes(format)) fail(404, "Embed is unavailable");
    const { db } = firebaseAdmin();
    if (format === "live") return await liveProjection(db, id, request, new URL(request.url).searchParams.get("format") === "svg");
    const projection = await fetchProjection(db, id, format);
    if (format === "iframe") return iframe(projection, id);
    const headers = { "Cache-Control": "no-store", "Access-Control-Allow-Origin": "*",
      "X-Content-Type-Options": "nosniff", "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'" };
    if (format === "svg") return new Response(renderSvg(projection), { headers: { ...headers, "Content-Type": "image/svg+xml; charset=utf-8" } });
    return Response.json(projection, { headers });
  } catch (error) { return requestError(error); }
}
