"use client";

import "./ledger.css";
import { ThemeToggle } from "@/components/theme-toggle";
import Image from "next/image";
import dynamic from "next/dynamic";
import { Fragment, memo, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { signOut, type User } from "firebase/auth";
import {
  addDoc,
  collection,
  doc,
  runTransaction,
  serverTimestamp,
  updateDoc,
  writeBatch,
} from "firebase/firestore";
import { ArrowLeft, ChartColumn, LogOut, Plus, GripVertical, Pencil, Undo2, Redo2 } from "lucide-react";
import { checkOpenTabReminders, setBrowserReminders, watchPushReminderTimeZone } from "@/lib/reminder-browser";
import { archiveActivity, archiveProblem, noLongerActive } from "@/lib/activity-archive";
import { auth } from "@/lib/firebase-auth";
import { db } from "@/lib/firebase-db";
import { count, total, dayKey, change, streak, shiftDay, dayRange, monday, goalProgress, leastUsedColour, getCompletionSet } from "@/lib/model.mjs";
import { Button } from "@/components/ui/button";
import { SkeuoButton } from "@/components/ui/skeuo-button";
import { DeveloperSettings } from "@/components/developer/settings";
import { AndroidDownload } from "@/components/android-download";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Badge } from "@/components/ui/badge";
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
  DialogFooter,
} from "@/components/ui/dialog";
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Toaster } from "@/components/ui/sonner";
import { TooltipProvider } from "@/components/ui/tooltip";
import { Field, FieldLabel } from "@/components/ui/field";
import { toast } from "sonner";
import {
  enqueue,
  queued,
  reconcilePending,
  project,
  flush,
  type PendingLog,
} from "@/lib/offline";
import {
  DndContext,
  PointerSensor,
  KeyboardSensor,
  useSensor,
  useSensors,
  closestCenter,
} from "@dnd-kit/core";
import {
  SortableContext,
  useSortable,
  verticalListSortingStrategy,
  sortableKeyboardCoordinates,
} from "@dnd-kit/sortable";
import { CSS } from "@dnd-kit/utilities";
import { Definition, Hint, names, palette, type Goal, type Habit } from "./dashboard-shared";
import { StatisticsRequestTracker, createCachedLoader } from "@/lib/statistics-request";

type StatisticsViewComponent = typeof import("@/components/statistics").Statistics;
const statisticsLoader = createCachedLoader<StatisticsViewComponent>(() =>
  import("@/components/statistics").then((m) => m.Statistics),
);
const loadStatistics = () => statisticsLoader.load();
type TotalableHabit = { completions: string[]; dailyCounts?: Record<string, number> };
const habitTotalCache = new WeakMap<TotalableHabit, number>();
const getCachedTotal = (habit: TotalableHabit): number => {
  const cached = habitTotalCache.get(habit);
  if (cached !== undefined) return cached;
  const value = total(habit);
  habitTotalCache.set(habit, value);
  return value;
};
const Introduction = dynamic(() => import("@/components/introduction").then((m) => ({ default: m.Introduction })), { ssr: false });
const Wrapped = dynamic(() => import("@/components/wrapped-entry").then((m) => ({ default: m.Wrapped })), { ssr: false });

function msUntilNextMinuteOrMidnight() {
  const now = new Date();
  const midnight = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1);
  return Math.max(1_000, Math.min(60_000, midnight.getTime() - now.getTime() + 50));
}

type HeatmapDayInfo = {
  keys: string[];
  visibleCount: number;
  yesterday: string;
};

const heatmapDayCache = new Map<string, HeatmapDayInfo>();
function getHeatmapDays(today: string, visibleWeeks: number): HeatmapDayInfo {
  const cacheKey = `${today}:${visibleWeeks}`;
  const cached = heatmapDayCache.get(cacheKey);
  if (cached) return cached;
  const start = shiftDay(monday(today), -(visibleWeeks - 1) * 7);
  const keys = dayRange(start, visibleWeeks * 7);
  let visibleCount = keys.length;
  while (visibleCount > 0 && keys[visibleCount - 1] > today) visibleCount--;
  const info: HeatmapDayInfo = { keys, visibleCount, yesterday: shiftDay(today, -1) };
  if (heatmapDayCache.size >= 32) heatmapDayCache.clear();
  heatmapDayCache.set(cacheKey, info);
  return info;
}

const resizeCallbacks = new WeakMap<Element, (width: number) => void>();
let sharedResizeObserver: ResizeObserver | null = null;
function observeResize(el: Element, cb: (width: number) => void) {
  resizeCallbacks.set(el, cb);
  if (!sharedResizeObserver) {
    sharedResizeObserver = new ResizeObserver((entries) => {
      for (const entry of entries) {
        resizeCallbacks.get(entry.target)?.(entry.contentRect.width);
      }
    });
  }
  sharedResizeObserver.observe(el);
  return () => {
    resizeCallbacks.delete(el);
    sharedResizeObserver?.unobserve(el);
  };
}

function cellCount(
  daily: Record<string, number> | undefined,
  completionSet: Set<string> | null,
  key: string,
) {
  const n = daily && Object.hasOwn(daily, key) ? Number(daily[key] || 0) : 0;
  if (n >= 1 || Number.isNaN(n)) return n;
  return Math.max(0, n, completionSet?.has(key) ? 1 : 0);
}

const colorLabels = names.map((name, i) => (
  <Fragment key={name}>
    <span className="swatch" style={{ background: palette[i] }} />
    {name}
  </Fragment>
));

const colorSelectContent = (
  <SelectContent>
    <SelectGroup>
      {colorLabels.map((label, i) => (
        <SelectItem key={names[i]} value={String(i)}>
          {label}
        </SelectItem>
      ))}
    </SelectGroup>
  </SelectContent>
);

const historyWeekContent = (
  <SelectContent>
    <SelectGroup>
      {[4, 8, 16, 19, 26, 52].map((n) => (
        <SelectItem key={n} value={String(n)}>
          {n} weeks
        </SelectItem>
      ))}
    </SelectGroup>
  </SelectContent>
);

const DRAG_HANDLE_STYLE = { touchAction: "none" } as const;

let spanTemplates: HTMLSpanElement[] | null = null;
let hiddenSpanTemplate: HTMLSpanElement | null = null;
function initSpanTemplates() {
  if (spanTemplates && hiddenSpanTemplate) return;
  const base = document.createElement("span");
  spanTemplates = [base];
  for (let level = 1; level <= 5; level++) {
    const el = base.cloneNode(false) as HTMLSpanElement;
    el.setAttribute("data-l", String(level));
    spanTemplates.push(el);
  }
  const hidden = base.cloneNode(false) as HTMLSpanElement;
  hidden.setAttribute("data-h", "");
  hiddenSpanTemplate = hidden;
}

