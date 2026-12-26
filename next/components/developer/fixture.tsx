"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { fixtureEmbedId, fixtureOwner } from "@/lib/developer/fixture-data";
import "./developer.css";

export function DeveloperFixture() {
  const [ready, setReady] = useState(false);
  const [error, setError] = useState("");
  async function signIn() {
    try {
      const [{ auth }, { signInWithEmailAndPassword }] = await Promise.all([import("@/lib/firebase-auth"), import("firebase/auth")]);
      await signInWithEmailAndPassword(auth, fixtureOwner.email, fixtureOwner.password);
      localStorage.setItem("logit-introduction:" + fixtureOwner.uid, "done");
      setReady(true);
    } catch { setError("Start and seed the local Auth and Firestore emulators first."); }
  }

  async function openConsent() {
    try {
      const redirect = location.origin + "/developer/fixture?callback=1";
      const registration = await fetch("/api/oauth/register", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ client_name: "Local MCP fixture", redirect_uris: [redirect] }),
      });
      if (!registration.ok) throw new Error("Registration failed");
      const { client_id } = await registration.json();
      const random = crypto.randomUUID() + crypto.randomUUID();
      const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(random));
      const challenge = btoa(String.fromCharCode(...new Uint8Array(digest))).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
      const search = new URLSearchParams({ client_id, redirect_uri: redirect, response_type: "code",
        code_challenge_method: "S256", code_challenge: challenge, scope: "activities:read counts:write",
        resource: location.origin + "/api/mcp", state: crypto.randomUUID(),
      });
      location.assign("/developer/authorize?" + search);
    } catch { setError("Unable to start local OAuth. Open the fixture using 127.0.0.1."); }
  }

  return <main className="shell dev-shell">
    <div className="dev-panel dev-form">
      <h1>Developer fixture</h1>
      <p className="dev-muted">Use the emulated account to review signed-in settings, public embeds and OAuth consent.</p>
      {error && <p className="dev-error" role="alert">{error}</p>}
      {!ready ? <Button onClick={() => void signIn()}>Sign in to fixture</Button> : <>
        <p role="status">Signed in to the local fixture.</p>
        <div className="dev-actions">
          <Button asChild><a href="/">Dashboard settings</a></Button>
          <Button asChild variant="outline"><a href="/developer">Developer tools</a></Button>
          <Button variant="outline" onClick={() => void openConsent()}>Open OAuth consent</Button>
          <Button asChild variant="outline"><a href={`/embed/${fixtureEmbedId}/iframe`}>Open public iframe</a></Button>
        </div>
      </>}
    </div>
  </main>;
}
