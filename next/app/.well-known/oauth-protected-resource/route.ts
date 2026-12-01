import { resourceUrl, scopeNames } from "@/lib/developer/oauth";
import { requestError, siteOrigin } from "@/lib/developer/server";

export function GET(request: Request) {
  try {
    return Response.json({
      resource: resourceUrl(request), authorization_servers: [siteOrigin(request)],
      scopes_supported: scopeNames, bearer_methods_supported: ["header"], resource_name: "LogIt",
    }, { headers: { "Access-Control-Allow-Origin": "*" } });
  } catch (error) { return requestError(error); }
}