function createHeatmapSpan(
  key: string,
  hidden: boolean,
  daily: Record<string, number> | undefined,
  completionSet: Set<string> | null,
  binary: boolean,
): HTMLSpanElement {
  if (hidden) return hiddenSpanTemplate!.cloneNode(false) as HTMLSpanElement;
  const n = cellCount(daily, completionSet, key);
  if (!n) return spanTemplates![0].cloneNode(false) as HTMLSpanElement;
  const level = binary || n >= 5 ? 5 : Number.isInteger(n) ? n : undefined;
  const span = spanTemplates![level ?? 5].cloneNode(false) as HTMLSpanElement;
  if (level === undefined) {
    span.style.opacity = String(Math.min(1, 0.25 + n * 0.18));
  }
  return span;
}

function updateHeatmapSpan(
  span: HTMLSpanElement,
  key: string,
  hidden: boolean,
  daily: Record<string, number> | undefined,
  completionSet: Set<string> | null,
  binary: boolean,
) {
  if (hidden) {
    if (!span.hasAttribute("data-h")) span.setAttribute("data-h", "");
    if (span.hasAttribute("data-l")) span.removeAttribute("data-l");
    if (span.style.opacity) span.style.opacity = "";
    return;
  }
  if (span.hasAttribute("data-h")) span.removeAttribute("data-h");
  const n = cellCount(daily, completionSet, key);
  if (!n) {
    if (span.hasAttribute("data-l")) span.removeAttribute("data-l");
    if (span.style.opacity) span.style.opacity = "";
    return;
  }
  const level = binary || n >= 5 ? 5 : Number.isInteger(n) ? n : undefined;
  const levelStr = String(level ?? 5);
  if (span.getAttribute("data-l") !== levelStr) span.setAttribute("data-l", levelStr);
  if (level === undefined) {
    span.style.opacity = String(Math.min(1, 0.25 + n * 0.18));
  } else if (span.style.opacity) {
    span.style.opacity = "";
  }
}

type HeatmapGridState = {
  keys: string[];
  visibleCount: number;
  daily: Record<string, number> | undefined;
  completionSet: Set<string> | null;
  binary: boolean;
  spans: HTMLSpanElement[];
  shownCount: number;
};

const Heatmap = memo(function Heatmap({
  habit,
  weeks,
  today,
  gradient,
  onLog,
}: {
  habit: Habit;
  weeks: number;
  today: string;
  gradient: boolean;
  onLog: (habit: Habit) => void;
}) {
  const viewport = useRef<HTMLDivElement>(null);
  const gridRef = useRef<HTMLDivElement>(null);
  const gridStateRef = useRef<HeatmapGridState | null>(null);
  const press = useRef<{ x: number; y: number; id: number; timer: number } | null>(null);
  const lastTouch = useRef<{ time: number; x: number; y: number } | null>(null);
  function cancelPress() {
    if (press.current) window.clearTimeout(press.current.timer);
    press.current = null;
  }
  const [historyOverflows, setHistoryOverflows] = useState(false);
  useEffect(() => cancelPress, []);

  const completionSet = useMemo(
    () => getCompletionSet(habit.completions),
    [habit.completions],
  );
  const binary = useMemo(() => {
    const ops = habit.logOps;
    if (!ops) return false;
    for (const id in ops) {
      if (Object.hasOwn(ops, id) && id.startsWith("auto-")) return true;
    }
    return false;
  }, [habit.logOps]);
  const fullDayInfo = useMemo(() => getHeatmapDays(today, 52), [today]);

  const daily = habit.dailyCounts;
  const colorIndex = habit.color || 0;
  const color = palette[colorIndex] || palette[0];
  const heatmapStyle = useMemo(
    () =>
      ({
        gridTemplateColumns: `repeat(${weeks},14px)`,
        "--hm-bg":
          gradient && !binary
            ? `linear-gradient(135deg, ${color},${palette[(colorIndex + 1) % 10]})`
            : color,
      }) as CSSProperties,
    [weeks, gradient, binary, color, colorIndex],
  );

  useLayoutEffect(() => {
    const grid = gridRef.current;
    if (!grid) return;
    if (viewport.current?.hasAttribute("title")) viewport.current.removeAttribute("title");
    const { keys, visibleCount } = fullDayInfo;
    const totalLen = keys.length;
    const nextShown = weeks * 7;
    const prev = gridStateRef.current;

    if (!prev || prev.keys !== keys) {
      initSpanTemplates();
      const spans = new Array<HTMLSpanElement>(totalLen);
      const startIdx = totalLen - nextShown;
      const frag = document.createDocumentFragment();
      for (let i = 0; i < totalLen; i++) {
        const span = createHeatmapSpan(keys[i], i >= visibleCount, daily, completionSet, binary);
        spans[i] = span;
        if (i >= startIdx) frag.appendChild(span);
      }
      grid.replaceChildren(frag);
      gridStateRef.current = {
        keys,
        visibleCount,
        daily,
        completionSet,
        binary,
        spans,
        shownCount: nextShown,
      };
      return;
    }

    const { spans } = prev;
    if (prev.daily !== daily || prev.completionSet !== completionSet || prev.binary !== binary) {
      const checkBinary = prev.binary !== binary;
      for (let i = 0; i < visibleCount; i++) {
        const key = keys[i];
        const nextCount = cellCount(daily, completionSet, key);
        if (checkBinary || nextCount !== cellCount(prev.daily, prev.completionSet, key)) {
          updateHeatmapSpan(spans[i], key, false, daily, completionSet, binary);
        }
      }
      prev.daily = daily;
      prev.completionSet = completionSet;
      prev.binary = binary;
    }

    const prevShown = prev.shownCount;
    if (nextShown < prevShown) {
      const removeCount = prevShown - nextShown;
      const range = document.createRange();
      range.setStartBefore(grid.firstChild!);
      range.setEndBefore(grid.children[removeCount]!);
      range.deleteContents();
      prev.shownCount = nextShown;
    } else if (nextShown > prevShown) {
      const frag = document.createDocumentFragment();
      const from = totalLen - nextShown;
      const to = totalLen - prevShown;
      for (let i = from; i < to; i++) frag.appendChild(spans[i]);
      grid.prepend(frag);
      prev.shownCount = nextShown;
    }
  }, [fullDayInfo, weeks, daily, completionSet, binary]);

  useLayoutEffect(() => {
    const node = viewport.current;
    if (!node) return;
    let lastWidth = 0;
    const alignLatest = (width: number) => {
      if (width <= 0 || width === lastWidth) return;
      lastWidth = width;
      const end = node.scrollWidth - node.clientWidth;
      node.scrollLeft = end;
      node.toggleAttribute("data-older-history", node.scrollLeft > 0);
      setHistoryOverflows(end > 0);
    };
    alignLatest(node.clientWidth);
    return observeResize(node, alignLatest);
  }, [weeks]);

  return (
    <div className="heatmap-history">
      <div
        ref={viewport}
        className="heatmap-fit"
        role="button"
        tabIndex={0}
        onScroll={({ currentTarget }) => {
          currentTarget.toggleAttribute("data-older-history", currentTarget.scrollLeft > 0);
        }}
        onDoubleClick={() => {
          if (Date.now() - (lastTouch.current?.time ?? 0) > 500) onLog(habit);
        }}
        onClick={(event) => {
          // Assistive technology activates role="button" with a detail=0 click.
          if (event.detail === 0) onLog(habit);
        }}
        onPointerDown={(event) => {
          if (!event.isPrimary || event.button !== 0) return;
          cancelPress();
          press.current = {
            id: event.pointerId, x: event.clientX, y: event.clientY,
            timer: window.setTimeout(() => {
              cancelPress();
              lastTouch.current = null;
              onLog(habit);
            }, 550),
          };
        }}
        onPointerMove={(event) => {
          const gesture = press.current;
          if (gesture && Math.hypot(event.clientX - gesture.x, event.clientY - gesture.y) > 10) cancelPress();
        }}
        onPointerUp={(event) => {
          const gesture = press.current;
          if (!gesture || gesture.id !== event.pointerId) return;
          cancelPress();
          if (event.pointerType !== "touch") return;
          const time = Date.now();
          const previous = lastTouch.current;
          if (previous && time - previous.time < 350 &&
              Math.hypot(previous.x - event.clientX, previous.y - event.clientY) <= 24) {
            lastTouch.current = null;
            onLog(habit);
          } else {
            lastTouch.current = { time, x: event.clientX, y: event.clientY };
          }
        }}
        onPointerLeave={() => {
          cancelPress();
          if (viewport.current?.hasAttribute("title")) viewport.current.removeAttribute("title");
        }}
        onPointerCancel={cancelPress}
        onMouseMove={(event) => {
          const grid = gridRef.current;
          const node = viewport.current;
          const state = gridStateRef.current;
          if (!grid || !node || !state) return;
          const rect = grid.getBoundingClientRect();
          const dx = event.clientX - rect.left;
          const dy = event.clientY - rect.top;
          const col = Math.floor(dx / 17);
          const row = Math.floor(dy / 17);
          const inCell =
            col >= 0 &&
            col < weeks &&
            row >= 0 &&
            row < 7 &&
            dx - col * 17 < 14 &&
            dy - row * 17 < 14;
          const idx = inCell ? state.spans.length - state.shownCount + col * 7 + row : -1;
          const title =
            idx >= 0 && idx < state.visibleCount
              ? `${state.keys[idx]}: ${cellCount(state.daily, state.completionSet, state.keys[idx])} logs`
              : "";
          if (title) {
            if (node.getAttribute("title") !== title) node.setAttribute("title", title);
          } else if (node.hasAttribute("title")) {
            node.removeAttribute("title");
          }
        }}
        onContextMenu={(event) => event.preventDefault()}
        onKeyDown={(event) => {
          if (historyOverflows && (event.key === "ArrowLeft" || event.key === "ArrowRight")) {
            event.preventDefault();
            event.currentTarget.scrollBy({ left: event.key === "ArrowLeft" ? -119 : 119 });
            return;
          }
          if (event.repeat || (event.key !== "Enter" && event.key !== " ")) return;
          event.preventDefault();
          onLog(habit);
        }}
        aria-label={`Log ${habit.name}. ${habit.name}, ${weeks} weeks of history. ${cellCount(daily, completionSet, today)} today, ${cellCount(daily, completionSet, fullDayInfo.yesterday)} yesterday.`}
        aria-description={`Double-click or double-tap to log. Press Enter or Space to log.${historyOverflows ? " Scroll or use the Left and Right arrow keys to browse history." : ""}`}
      >
        <div ref={gridRef} className="heatmap" style={heatmapStyle} />
      </div>
      {historyOverflows && <p className="history-scroll-hint" aria-hidden="true">Scroll for older dates</p>}
    </div>
  );
}, (prev, next) =>
  prev.weeks === next.weeks &&
  prev.today === next.today &&
  prev.gradient === next.gradient &&
  prev.onLog === next.onLog &&
  prev.habit.id === next.habit.id &&
  prev.habit.name === next.habit.name &&
  prev.habit.color === next.habit.color &&
  prev.habit.completions === next.habit.completions &&
  prev.habit.dailyCounts === next.habit.dailyCounts &&
  prev.habit.logOps === next.habit.logOps
);

