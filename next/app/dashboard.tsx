"use client";

import Image from "next/image";
import dynamic from "next/dynamic";
import { useEffect, useState } from "react";
import type { User } from "firebase/auth";
import { Plus, Moon, Sun } from "lucide-react";
import { Button } from "@/components/ui/button";
import { AndroidDownload } from "@/components/android-download";
import { TooltipProvider } from "@/components/ui/tooltip";
import { Definition, Hint } from "./dashboard-shared";

const SignInDialog = dynamic(
  () => import("./sign-in-dialog").then((m) => ({ default: m.SignInDialog })),
  { ssr: false },
);

const SignedInDashboard = dynamic(
  () => import("./dashboard-signed-in").then((m) => ({ default: m.SignedInDashboard })),
  {
    ssr: false,
    loading: () => (
      <main className="shell">
        <p role="status">Loading your activities…</p>
      </main>
    ),
  },
);

export default function Dashboard() {
  const [user, setUser] = useState<User | null>(null);
  const [demo, setDemo] = useState(false);
  const [authChecked, setAuthChecked] = useState(false);
  const [dark, setDark] = useState(true);
  const [authOpen, setAuthOpen] = useState(false);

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
    void Promise.all([
      import("@/lib/firebase-auth"),
      import("firebase/auth"),
    ]).then(([{ auth }, { onAuthStateChanged }]) => {
      if (!active) return;
      cleanup = onAuthStateChanged(auth, (u) => {
        if (u) {
          // Start the signed-in dashboard bundle as soon as Auth resolves, before React renders it.
          void import("./dashboard-signed-in");
          // Warm Firestore in parallel with the signed-in dashboard chunk.
          void import("@/lib/firebase-db");
          setAuthOpen(false);
        }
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
    const register = () => {
      void navigator.serviceWorker
        .register("/sw.js")
        .then(async (reg) => {
          await navigator.serviceWorker.ready;
          const resources = performance
            .getEntriesByType("resource")
            .map((x) => x.name)
            .filter((x) => x.startsWith(location.origin + "/_next/static/"));
          (reg.active || reg.waiting)?.postMessage({
            type: "CACHE_ASSETS",
            resources,
          });
        })
        .catch(() => {});
    };
    if (typeof window.requestIdleCallback === "function") {
      const idle = window.requestIdleCallback(register);
      return () => window.cancelIdleCallback(idle);
    }
    const timer = globalThis.setTimeout(register, 1000);
    return () => clearTimeout(timer);
  }, []);

  function toggleDark() {
    const nextDark = !dark;
    setDark(nextDark);
    localStorage.setItem("logit-theme", nextDark ? "dark" : "light");
  }

  if (user || demo) {
    return (
      <SignedInDashboard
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
            onClick={() => setAuthOpen(true)}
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
        {authOpen && <SignInDialog open={authOpen} onOpenChange={setAuthOpen} />}
        <p className="bottom-note">One day at a time.</p>
      </main>
    </TooltipProvider>
  );
}
