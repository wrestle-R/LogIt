"use client";

import Image from "next/image";
import { useEffect, useState } from "react";
import type { User } from "firebase/auth";
import { Plus, Moon, Sun } from "lucide-react";
import { Button } from "@/components/ui/button";
import { AndroidDownload } from "@/components/android-download";
import { TooltipProvider } from "@/components/ui/tooltip";
import { Definition, Hint, type Habit } from "./dashboard-shared";

const loadSignInDialog = () => import("./sign-in-dialog");
type SignInDialogComponent = typeof import("./sign-in-dialog").SignInDialog;

// Start restoring auth while the guest shell hydrates.
const loadAuth = () => Promise.all([import("@/lib/firebase-auth"), import("firebase/auth")]);
if (typeof window !== "undefined") void loadAuth().catch(() => {});

// This tab's previous session can warm the code, but only Firebase can show it.
const dashboardHint = "logit-warm-dashboard";
if (typeof window !== "undefined") {
  try {
    if (sessionStorage.getItem(dashboardHint)) {
      void import("./watch-habits").catch(() => {});
      void import("./dashboard-signed-in").catch(() => {});
    }
  } catch { /* Storage may be disabled. */ }
}

type DashboardModule = typeof import("./dashboard-signed-in");

type DashboardProps = Pick<React.ComponentProps<DashboardModule["SignedInDashboard"]>,
  "user" | "demo" | "dark" | "onToggleDark" | "onLeaveDemo">;

function SignedInDashboard(props: DashboardProps) {
  const [dashboard, setDashboard] = useState<DashboardModule | null>(null);
  const [failed, setFailed] = useState(false);
  const [baseHabits, setHabits] = useState<Habit[]>([]);
  const [loaded, setLoaded] = useState(props.demo);
  const [snapshotStatus, setSnapshotStatus] = useState("");
  const [syncError, setSyncError] = useState("");
  const uid = props.demo ? undefined : props.user?.uid;

  useEffect(() => {
    let active = true;
    let unsubscribe: (() => void) | undefined;
    async function start() {
      // Start the only live query before downloading and mounting the controls.
      if (uid) {
        const { watchHabits } = await import("./watch-habits");
        if (!active) return;
        unsubscribe = watchHabits(uid, setHabits, setLoaded, setSnapshotStatus, setSyncError);
      }
      const view = await import("./dashboard-signed-in");
      if (active) setDashboard(view);
    }
    void start().catch(() => {
      if (!active) return;
      unsubscribe?.();
      unsubscribe = undefined;
      setFailed(true);
    });
    return () => {
      active = false;
      unsubscribe?.();
    };
  }, [uid]);

  if (dashboard) {
    return (
      <dashboard.SignedInDashboard
        {...props}
        baseHabits={baseHabits}
        setHabits={setHabits}
        loaded={loaded}
        snapshotStatus={snapshotStatus}
        syncError={syncError}
        setSyncError={setSyncError}
      />
    );
  }
  return (
    <main className="shell">
      {failed ? (
        <p role="alert">Couldn’t load your activities. <button onClick={() => location.reload()}>Reload</button></p>
      ) : (
        <p role="status">Loading your activities…</p>
      )}
    </main>
  );
}