const ActivityFooter = memo(function ActivityFooter({
  habit,
  todayCount,
  currentStreak,
  bestStreak,
  totalLogs,
  undoDisabled,
  hasRedo,
  onOpenLog,
  onMoveHistory,
  onColor,
}: {
  habit: Habit;
  todayCount: number;
  currentStreak: number;
  bestStreak: number;
  totalLogs: number;
  undoDisabled: boolean;
  hasRedo: boolean;
  onOpenLog: (habit: Habit, past: boolean) => void;
  onMoveHistory: (habit: Habit, direction: "undo" | "redo") => void;
  onColor: (habit: Habit, value: string) => void;
}) {
  // Radix mounts closed options in a fragment. Focus prepares them for typeahead.
  const [colorOptionsReady, setColorOptionsReady] = useState(false);
  const color = habit.color || 0;
  return (
    <footer>
      <div className="toolbar">
        <Button variant="ghost" size="sm" onClick={() => onOpenLog(habit, true)}>Add for yesterday</Button>
        <div className="log-history" data-intro="log-history">
          <Button variant="ghost" size="icon" aria-label="Undo" title="Undo" disabled={undoDisabled}
            onClick={() => onMoveHistory(habit, "undo")}><Undo2 /></Button>
          <Button variant="ghost" size="icon" aria-label="Redo" title="Redo" disabled={!hasRedo}
            onClick={() => onMoveHistory(habit, "redo")}><Redo2 /></Button>
        </div>
        <SkeuoButton className={`log-action ${todayCount > 0 ? "is-logged" : ""}`} onClick={() => onOpenLog(habit, false)}><Plus /> {todayCount > 0 ? "Log again" : "Log today"}</SkeuoButton>
      </div>
      <div className="activity-details">
        <p className="activity-stats">
          <span>Streak <b>{currentStreak}d</b></span>
          <span>Best <b>{bestStreak}d</b></span>
          <span>Logs <b>{totalLogs}</b></span>
        </p>
        <Select
          value={String(color)}
          onOpenChange={() => setColorOptionsReady(true)}
          onValueChange={(v) => onColor(habit, v)}
        >
          <SelectTrigger
            onFocus={() => setColorOptionsReady(true)}
            aria-label={`Colour for ${habit.name}`}
          >
            <SelectValue>{colorLabels[color]}</SelectValue>
          </SelectTrigger>
          {colorOptionsReady && colorSelectContent}
        </Select>
      </div>
    </footer>
  );
});

