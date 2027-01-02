"use client";

import { ThemeToggle } from "@/components/theme-toggle";
import Image from "next/image";
import { useEffect, useState } from "react";
import type { User } from "firebase/auth";
import { ArrowRight, Play } from "lucide-react";
import "./welcome.css";
import { Button } from "@/components/ui/button";
import { AndroidDownload } from "@/components/android-download";
import { TooltipProvider } from "@/components/ui/tooltip";
import { demoHabits } from "@/lib/demo-habits";
import { HabitPreview } from "@/components/habit-preview";
import { useLogItTheme } from "@/lib/use-logit-theme";
import { type Habit } from "./dashboard-shared";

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
  const [baseHabits, setHabits] = useState<Habit[]>(() => props.demo ? demoHabits() : []);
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
  const { dark, toggle: toggleDark } = useLogItTheme();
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
    let active = true;
    let cleanup: (() => void) | undefined;
    void loadAuth().then(([{ auth }, { onAuthStateChanged }]) => {
      if (!active) return;
      cleanup = onAuthStateChanged(auth, (u) => {
        try {
          if (u) sessionStorage.setItem(dashboardHint, "1");
          else sessionStorage.removeItem(dashboardHint);
        } catch { /* Preloading is optional. */ }
        if (u) { setAuthOpen(false); setDemo(false); }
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
      <main className="welcome">
        <header>
          <a className="wordmark" href="/">
            <Image src="/logo.svg" alt="" width={28} height={28} />
            LogIt
          </a>
          <div className="toolbar">
            <AndroidDownload showLabel />
            <a href="https://github.com/wrestle-R/LogIt" aria-label="LogIt on GitHub">
              <svg width="21" height="21" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
                <path d="M8 0a8 8 0 0 0-2.53 15.59c.4.07.55-.17.55-.38v-1.49c-2.23.49-2.7-.95-2.7-.95-.36-.93-.89-1.17-.89-1.17-.73-.5.05-.49.05-.49.81.06 1.23.83 1.23.83.72 1.22 1.88.87 2.34.66.07-.52.28-.87.51-1.07-1.78-.2-3.65-.89-3.65-3.95 0-.87.31-1.59.83-2.15-.09-.2-.36-1.02.07-2.12 0 0 .67-.22 2.2.82a7.6 7.6 0 0 1 4 0c1.53-1.04 2.2-.82 2.2-.82.43 1.1.16 1.92.08 2.12.51.56.82 1.28.82 2.15 0 3.07-1.87 3.74-3.66 3.94.29.25.55.74.55 1.49v2.2c0 .21.14.46.55.38A8 8 0 0 0 8 0Z" />
              </svg>
            </a>
            <ThemeToggle dark={dark} toggle={toggleDark} />
          </div>
        </header>
        <section className="welcome-copy">
          <h1>One day <em>at a time.</em></h1>
          <p>Log your habits, build streaks, and see a year of progress in little squares.</p>
          <div className="welcome-actions">
            <Button onPointerEnter={prepareSignIn} onFocus={prepareSignIn}
              onClick={() => { prepareSignIn(); setAuthOpen(true); }}>
              Get started <ArrowRight />
            </Button>
            <Button variant="outline" onClick={() => setDemo(true)}><Play /> Try demo</Button>
          </div>
        </section>
        <HabitPreview />
        {authOpen && (SignInDialog ? (
          <SignInDialog open onOpenChange={setAuthOpen} />
        ) : dialogFailed ? (
          <p role="alert">Couldn’t load sign-in. <button onClick={prepareSignIn}>Try again</button></p>
        ) : (
          <p role="status">Loading sign-in…</p>
        ))}
      </main>
    </TooltipProvider>
  );
}
