import { firebaseAdmin } from "@/lib/firebase-admin";
import { consent, consentDetails, exchange, register } from "@/lib/developer/oauth";
import { ApiError, body, bodyText, json, requestError, signedIn } from "@/lib/developer/server";

const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "Content-Type", "Access-Control-Allow-Methods": "OPTIONS, POST" };
export function OPTIONS() { return new Response(null, { status: 204, headers: cors }); }

export async function POST(request: Request, context: RouteContext<"/api/oauth/[action]">) {
  const { action } = await context.params;
  if (action === "details" || action === "consent") {
    try {
      const { db, uid } = await signedIn(request);
      return json(await (action === "details" ? consentDetails : consent)(db, uid, request, await body(request, 12_000)));
    } catch (error) { return requestError(error); }
  }
  if (action !== "register" && action !== "token") return json({ error: "Not found" }, 404);
  const headers = { ...cors, "Cache-Control": "no-store" };
  if (action === "token" && !request.headers.get("content-type")?.startsWith("application/x-www-form-urlencoded")) {
    return Response.json({ error: "invalid_request" }, { status: 400, headers });
  }
  try {
    const { db } = firebaseAdmin();
    const data = action === "register" ? await register(db, await body(request, 12_000))
      : await exchange(db, request, Object.fromEntries(new URLSearchParams(await bodyText(request, 12_000))));
    return Response.json(data, { status: action === "register" ? 201 : 200, headers });
  } catch (error) {
    const response = requestError(error);
    return Response.json({ error: response.status === 503 ? "temporarily_unavailable"
      : action === "register" ? "invalid_client_metadata"
        : error instanceof ApiError && response.status === 400 ? "invalid_grant" : "invalid_request" }, { status: response.status, headers });
  }
}