const ActivityHeading = memo(function ActivityHeading({
  habit,
  progress,
  todayCount,
  onEdit,
  dragAttributes,
  dragListeners,
}: {
  habit: Habit;
  progress: ReturnType<typeof goalProgress>;
  todayCount: number;
  onEdit: (habit: Habit, trigger: HTMLButtonElement) => void;
  dragAttributes: ReturnType<typeof useSortable>["attributes"];
  dragListeners: ReturnType<typeof useSortable>["listeners"];
}) {
  return (
    <div className="activity-heading">
      <div>
        <h3><i aria-hidden style={{ background: palette[habit.color || 0] }} />{habit.name}</h3>
        {progress && <p>{progress.logged} of {progress.target} {progress.period === "daily" ? "today" : "this week"}</p>}
      </div>
      <div className="toolbar">
        <Button data-intro="goal" variant="ghost" size="icon" onClick={(event) => {
          onEdit(habit, event.currentTarget);
        }} aria-label={`Edit ${habit.name}`} title="Edit activity">
          <Pencil />
        </Button>
        <Badge variant="secondary">
          {todayCount} today
        </Badge>
        <Hint label="Drag to reorder">
          <Button
            variant="ghost"
            size="icon"
            {...dragAttributes}
            {...dragListeners}
            style={DRAG_HANDLE_STYLE}
            aria-label={`Drag ${habit.name} to reorder`}
          >
            <GripVertical />
          </Button>
        </Hint>
      </div>
    </div>
  );
});

const SortableActivity = memo(function SortableActivity({
  habit,
  today,
  weeks,
  gradient,
  undoDay,
  hasRedo,
  onEdit,
  onOpenLog,
  onHeatmapLog,
  onMoveHistory,
  onColor,
}: {
  habit: Habit;
  today: string;
  weeks: number;
  gradient: boolean;
  undoDay: string;
  hasRedo: boolean;
  onEdit: (habit: Habit, trigger: HTMLButtonElement) => void;
  onOpenLog: (habit: Habit, past: boolean) => void;
  onHeatmapLog: (habit: Habit) => void;
  onMoveHistory: (habit: Habit, direction: "undo" | "redo") => void;
  onColor: (habit: Habit, value: string) => void;
}) {
  const sort = useSortable({ id: habit.id });
  const stats = useMemo(() => {
    const todayCount = count(habit, today);
    const currentStreak = streak(habit, today);
    return {
      todayCount,
      currentStreak,
      bestStreak: Math.max(habit.longestStreak || 0, currentStreak),
      totalLogs: getCachedTotal(habit),
      progress: goalProgress(habit, today),
    };
  }, [habit, today]);
  const undoDisabled = !undoDay || count(habit, undoDay) < 1;
  const transform = CSS.Transform.toString(sort.transform);
  const articleStyle = useMemo(
    () => ({
      transform,
      transition: sort.transition,
      opacity: sort.isDragging ? 0.7 : 1,
    }),
    [transform, sort.transition, sort.isDragging],
  );

  return (
    <article
      ref={sort.setNodeRef}
      className="activity"
      style={articleStyle}
    >
      <ActivityHeading
        habit={habit}
        progress={stats.progress}
        todayCount={stats.todayCount}
        onEdit={onEdit}
        dragAttributes={sort.attributes}
        dragListeners={sort.listeners}
      />
      <div className="graph-area">
        <Heatmap
          habit={habit}
          weeks={weeks}
          today={today}
          gradient={gradient}
          onLog={onHeatmapLog}
        />
      </div>
      <ActivityFooter
        habit={habit}
        todayCount={stats.todayCount}
        currentStreak={stats.currentStreak}
        bestStreak={stats.bestStreak}
        totalLogs={stats.totalLogs}
        undoDisabled={undoDisabled}
        hasRedo={hasRedo}
        onOpenLog={onOpenLog}
        onMoveHistory={onMoveHistory}
        onColor={onColor}
      />
    </article>
  );
});

const pointerOptions = { activationConstraint: { distance: 7 } };
const keyboardOptions = { coordinateGetter: sortableKeyboardCoordinates };

