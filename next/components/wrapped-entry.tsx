"use client";

import { Component, lazy, memo, Suspense, useCallback, useEffect, useMemo, useState, type ReactNode } from "react";
import { Dialog } from "radix-ui";
import { ArrowRight } from "lucide-react";
import type { WrappedStory } from "./wrapped";
import { hasWrappedData, releasedWrappedYear, wrappedReplayYear } from "@/lib/wrapped-access";
import styles from "./wrapped-entry.module.css";

type Props = Parameters<typeof WrappedStory>[0];
const viewedInSession = new Set<string>();
const loadStory = () => import("./wrapped").then(module => ({ default: module.WrappedStory }));

function LoadingStory() {
  const [waiting, setWaiting] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setWaiting(true), 300);
    return () => clearTimeout(timer);
  }, []);
  return waiting ? <LoadStatus /> : null;
}

function LoadStatus({ retry }: { retry?: () => void }) {
  return (
    <Dialog.Portal>
      <Dialog.Overlay className={styles.overlay} />
      <Dialog.Content className={styles.loading} {...(!retry && { "aria-describedby": undefined })}>
        <Dialog.Title>{retry ? "Couldn't open Wrapped" : "Opening Wrapped…"}</Dialog.Title>
        {retry && <Dialog.Description>Check your connection and try again.</Dialog.Description>}
        <div className={styles.loadActions}>
          {retry && <button type="button" onClick={retry}>Try again</button>}
          <Dialog.Close>Close</Dialog.Close>
        </div>
      </Dialog.Content>
    </Dialog.Portal>
  );
}

class LoadBoundary extends Component<{ children: ReactNode; retry: () => void }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  render() {
    return this.state.failed ? <LoadStatus retry={this.props.retry} /> : this.props.children;
  }
}

export const Wrapped = memo(function Wrapped({ activities, today, demo, owner, variant = "card", onLaunch }: Omit<Props, "onDone" | "recapYear" | "onReady"> & { owner: string; variant?: "card" | "settings"; onLaunch?: () => void }) {
  const [open, setOpen] = useState(false);
  const [openedYear, setOpenedYear] = useState<number>();
  const [attempt, setAttempt] = useState(0);
  const [readyStory, setReadyStory] = useState<typeof WrappedStory>();
  const Story = useMemo(() => readyStory ?? lazy(loadStory), [attempt, readyStory]);
  const [seen, setSeen] = useState<{ key: string; value: boolean }>();
  const released = releasedWrappedYear(today);
  const replayYear = useMemo(() => variant === "settings" ? wrappedReplayYear(activities, today) : null, [activities, today, variant]);
  const year = replayYear ?? released;
  const viewingYear = open ? openedYear ?? year : year;
  const key = `logit-wrapped-seen:${owner}:${viewingYear}`;
  const available = useMemo(() => hasWrappedData(activities, year, today), [activities, year, today]);
  const canLaunch = available && (variant === "settings" || (seen?.key === key && !seen.value));
  const warmStory = useCallback(() => {
    // Warm the story only when an entry point is displayed. A failed preload
    // leaves the normal open, error and retry paths available.
    if (!canLaunch || open || readyStory) return;
    loadStory().then(module => {
      setReadyStory(() => module.default);
    }, () => {});
  }, [canLaunch, open, readyStory]);
  useEffect(() => {
    if (!canLaunch || open || readyStory) return;
    let active = true;
    const start = () => {
      if (!active) return;
      loadStory().then(module => {
        if (active) setReadyStory(() => module.default);
      }, () => {});
    };
    const idle = typeof window.requestIdleCallback === "function";
    const handle = idle
      ? window.requestIdleCallback(start, { timeout: 2000 })
      : window.setTimeout(start, 1500);
    return () => {
      active = false;
      if (idle) window.cancelIdleCallback(handle);
      else window.clearTimeout(handle);
    };
  }, [canLaunch, open, readyStory]);
  useEffect(() => {
    const update = () => {
      let viewed = viewedInSession.has(key);
      try { viewed ||= localStorage.getItem(key) === "1"; } catch { /* The in-memory set still covers this session. */ }
      setSeen({ key, value: viewed });
    };
    update();
    window.addEventListener("storage", update);
    window.addEventListener("logit-wrapped-seen", update);
    return () => { window.removeEventListener("storage", update); window.removeEventListener("logit-wrapped-seen", update); };
  }, [key]);
  const markViewed = useCallback(() => {
    viewedInSession.add(key);
    setSeen({ key, value: true });
    try { localStorage.setItem(key, "1"); } catch { /* Keep the session state when storage is unavailable. */ }
    window.dispatchEvent(new Event("logit-wrapped-seen"));
  }, [key]);
  const close = () => {
    setOpen(false);
    if (variant === "card" && seen?.key === key && seen.value) {
      requestAnimationFrame(() => document.querySelector<HTMLButtonElement>('button[aria-label="Settings"]')?.focus());
    }
  };
  if (!available) return variant === "settings" ? <p className="dev-muted">{today.slice(5) < "12-25" ? `Your ${today.slice(0, 4)} Wrapped opens December 25.` : "Log activities to build your Wrapped."}</p> : null;
  if (variant === "card" && !open && (seen?.key !== key || seen.value)) return null;
  return <Dialog.Root open={open} onOpenChange={next => {
    if (next) {
      setAttempt(value => value + 1);
      setOpenedYear(year);
      setOpen(true);
      onLaunch?.();
    } else close();
  }}>
    <Dialog.Trigger
      className={variant === "card" ? styles.launch : styles.settingsReplay}
      onPointerEnter={warmStory}
      onFocus={warmStory}
    >
      {variant === "card" && <span className={styles.launchMark} aria-hidden>{Array.from({ length: 9 }, (_, i) => <i key={i} />)}</span>}
      <span><strong>{variant === "settings" ? `Replay ${year} Wrapped` : `Your ${year} Wrapped`}</strong>{variant === "card" && <small>Your year. One story.</small>}</span>
      <ArrowRight size={20} aria-hidden />
    </Dialog.Trigger>
    {open && <LoadBoundary key={attempt} retry={() => setAttempt(value => value + 1)}><Suspense fallback={<LoadingStory />}>
      <Story activities={activities} today={today} demo={demo} recapYear={viewingYear} onDone={close} onReady={markViewed} />
    </Suspense></LoadBoundary>}
  </Dialog.Root>;
});
