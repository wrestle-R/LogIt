"use client";

import Image from "next/image";
import type { User } from "firebase/auth";
import { useEffect, useState } from "react";
import { ArrowLeft, Moon, Sun } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { OAuthScope } from "@/lib/developer/oauth";
import { ActivityChoices, CheckOption, fetchOwner, useIdentity, useLogItTheme, type Choice } from "./shared";
import "./developer.css";

const actions: Record<OAuthScope, string> = {
  "activities:read": "Read activity names, counts and streaks",
  "counts:write": "Increment today’s counts",
};

export function OAuthConsent() {
  const { user, error } = useIdentity();
  return <ConsentBody key={user?.uid ?? "signed-out"} user={user} identityError={error} />;
}

function ConsentBody({ user, identityError }: { user?: User | null; identityError: string }) {
  const theme = useLogItTheme();
  const [details, setDetails] = useState<{ name: string; requestedScopes: OAuthScope[]; redirectOrigin: string; timeZone: string | null; activities: Choice[] }>();
  const [selected, setSelected] = useState<string[]>([]);
  const [scopes, setScopes] = useState<OAuthScope[]>([]);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!user) return;
    let active = true;
    const query = Object.fromEntries(new URLSearchParams(location.search));
    setDetails(undefined);
    setSelected([]);
    setScopes([]);
    setError("");
    void (async () => {
      const result = await fetchOwner(user, "/api/oauth/details", query).then(response => response.json());
      if (!result.timeZone) await fetchOwner(user, "/api/developer/settings", { detectedZone: Intl.DateTimeFormat().resolvedOptions().timeZone });
      if (active) setDetails(result);
    })().catch(error => { if (active) setError(error.message); });
    return () => { active = false; };
  }, [user]);

  async function allow(decision: "allow" | "deny") {
    if (!user) return;
    setBusy(true);
    setError("");
    try {
      const result = await fetchOwner(user, "/api/oauth/consent", {
        authorization: Object.fromEntries(new URLSearchParams(location.search)),
        decision, ...(decision === "allow" ? { scopes, activities: selected } : {}),
      }).then(response => response.json());
      window.location.replace(result.callback);
    } catch (error) { setError((error as Error).message); setBusy(false); }
  }

  return <main className="shell dev-shell dev-consent">
    <header>
      <a href="/" className="wordmark"><Image src="/logo.svg" alt="" width={28} height={28} />LogIt</a>
      <div className="dev-actions">
        <Button asChild variant="ghost" size="sm"><a href="/"><ArrowLeft />Back to LogIt</a></Button>
        <Button variant="ghost" size="icon" aria-label={theme.dark ? "Use light theme" : "Use dark theme"} onClick={theme.toggle}>
          {theme.dark ? <Sun /> : <Moon />}
        </Button>
      </div>
    </header>
    <div className="dev-panel dev-form">
      <h1>Authorize connection</h1>
      {(error || identityError) && <p className="dev-error" role="alert">{error || identityError}</p>}
      {user === undefined && !identityError && <p role="status">Checking your account…</p>}
      {user === null && !identityError && <>
        <p>Sign in to review this MCP connection request.</p>
        <Button disabled={busy} onClick={async () => {
          setBusy(true); setError("");
          try {
            const [{ auth }, { GoogleAuthProvider, signInWithPopup }] = await Promise.all([import("@/lib/firebase-auth"), import("firebase/auth")]);
            await signInWithPopup(auth, new GoogleAuthProvider());
          } catch { setError("Google sign-in did not complete."); }
          finally { setBusy(false); }
        }}>Continue with Google</Button>
      </>}
      {user && !error && !details && <p role="status">Loading request…</p>}
      {user && details && <>
        <p><strong>{details.name}</strong> is requesting access to LogIt.</p>
        <p className="dev-muted">Signed in as {user.email ?? user.displayName ?? "your Google account"}. You’ll return to {details.redirectOrigin}.</p>
        <fieldset><legend>Activities to share</legend>
          <ActivityChoices activities={details.activities} selected={selected} select={setSelected} />
        </fieldset>
        <fieldset><legend>Permissions to grant</legend>
          {details.requestedScopes.map(scope => <CheckOption key={scope} checked={scopes.includes(scope)}
            onChange={checked => setScopes(checked ? [...scopes, scope] : scopes.filter(item => item !== scope))}>
            {actions[scope]}
          </CheckOption>)}
        </fieldset>
        <p className="dev-muted">The connection expires after one hour. You can revoke it sooner in Developer tools.</p>
        <div className="dev-actions"><Button variant="outline" disabled={busy} onClick={() => void allow("deny")}>Decline</Button>
          <Button disabled={busy || !selected.length || !scopes.length} onClick={() => void allow("allow")}>Allow access</Button></div>
      </>}
    </div>
  </main>;
}