export function SignedInDashboard({
  user,
  demo,
  dark,
  onToggleDark,
  onLeaveDemo,
  baseHabits,
  setHabits,
  loaded,
  snapshotStatus,
  syncError,
  setSyncError,
}: {
  user: User | null;
  demo: boolean;
  dark: boolean;
  onToggleDark: React.MouseEventHandler<HTMLButtonElement>;
  onLeaveDemo: () => void;
  baseHabits: Habit[];
  setHabits: React.Dispatch<React.SetStateAction<Habit[]>>;
  loaded: boolean;
  snapshotStatus: string;
  syncError: string;
  setSyncError: (message: string) => void;
}) {
  const sensors = useSensors(
    useSensor(PointerSensor, pointerOptions),
    useSensor(KeyboardSensor, keyboardOptions),
  );
  const [weeks, setWeeks] = useState("52"),
    [gradient, setGradient] = useState(false),
    [adding, setAdding] = useState(false),
    [name, setName] = useState(""),
    [confirm, setConfirm] = useState<Habit | null>(null),
    [busy, setBusy] = useState(false);

  const [logDay, setLogDay] = useState("");
  const [today, setToday] = useState(() => dayKey());
  const [archiveError, setArchiveError] = useState("");
  const [deleteTarget, setDeleteTarget] = useState<Habit | null>(null);
  const activityEditorTrigger = useRef<HTMLButtonElement | null>(null);
  const addActivityTrigger = useRef<HTMLButtonElement>(null);
  const statsTrigger = useRef<HTMLButtonElement>(null);
  const deleting = useRef(new Map<string, Set<string>>());
  const [archiving, setArchiving] = useState<ReadonlySet<string>>(new Set());
  const [editing, setEditing] = useState<Habit | null>(null);
  const [period, setPeriod] = useState<"none" | Goal["period"]>("none");
  const [target, setTarget] = useState("1");
  const [statsOpen, setStatsOpen] = useState(false);
  const [StatisticsView, setStatisticsView] = useState<StatisticsViewComponent | null>(null);
  const [statsLoading, setStatsLoading] = useState(false);
  const [statsLoadError, setStatsLoadError] = useState(false);
  const [statisticsRequest] = useState(() => new StatisticsRequestTracker());
  const statisticsIdentity = `${demo ? "demo" : user?.uid ?? "guest"}`;
  const previousStatisticsIdentity = useRef(statisticsIdentity);
  const [introductionOwner, setIntroductionOwner] = useState<string | null>(null);
  const introductionKey = user ? "logit-introduction:" + user.uid : null;
  useLayoutEffect(() => {
    if (previousStatisticsIdentity.current !== statisticsIdentity) {
      previousStatisticsIdentity.current = statisticsIdentity;
      statisticsRequest.invalidate();
      setStatsOpen(false);
      setStatsLoading(false);
      setStatsLoadError(false);
    }
    return () => {
      statisticsRequest.invalidate();
    };
  }, [statisticsIdentity, statisticsRequest]);

  function requestStatistics() {
    setStatsLoadError(false);
    const ready = StatisticsView ?? statisticsLoader.get();
    if (ready) {
      if (!StatisticsView) setStatisticsView(() => ready);
      setStatsLoading(false);
      setStatsOpen(true);
      return;
    }
    setStatsOpen(true);
    const requestId = statisticsRequest.begin();
    setStatsLoading(true);
    void loadStatistics().then(
      (component) => {
        if (!statisticsRequest.isCurrent(requestId)) return;
        setStatisticsView(() => component);
        setStatsLoading(false);
      },
      () => {
        if (!statisticsRequest.isCurrent(requestId)) return;
        setStatsLoading(false);
        setStatsLoadError(true);
      },
    );
  }

  function closeStatistics() {
    statisticsRequest.invalidate();
    setStatsLoading(false);
    setStatsOpen(false);
    requestAnimationFrame(() => statsTrigger.current?.focus());
  }

  useEffect(() => {
    if (!loaded) return;
    const id = window.setTimeout(() => void loadStatistics().catch(() => {}), 500);
    return () => window.clearTimeout(id);
  }, [loaded]);
  useEffect(() => {
    if (!introductionKey || !loaded) return;
    let completed = false;
    try { completed = localStorage.getItem(introductionKey) === "done"; } catch {}
    if (!completed) setIntroductionOwner(introductionKey);
  }, [introductionKey, loaded]);

  function finishIntroduction() {
    if (introductionKey) {
      try { localStorage.setItem(introductionKey, "done"); } catch {}
    }
    setIntroductionOwner(null);
  }
  const [remindersOpen, setRemindersOpen] = useState(false);
  const [remindersOn, setRemindersOn] = useState(false);
  const [remindersBusy, setRemindersBusy] = useState(false);
  const [reminderMode, setReminderMode] = useState("off");
  const [pastLog, setPastLog] = useState(false);
  type LogHistory = { undo: Record<string, string[]>; redo: Record<string, { day: string; id: string }[]> };
  const [history, setHistory] = useState<LogHistory>({ undo: {}, redo: {} });
  const undoKey = !demo && user ? "logit-undo:" + user.uid : null;
  useEffect(() => {
    try {
      const saved = undoKey ? JSON.parse(localStorage.getItem(undoKey) || "{}") : {};
      setHistory(saved.undo && saved.redo ? saved : { undo: saved, redo: {} });
    } catch {
      setHistory({ undo: {}, redo: {} });
    }
  }, [undoKey]);
  function rememberHistory(next: LogHistory) {
    setHistory(next);
    if (undoKey) {
      try { localStorage.setItem(undoKey, JSON.stringify(next)); } catch {}
    }
  }
  const validTarget = period === "none" || /^\d+$/.test(target) && Number(target) >= 1 && Number(target) <= 999;
  const openLog = useCallback((habit: Habit, past: boolean, startToday = false) => {
    toast.dismiss("log-feedback");
    setLogDay(past && !startToday ? shiftDay(dayKey(), -1) : dayKey());
    setPastLog(past);
    setConfirm(habit);
  }, []);
  const handleHeatmapLog = useCallback((habit: Habit) => openLog(habit, true, true), [openLog]);
  function openGoal(habit: Habit | null) {
    toast.dismiss("log-feedback");
    setEditing(habit);
    setName(habit?.name || "");
    setPeriod(habit?.goal?.period || "none");
    setTarget(String(habit?.goal?.target || 1));
    setAdding(true);
  }
  const handleEdit = useCallback((habit: Habit, trigger: HTMLButtonElement) => {
    activityEditorTrigger.current = trigger;
    openGoal(habit);
  }, []);

  // A persistent snapshot can arrive before this view mounts. Project queued edits
  // on that first render as well as on later snapshots.
  const [pending, setPending] = useState<PendingLog[]>(() =>
    loaded && user && !demo ? queued(user.uid) : [],
  );
  const latestHabits = useRef(baseHabits);
  const refreshPending = useCallback((owner: string, queue = queued(owner)) => {
    const snapshot = latestHabits.current;
    setPending((previous) => reconcilePending(owner, previous, queue, snapshot));
  }, []);
  useLayoutEffect(() => {
    latestHabits.current = baseHabits;
    if (pending.length && user) refreshPending(user.uid);
  }, [baseHabits, pending.length, user, refreshPending]);
  const actionLock = useRef(false);
  const habits = useMemo(() => {
    return demo ? baseHabits : project(baseHabits, pending);
  }, [baseHabits, pending, demo]);
  const prevHabitIds = useRef<string[]>([]);
  const habitIds = useMemo(() => {
    const next = habits.map((h) => h.id);
    const prev = prevHabitIds.current;
    if (prev.length === next.length && next.every((id, i) => id === prev[i])) {
      return prev;
    }
    prevHabitIds.current = next;
    return next;
  }, [habits]);
  const todayTotal = useMemo(
    () => habits.reduce((s, h) => s + count(h, today), 0),
    [habits, today],
  );
  useEffect(() => {
    let timer: ReturnType<typeof setTimeout>;
    const schedule = () => {
      setToday(dayKey());
      timer = setTimeout(schedule, msUntilNextMinuteOrMidnight());
    };
    const refresh = () => {
      clearTimeout(timer);
      schedule();
    };
    schedule();
    document.addEventListener("visibilitychange", refresh);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", refresh);
    };
  }, []);
  useEffect(() => {
    setPending([]);
    setHistory({ undo: {}, redo: {} });
    setArchiving(new Set(user ? deleting.current.get(user.uid) : undefined));
    setDeleteTarget(null);
    setAdding(false);
    setConfirm(null);
    setStatsOpen(false);
  }, [user]);
  useEffect(() => {
    const mode = user ? localStorage.getItem("logit-reminders:" + user.uid) : null;
    setReminderMode(mode || "off");
    setRemindersOn(mode === "on" || mode === "push" || mode === "open-tab");
  }, [user]);
  useEffect(() => {
    if (!user) return;
    return watchPushReminderTimeZone(user);
  }, [user, reminderMode]);
  useEffect(() => {
    if (!user || !loaded || syncError || reminderMode !== "open-tab") return;
    const check = () => { if (navigator.onLine) checkOpenTabReminders(user.uid, habits); };
    check();
    const timer = window.setInterval(check, 60_000);
    return () => window.clearInterval(timer);
  }, [user, loaded, habits, syncError, reminderMode]);
  useEffect(() => {
    if (!user) {
      setPending([]);
      return;
    }
    let live = true;
    let retry: ReturnType<typeof setTimeout> | undefined;
    const update = (remaining?: PendingLog[]) => {
      if (live) refreshPending(user.uid, remaining);
    };
    const run = () => {
      update();
      if (navigator.onLine)
        void flush(user.uid, applyQueued, update).catch((e) => {
          if (live) {
            setSyncError(
              "Saved on this device. Sync pending: " +
                (e instanceof Error ? e.message : "check your connection"),
            );
            retry = setTimeout(run, 30000);
          }
        });
    };
    run();
    window.addEventListener("online", run);
    window.addEventListener("storage", run);
    return () => {
      live = false;
      if (retry) clearTimeout(retry);
      window.removeEventListener("online", run);
      window.removeEventListener("storage", run);
    };
  }, [user, refreshPending]);
  const error = (e: unknown) =>
    toast.error(
      e instanceof Error ? e.message : "Something went wrong. Please retry.",
    );
  function logSync(h: Habit, delta: number, day = dayKey(), operationId?: string) {
    if (demo) {
      setHabits((old) =>
        old.map((item) => (item.id === h.id ? change(item, day, delta) : item)),
      );
      return;
    }
    if (!user) throw new Error("Sign in first");
    if (deleting.current.get(user.uid)?.has(h.id)) throw new Error("This activity is being archived.");
    enqueue(user.uid, h.id, day, delta, operationId);
    refreshPending(user.uid);
    if (navigator.onLine)
      void flush(user.uid, applyQueued, (remaining) =>
        refreshPending(user.uid, remaining),
      ).catch(() => setSyncError("Saved on this device. Waiting to sync."));
  }
  async function applyQueued(op: PendingLog) {
    if (auth.currentUser?.uid !== op.owner)
      throw new Error("Sign in to sync this queue");
    try {
      await runTransaction(db, async (tx) => {
        const ref = doc(db, "habits", op.habit);
        const snap = await tx.get(ref);
        if (auth.currentUser?.uid !== op.owner)
          throw new Error("Sign in to sync this queue");
        if (!snap.exists()) return;
        const current = { ...snap.data(), id: op.habit } as Habit;
        if (current.userId !== op.owner)
          throw new Error("Activity belongs to another account");
        if (current.logOps?.[op.id]) return;
        const next = change(current, op.day, op.delta);
        const currentStreak = streak(next);
        tx.update(ref, {
          [`dailyCounts.${op.day}`]: count(next, op.day),
          completions: next.completions,
          currentStreak,
          longestStreak: Math.max(current.longestStreak || 0, currentStreak),
          [`logOps.${op.id}`]: true,
        });
      });
    } catch (error) {
      if ((error as { code?: string }).code !== "permission-denied" ||
        !await noLongerActive({ db, uid: op.owner, current: () => auth.currentUser?.uid }, op.habit)) throw error;
    }
  }
  function saveLog() {
    if (!confirm || busy || actionLock.current) return;
    const h = confirm;
    const day = logDay;
    if (!day || day > dayKey()) return;
    actionLock.current = true;
    try {
      logSync(h, 1, day);
      rememberHistory({
        undo: { ...history.undo, [h.id]: [...(history.undo[h.id] || []), day] },
        redo: { ...history.redo, [h.id]: [] },
      });
      setConfirm(null);
      toast.success(`Saved ${h.name} for ${day === dayKey() ? "today" : day}`, { id: "log-feedback" });
    } catch (e) {
      error(e);
    } finally {
      actionLock.current = false;
    }
  }
  function moveLogHistory(habit: Habit, direction: "undo" | "redo") {
    if (busy || actionLock.current) return;
    const undo = history.undo[habit.id] || [];
    const redo = history.redo[habit.id] || [];
    const reapply = redo.at(-1);
    const day = direction === "undo" ? undo.at(-1) : reapply?.day;
    if (!day || (direction === "undo" && count(habit, day) < 1)) return;
    actionLock.current = true;
    try {
      const isUndo = direction === "undo";
      logSync(habit, isUndo ? -1 : 1, day, isUndo ? undefined : reapply?.id);
      rememberHistory({
        undo: { ...history.undo, [habit.id]: isUndo ? undo.slice(0, -1) : [...undo, day] },
        redo: { ...history.redo, [habit.id]: isUndo ? [...redo, { day, id: crypto.randomUUID() }] : redo.slice(0, -1) },
      });
      toast.success(isUndo ? "Log undone" : "Log redone", { id: "log-feedback" });
    } catch (e) {
      error(e);
    } finally {
      actionLock.current = false;
    }
  }
  const moveHistoryRef = useRef(moveLogHistory);
  moveHistoryRef.current = moveLogHistory;
  const handleMoveHistory = useCallback((habit: Habit, direction: "undo" | "redo") => {
    moveHistoryRef.current(habit, direction);
  }, []);
  async function add() {
    if (!name.trim() || !validTarget || busy) return;
    setBusy(true);
    try {
      const goal = period === "none" ? null : editing?.goal?.period === period && editing.goal.target === Number(target) ? editing.goal : { period, target: Number(target), since: dayKey() };
      if (editing) {
        const id = editing.id;
        if (demo) setHabits((old) => old.map((h) => h.id === id ? { ...h, name: name.trim(), goal } : h));
        else {
          if (!user || !navigator.onLine) throw new Error("Connect to the internet to save activity changes.");
          const ref = doc(db, "habits", id);
          await runTransaction(db, async (transaction) => {
            const snapshot = await transaction.get(ref);
            if (!snapshot.exists() || snapshot.data().userId !== user.uid || auth.currentUser?.uid !== user.uid) {
              throw new Error("This activity is no longer available.");
            }
            transaction.update(ref, { name: name.trim(), goal });
          });
        }
        setAdding(false);
        if (goal && user && !localStorage.getItem("logit-reminders:" + user.uid)) setRemindersOpen(true);
        return;
      }
      const data = {
        goal,
        name: name.trim(),
        userId: user?.uid || "demo",
        completions: [],
        dailyCounts: {},
        order: Date.now(),
        color: leastUsedColour(habits.map((habit) => habit.color ?? 0), palette.length),
        currentStreak: 0,
        longestStreak: 0,
      };
      if (demo)
        setHabits((old) => [...old, { ...data, id: crypto.randomUUID() }]);
      else {
        if (!user || !navigator.onLine) throw new Error("Connect to the internet to create an activity.");
        if (auth.currentUser?.uid !== user.uid) throw new Error("Your account changed.");
        await addDoc(collection(db, "habits"), { ...data, createdAt: serverTimestamp() });
      }
      setAdding(false);
      if (goal && user && !localStorage.getItem("logit-reminders:" + user.uid)) setRemindersOpen(true);
      setName("");
    } catch (e) {
      error(e);
    } finally {
      setBusy(false);
    }
  }
  async function deleteActivity(habit: Habit) {
    const owner = user?.uid;
    if (!demo && !owner) return;
    setArchiveError("");
    if (demo) {
      setDeleteTarget(null);
      setHabits((current) => current.filter((item) => item.id !== habit.id));
      return;
    }
    if (!owner) return;
    const operations = deleting.current.get(owner) ?? new Set<string>();
    if (operations.has(habit.id)) return;
    operations.add(habit.id);
    deleting.current.set(owner, operations);
    setArchiving(new Set(operations));
    try {
      if (!navigator.onLine) {
        setArchiveError("Offline. Reconnect to archive this activity.");
        return;
      }
      if (queued(owner).some(op => op.habit === habit.id)) {
        setArchiveError("This activity has unsynced logs. Retry once they sync.");
        return;
      }
      await archiveActivity({ db, uid: owner, current: () => auth.currentUser?.uid }, habit.id);
      if (auth.currentUser?.uid === owner) {
        setDeleteTarget(null);
        toast.success("Activity archived");
      }
    } catch (error) {
      if (auth.currentUser?.uid === owner) setArchiveError(archiveProblem(error));
    } finally {
      operations.delete(habit.id);
      if (!operations.size) deleting.current.delete(owner);
      if (auth.currentUser?.uid === owner) setArchiving(new Set(operations));
    }
  }
  async function reorder(from: string, to: string) {
    if (from === to) return;
    const next = [...habits];
    const at = next.findIndex((h) => h.id === from);
    const target = next.findIndex((h) => h.id === to);
    if (at < 0 || target < 0) return;
    next.splice(target, 0, next.splice(at, 1)[0]);
    const changed: { id: string; order: number }[] = [];
    const ordered = next.map((h, i) => {
      if (h.order === i) return h;
      changed.push({ id: h.id, order: i });
      return { ...h, order: i };
    });
    if (demo) {
      setHabits(ordered);
      return;
    }
    if (changed.length === 0) return;
    try {
      const batch = writeBatch(db);
      for (const item of changed) {
        batch.update(doc(db, "habits", item.id), { order: item.order });
      }
      await batch.commit();
    } catch (e) {
      error(e);
    }
  }
  const reorderRef = useRef(reorder);
  reorderRef.current = reorder;
  const handleDragEnd = useCallback(({ active, over }: { active: { id: string | number }; over: { id: string | number } | null }) => {
    if (over) void reorderRef.current(String(active.id), String(over.id));
  }, []);
  const colorRef = useRef<(h: Habit, value: string) => Promise<void>>(async () => {});
  colorRef.current = async (h: Habit, value: string) => {
    const n = Number(value);
    if (demo) {
      setHabits((old) =>
        old.map((x) => (x.id === h.id ? { ...x, color: n } : x)),
      );
      return;
    }
    try {
      await updateDoc(doc(db, "habits", h.id), { color: n });
    } catch (e) {
      error(e);
    }
  };
  const handleColor = useCallback((h: Habit, value: string) => {
    void colorRef.current(h, value);
  }, []);

  const weeksNumber = Number(weeks);
  // Editing a dialog field shouldn't rerender the drag-and-drop tree.
  const activityList = useMemo(() => (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCenter}
      onDragEnd={handleDragEnd}
    >
      <SortableContext
        items={habitIds}
        strategy={verticalListSortingStrategy}
      >
        <div className="activities">
          {habits.map((h) => (
            <SortableActivity
              key={h.id}
              habit={h}
              today={today}
              weeks={weeksNumber}
              gradient={gradient}
              undoDay={history.undo[h.id]?.at(-1) || ""}
              hasRedo={Boolean(history.redo[h.id]?.length)}
              onEdit={handleEdit}
              onOpenLog={openLog}
              onHeatmapLog={handleHeatmapLog}
              onMoveHistory={handleMoveHistory}
              onColor={handleColor}
            />
          ))}
        </div>
      </SortableContext>
    </DndContext>
  ), [
    sensors, handleDragEnd, habitIds, habits, today, weeksNumber, gradient,
    history, handleEdit, openLog, handleHeatmapLog, handleMoveHistory, handleColor,
  ]);

  const renderWrappedReplay = useCallback(
    () => (
      <Wrapped
        activities={habits}
        today={today}
        demo={demo}
        owner={user?.uid ?? "demo"}
        variant="settings"
      />
    ),
    [habits, today, demo, user?.uid],
  );

  return (
    <TooltipProvider>
      {statsOpen && (
        <main className="shell stats-page" aria-busy={statsLoading}>
          <header>
            <a className="wordmark" href="/">
              <Image src="/logo.svg" alt="" width={28} height={28} />
              LogIt
            </a>
            <div className="toolbar">
              <Button size="sm" variant="ghost" onClick={closeStatistics}><ArrowLeft /> Activities</Button>
              <ThemeToggle dark={dark} toggle={onToggleDark} />
            </div>
          </header>
          {StatisticsView ? (
            <StatisticsView key={statisticsIdentity} habits={habits} palette={palette} getTotal={getCachedTotal} />
          ) : <>
            <p role={statsLoadError ? "alert" : "status"}>
              {statsLoadError ? "Couldn’t load statistics." : "Loading statistics…"}
            </p>
            {statsLoadError && <Button variant="outline" onClick={requestStatistics}>Try again</Button>}
          </>}
        </main>
      )}
      <main className="shell ledger" hidden={statsOpen}>
        <header>
          <a className="wordmark" href="/">
            <Image src="/logo.svg" alt="" width={28} height={28} />
            LogIt
          </a>
          <div className="toolbar">
            <span data-intro="android" className="inline-flex"><AndroidDownload /></span>
            <ThemeToggle dark={dark} toggle={onToggleDark} />
            <DeveloperSettings key={user?.uid ?? "demo"} user={user} demo={demo} wrappedReplay={loaded ? renderWrappedReplay : undefined} />
            <Button
              variant="outline"
              className={demo ? "exit-demo" : "exit-account"}
              aria-label={demo ? "Leave demo" : "Sign out"}
              onClick={() => {
                if (demo) {
                  onLeaveDemo();
                } else if (user) void (async () => {
                  if (remindersOn) {
                    await setBrowserReminders(user, false);
                    localStorage.removeItem("logit-reminders:" + user.uid);
                  }
                  await signOut(auth);
                })().catch(error);
              }}
            >
              <LogOut /><span>{demo ? "Leave demo" : "Sign out"}</span>
            </Button>
          </div>
        </header>
        <>
          {demo && (
            <p className="demo-note">
              Demo activities · Changes reset when you leave.
            </p>
          )}
          {!demo && !syncError && snapshotStatus && <p role="status" className="pending-note">{snapshotStatus}</p>}
          {pending.length > 0 && (
            <p role="status" className="pending-note">
              {pending.length} logs saved on this device · sync pending
            </p>
          )}
          {syncError && (
            <p role="alert" className="error">
              Could not sync: {syncError}
            </p>
          )}
          <section className="activity-controls">
            <div>
              <h1>Your activities</h1>
              <p>
                {loaded ? `${habits.length} ${habits.length === 1 ? "activity" : "activities"} · ${todayTotal} ${todayTotal === 1 ? "log" : "logs"} today` : "Loading…"}
              </p>
            </div>
            <Button
              ref={addActivityTrigger}
              data-intro="add"
              onClick={() => openGoal(null)}
            >
              <Plus data-icon="inline-start" />
              Add activity
            </Button>
          </section>
          {loaded && !demo && (
            <Wrapped key={demo ? "demo" : user?.uid} activities={habits} today={today} demo={demo} owner={user?.uid ?? "demo"} />
          )}
          <div className="filters">
            <Button
              ref={statsTrigger}
              variant="outline"
              onPointerDown={() => void loadStatistics().catch(() => {})}
              onMouseEnter={() => void loadStatistics().catch(() => {})}
              onFocus={() => void loadStatistics().catch(() => {})}
              onClick={requestStatistics}
            >
              <ChartColumn /> View statistics
            </Button>
            {user && <Button data-intro="reminders" variant="outline" onClick={() => setRemindersOpen(true)}>Goal reminders</Button>}
            {user && <Button variant="outline" onClick={() => setIntroductionOwner(introductionKey)}>Introduction</Button>}
            <Button
              variant="outline"
              aria-pressed={gradient}
              onClick={() => setGradient(!gradient)}
            >
              {gradient ? "Gradient" : "Solid"} colours
            </Button>
            <div className="history-range inline-flex items-center gap-2">
              <Label htmlFor="timeframe">History</Label>
              <Select value={weeks} onValueChange={setWeeks}>
                <SelectTrigger id="timeframe">
                  <SelectValue />
                </SelectTrigger>
                {historyWeekContent}
              </Select>
            </div>
          </div>
          {!loaded ? (
            <p role="status">Loading your activities…</p>
          ) : habits.length === 0 ? (
            <section className="empty">
              <p>No activities yet. Add an activity to get started.</p>
            </section>
          ) : (
            activityList
          )}
        </>
        <Definition />
        {!statsOpen && introductionKey && introductionOwner === introductionKey && (
          <Introduction key={introductionKey} onDone={finishIntroduction} />
        )}
        <Dialog
          open={adding}
          onOpenChange={(v) => {
            if (!busy) setAdding(v);
          }}
        >
          <DialogContent>
            <DialogHeader>
              <DialogTitle>{editing ? "Edit activity" : "New activity"}</DialogTitle>
              <DialogDescription>
                A goal is optional. You can change it anytime.
              </DialogDescription>
            </DialogHeader>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                void add();
              }}
            >
              <Field>
                <FieldLabel htmlFor="name">Activity name</FieldLabel>
                <Input
                  autoFocus
                  id="name"
                  maxLength={80}
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="e.g. Read"
                />
              </Field>
              <Field className="mt-4">
                <FieldLabel htmlFor="goal-period">Goal</FieldLabel>
                <select id="goal-period" className="logit-select" value={period} onChange={(e) => setPeriod(e.target.value as typeof period)}>
                  <option value="none">No goal</option><option value="daily">Every day</option><option value="weekly">Every week</option>
                </select>
              </Field>
              {period !== "none" && <Field className="mt-4">
                <FieldLabel htmlFor="goal-target">Logs per {period === "daily" ? "day" : "week"}</FieldLabel>
                <Input id="goal-target" type="number" min={1} max={999} value={target} onChange={(e) => setTarget(e.target.value)} required />
              </Field>}
              <DialogFooter>
                <Button
                  variant="outline"
                  type="button"
                  disabled={busy}
                  onClick={() => setAdding(false)}
                >
                  Cancel
                </Button>
                <Button type="submit" disabled={busy || !name.trim() || !validTarget}>
                  {busy ? "Saving…" : editing ? "Save changes" : "Create activity"}
                </Button>
              </DialogFooter>
            </form>
            {editing && <Button variant="ghost" className="justify-self-start text-destructive" disabled={busy} onClick={() => {
              toast.dismiss("log-feedback");
              setAdding(false);
              setArchiveError("");
              setDeleteTarget(editing);
            }}>{demo ? "Delete activity" : "Archive activity"}</Button>}
          </DialogContent>
        </Dialog>
        <Dialog open={!!deleteTarget} onOpenChange={(open) => { if (!open && !archiving.size) setDeleteTarget(null); }}>
          <DialogContent onCloseAutoFocus={(event) => {
            event.preventDefault();
            const trigger = activityEditorTrigger.current;
            if (trigger?.isConnected) trigger.focus();
            else addActivityTrigger.current?.focus();
          }}>
            <DialogHeader>
              <DialogTitle>{demo ? "Delete" : "Archive"} {deleteTarget?.name}?</DialogTitle>
              <DialogDescription>{demo ? "This permanently deletes this demo activity." :
                "Restore history or delete permanently in Settings → Archived activities. Phone automations are removed when they sync. Limits stay unlinked and widgets stop showing the activity."}</DialogDescription>
              {archiveError && <p role="alert" className="text-destructive">{archiveError}</p>}
            </DialogHeader>
            <DialogFooter>
              <Button variant="outline" disabled={!!archiving.size} onClick={() => setDeleteTarget(null)}>Cancel</Button>
              <Button disabled={!!archiving.size} variant="destructive" onClick={() => { if (deleteTarget) void deleteActivity(deleteTarget); }}>
                {archiving.size ? "Archiving…" : archiveError ? "Retry" : demo ? "Delete activity" : "Archive activity"}
              </Button>
            </DialogFooter>
          </DialogContent>
        </Dialog>
        <Dialog
          open={!!confirm}
          onOpenChange={(v) => {
            if (!v && !busy) setConfirm(null);
          }}
        >
          <DialogContent>
            <DialogHeader>
              <DialogTitle>Log {confirm?.name}?</DialogTitle>
              <DialogDescription>
                Add one log for {logDay === dayKey() ? "today" : logDay}. You can undo it afterwards.
              </DialogDescription>
            </DialogHeader>
            {pastLog && <Field>
              <FieldLabel htmlFor="log-date">Choose date</FieldLabel>
              <Input id="log-date" type="date" max={dayKey()} value={logDay} onChange={(e) => setLogDay(e.target.value)} />
            </Field>}
            <DialogFooter>
              <Button
                variant="outline"
                disabled={busy}
                onClick={() => setConfirm(null)}
              >
                Cancel
              </Button>
              <Button disabled={busy || !logDay || logDay > dayKey()} onClick={() => void saveLog()}>
                {busy ? "Saving…" : "Yes, log it"}
              </Button>
            </DialogFooter>
          </DialogContent>
        </Dialog>
        <Dialog open={remindersOpen} onOpenChange={setRemindersOpen}>
          <DialogContent className="sm:max-w-sm">
            <DialogHeader><DialogTitle>Goal reminders</DialogTitle><DialogDescription>
              Get a reminder when there’s still time to meet a goal or when a goal was missed.
              {reminderMode === "open-tab"
                ? " Keep LogIt open. Checks run at 8 pm and 9 am in your browser’s time zone."
                : " Background delivery uses LogIt’s schedule. Goal dates follow your browser’s time zone."}
            </DialogDescription></DialogHeader>
            <DialogFooter className="grid grid-cols-2">
              <Button variant="outline" disabled={remindersBusy} onClick={() => {
                if (user && !remindersOn) localStorage.setItem("logit-reminders:" + user.uid, "off");
                setRemindersOpen(false);
              }}>{remindersOn ? "Close" : "Not now"}</Button>
              <Button disabled={!user || remindersBusy} onClick={async () => {
                if (!user) return;
                setRemindersBusy(true);
                try {
                  const mode = await setBrowserReminders(user, !remindersOn);
                  localStorage.setItem("logit-reminders:" + user.uid, mode);
                  setReminderMode(mode);
                  setRemindersOn(!remindersOn);
                  setRemindersOpen(false);
                  toast.success(mode === "open-tab" ? "Reminders are on while LogIt is open" : remindersOn ? "Reminders are off" : "Reminders are on");
                } catch (e) { error(e); } finally { setRemindersBusy(false); }
              }}>{remindersOn ? "Turn off" : "Enable reminders"}</Button>
            </DialogFooter>
          </DialogContent>
        </Dialog>
        <Toaster theme={dark ? "dark" : "light"} />
        <p className="bottom-note">One day at a time.</p>
      </main>
    </TooltipProvider>
  );
}
