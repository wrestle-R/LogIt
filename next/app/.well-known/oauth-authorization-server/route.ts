import { scopeNames } from "@/lib/developer/oauth";
import { requestError, siteOrigin } from "@/lib/developer/server";

export async function GET(request: Request) {
  try {
    const issuer = siteOrigin(request);
    return Response.json({
      issuer, authorization_endpoint: issuer + "/developer/authorize", token_endpoint: issuer + "/api/oauth/token",
      registration_endpoint: issuer + "/api/oauth/register", response_types_supported: ["code"],
      grant_types_supported: ["authorization_code"], token_endpoint_auth_methods_supported: ["none"],
      code_challenge_methods_supported: ["S256"], scopes_supported: scopeNames,
      authorization_response_iss_parameter_supported: true,
    }, { headers: { "Access-Control-Allow-Origin": "*" } });
  } catch (error) { return requestError(error); }
}
