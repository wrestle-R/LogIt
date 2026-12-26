"use client";

import Image from "next/image";
import dynamic from "next/dynamic";
import { ArrowLeft, Moon, Sun } from "lucide-react";
import { Button } from "@/components/ui/button";
import { useIdentity, useLogItTheme } from "./shared";
import "./developer.css";

const WorkspaceBody = dynamic(() => import("./workspace-body").then((m) => ({ default: m.WorkspaceBody })), {
  loading: () => <p className="dev-empty" role="status">Loading Developer tools…</p>,
});

export default function Workspace({ demo = false }: { demo?: boolean }) {
  const { user, error } = useIdentity(demo);
  const theme = useLogItTheme();

  if (demo || user) {
    return <WorkspaceBody key={user?.uid ?? "demo"} user={user} demo={demo} identityError={error} />;
  }

  return <main className="shell dev-shell">
    <header className="dev-header">
      <a className="wordmark" href="/"><Image src="/logo.svg" alt="" width={28} height={28} />LogIt</a>
      <div className="dev-actions">
        <Button asChild variant="ghost" size="sm"><a href="/"><ArrowLeft />Dashboard</a></Button>
        <Button variant="ghost" size="icon" aria-label={theme.dark ? "Use light theme" : "Use dark theme"} onClick={theme.toggle}>
          {theme.dark ? <Sun /> : <Moon />}
        </Button>
      </div>
    </header>
    <div className="dev-title"><h1>Developer tools</h1></div>
    {error && <div className="dev-callout" role="alert"><p>{error}</p></div>}
    {!error && (user === null ? <div className="dev-panel dev-form">
      <p>Sign in on the dashboard to use Developer tools.</p>
      <Button asChild><a href="/">Go to dashboard</a></Button>
    </div> : <p className="dev-empty" role="status">Loading Developer tools…</p>)}
  </main>;
}
