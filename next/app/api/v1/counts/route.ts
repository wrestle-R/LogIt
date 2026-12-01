import { firebaseAdmin } from "@/lib/firebase-admin";
import { batchSchema, retryKey } from "@/lib/developer/schema";
import { ApiError, authenticate, bearer, body, json, requestError, useConnection } from "@/lib/developer/server";

export async function POST(request: Request) {
  try {
    const { db } = firebaseAdmin();
    const grant = await authenticate(db, bearer(request), "api");
    const retry = retryKey.safeParse(request.headers.get("idempotency-key"));
    const parsed = await body(request, 12_000).then(value => batchSchema.safeParse(value)).catch(() => null);
    if (!retry.success || !parsed?.success) {
      return json(await useConnection(db, grant, { type: "invalid",
        error: new ApiError(400, "Send an Idempotency-Key and 1–20 positive increments (1–100 each).") }));
    }
    return json(await useConnection(db, grant, { type: "increment", batch: parsed.data, retry: retry.data }));
  } catch (error) { return requestError(error); }
}