export default function Dashboard() {
  const [user, setUser] = useState<User | null>(null);
  const [demo, setDemo] = useState(false);
  const [authChecked, setAuthChecked] = useState(false);
  const [dark, setDark] = useState(true);
  const [authOpen, setAuthOpen] = useState(false);
  const [SignInDialog, setSignInDialog] = useState<SignInDialogComponent | null>(null);
  const [dialogFailed, setDialogFailed] = useState(false);

  useEffect(() => {
    // Touch has no hover interval to download the dialog before the first tap.
    if (!authChecked || user || demo || !window.matchMedia("(hover: none) and (pointer: coarse)").matches) return;
    const connection = (navigator as Navigator & { connection?: { saveData?: boolean } }).connection;
    if (!connection?.saveData) {
      void loadSignInDialog().then(
        (module) => setSignInDialog(() => module.SignInDialog),
        () => {}, // Activation can retry a failed preload.
      );
    }
  }, [authChecked, user, demo]);

  function prepareSignIn() {
    if (SignInDialog) return;
    setDialogFailed(false);
    void loadSignInDialog().then(
      (module) => setSignInDialog(() => module.SignInDialog),
      () => setDialogFailed(true),
    );
  }

  useEffect(() => {
    const theme = localStorage.getItem("logit-theme");
    setDark(theme !== "light");
  }, []);

  useEffect(() => {
    document.documentElement.classList.toggle("dark", dark);
  }, [dark]);

  useEffect(() => {
    let active = true;
    let cleanup: (() => void) | undefined;
    void loadAuth().then(([{ auth }, { onAuthStateChanged }]) => {
      if (!active) return;
      cleanup = onAuthStateChanged(auth, (u) => {
        try {
          if (u) sessionStorage.setItem(dashboardHint, "1");
          else sessionStorage.removeItem(dashboardHint);
        } catch { /* Preloading is optional. */ }
        if (u) setAuthOpen(false);
        setUser(u);
        setAuthChecked(true);
      });
    }).catch(() => {
      if (active) setAuthChecked(true);
    });
    return () => {
      active = false;
      cleanup?.();
    };
  }, []);

  useEffect(() => {
    if (!("serviceWorker" in navigator) || process.env.NODE_ENV !== "production") return;
    const firstVisit = !navigator.serviceWorker.controller;
    let active = true;
    let observer: PerformanceObserver | undefined;
    const register = async () => {
      await navigator.serviceWorker.register("/sw.js");
      if (!firstVisit) return;
      const { active: worker } = await navigator.serviceWorker.ready;
      if (!active || !worker) return;

      // Requests started before the worker took control can finish after it is ready.
      // The worker already caches later requests through its fetch handler.
      const cacheAssets = (entries: PerformanceEntry[]) => {
        const resources = entries
          .filter((entry) => entry.name.startsWith(location.origin + "/_next/static/") &&
            !(entry as PerformanceResourceTiming).workerStart)
          .map((entry) => entry.name);
        if (resources.length) worker.postMessage({ type: "CACHE_ASSETS", resources });
      };
      cacheAssets(performance.getEntriesByType("resource"));
      if (typeof PerformanceObserver !== "undefined") {
        observer = new PerformanceObserver((list) => cacheAssets(list.getEntries()));
        observer.observe({ entryTypes: ["resource"] });
      }
    };
    const start = () => { void register().catch(() => {}); };
    const idle = typeof window.requestIdleCallback === "function";
    const handle = idle ? window.requestIdleCallback(start) : window.setTimeout(start, 1000);
    return () => {
      active = false;
      observer?.disconnect();
      if (idle) window.cancelIdleCallback(handle);
      else window.clearTimeout(handle);
    };
  }, []);

  function toggleDark() {
    const nextDark = !dark;
    setDark(nextDark);
    localStorage.setItem("logit-theme", nextDark ? "dark" : "light");
  }

  if (user || demo) {
    return (
      <SignedInDashboard
        key={demo ? "demo" : `user:${user?.uid}`}
        user={user}
        demo={demo}
        dark={dark}
        onToggleDark={toggleDark}
        onLeaveDemo={() => setDemo(false)}
      />
    );
  }

  return (
    <TooltipProvider>
      <main className="shell">
        <header>
          <a className="wordmark" href="/">
            <Image src="/logo.svg" alt="" width={28} height={28} />
            LogIt
          </a>
          <div className="toolbar">
            <span data-intro="android" className="inline-flex"><AndroidDownload /></span>
            <Hint label={dark ? "Use light theme" : "Use dark theme"}>
              <Button
                variant="ghost"
                size="icon"
                className="theme-toggle"
                aria-label={dark ? "Use light theme" : "Use dark theme"}
                onClick={toggleDark}
              >
                <span data-active={dark}><Moon /></span><span data-active={!dark}><Sun /></span>
              </Button>
            </Hint>
          </div>
        </header>
        <Definition />
        <section className="activity-controls">
          <div className="sr-only">
            <h2>Your activities</h2>
            <p>0 activities · 0 logs today</p>
          </div>
          <Button
            data-intro="add"
            onPointerEnter={prepareSignIn}
            onFocus={prepareSignIn}
            onClick={() => { prepareSignIn(); setAuthOpen(true); }}
          >
            <Plus data-icon="inline-start" />
            Add activity
          </Button>
        </section>
        {!authChecked ? (
          <p role="status">Loading your activities…</p>
        ) : (
          <section className="empty">
            <p>No activities yet. Add an activity to get started.</p>
          </section>
        )}
        {authOpen && (SignInDialog ? (
          <SignInDialog open onOpenChange={setAuthOpen} />
        ) : dialogFailed ? (
          <p role="alert">Couldn’t load sign-in. <button onClick={prepareSignIn}>Try again</button></p>
        ) : (
          <p role="status">Loading sign-in…</p>
        ))}
        <p className="bottom-note">One day at a time.</p>
      </main>
    </TooltipProvider>
  );
}
