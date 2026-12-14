import { useEffect, useLayoutEffect, useId, useMemo, useRef, useState, type CSSProperties, type ReactNode } from "react";
import { Dialog } from "radix-ui";
import { ArrowLeft, ArrowRight, ChevronDown, Repeat2, X } from "lucide-react";
import { shiftDay } from "@/lib/model.mjs";
import { prepareWrapped, type WrappedRecap } from "@/lib/wrapped";
import { WrappedArtwork } from "./wrapped-artwork";
import styles from "./wrapped.module.css";

type Activities = Parameters<typeof prepareWrapped>[0];
type Slide = { id: string; label: string; title: string; body: ReactNode };

const number = new Intl.NumberFormat();
const shortNumber = new Intl.NumberFormat(undefined, { notation: "compact", maximumFractionDigits: 1 });
const percent = new Intl.NumberFormat(undefined, { style: "percent", maximumFractionDigits: 1 });
const date = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric", timeZone: "UTC" });
const month = new Intl.DateTimeFormat(undefined, { month: "long", timeZone: "UTC" });
const shortMonth = new Intl.DateTimeFormat(undefined, { month: "short", timeZone: "UTC" });
const dateFromKey = (key: string) => new Date(key + "T00:00:00Z");
const monthDate = (index: number) => new Date(Date.UTC(2000, index, 1));
const keepDatesTogether = (text: string) => text.replace(/(\p{L}) (?=\d)|(\d) (?=\p{L})/gu, "$1$2\u00a0");
const formatDate = (key: string) => keepDatesTogether(date.format(dateFromKey(key)));
const formatRange = (start: string, end: string) =>
  keepDatesTogether(date.formatRange(dateFromKey(start), dateFromKey(end)));
const quantity = (count: number, word: string, plural = word + "s") =>
  `${number.format(count)} ${count === 1 ? word : plural}`;

const weekdayName = new Intl.DateTimeFormat(undefined, { weekday: "long", timeZone: "UTC" });
const weekdays = Array.from({ length: 7 }, (_, index) => weekdayName.format(new Date(Date.UTC(2024, 0, index + 1))));
const turnEasing = "cubic-bezier(.32,.72,0,1)";
const turnDuration = (swipe: boolean) => swipe ? 260 : 410;

function slidePage(page: HTMLElement, from: number, to: number, swipe: boolean, oldHeader?: HTMLElement) {
  const timing: KeyframeAnimationOptions = {
    duration: turnDuration(swipe), easing: turnEasing, fill: to ? "forwards" : "none",
  };
  const motion = page.animate([from, to].map(x => ({ transform: `translateX(${x}px)` })), timing);
  // Keep the controls still. Only the boundary between the two ink colors moves.
  const ink = oldHeader?.animate([from, to].map(x => ({
    clipPath: `inset(0 ${Math.max(-x, 0)}px 0 ${Math.max(x, 0)}px)`,
  })), timing);
  return {
    motion,
    finish() { motion.finish(); ink?.finish(); },
    cancel() { motion.cancel(); ink?.cancel(); },
  };
}

const shortWeekday = new Intl.DateTimeFormat(undefined, { weekday: "short", timeZone: "UTC" });
const shortWeekdays = weekdays.map((_, index) => shortWeekday.format(new Date(Date.UTC(2024, 0, index + 1))));

function WeekdayPrint({ report, rhythm }: {
  report: NonNullable<WrappedRecap["weekdays"]>; rhythm: WrappedRecap["highlights"]["rhythm"];
}) {
  const { start, end, busiest } = report;
  const peak = Math.max(...report.weekdays.map(row => row.dates - row.quiet));
  const covered = report.weekdays.filter(row => row.dates > row.quiet).length;
  const lead = busiest.length <= 2 ? busiest.map(index => weekdays[index]).join(" + ") : `${covered} of 7`;
  return <>
    <p className={styles.hero}>{lead}</p>
    <p>{busiest.length === 1 ? `You logged on ${number.format(peak)} of ${number.format(report.weekdays[busiest[0]].dates)}.`
      : busiest.length === 2 ? `Tied at ${quantity(peak, "logged day")} each.`
      : "days of the week had at least one log."}</p>
    <ul className={styles.weekdayPrint} aria-label="Days logged by day of the week">
      {report.weekdays.map(({ weekday, quiet, dates }, index) => (
        <li key={weekday} data-peak={busiest.includes(weekday)}
          style={{ "--tile": index, "--rate": `${100 * (dates - quiet) / peak}%` } as CSSProperties}>
          <span className={styles.sr}>{weekdays[weekday]}, {dates - quiet} of {dates} dates with logs</span>
          <span className={styles.weekdayTrack} aria-hidden>
            <span><strong>{dates - quiet}</strong><i /></span>
          </span>
          <b aria-hidden>{shortWeekdays[weekday]}</b>
        </li>
      ))}
    </ul>
    {rhythm && !rhythm.lead && <RhythmNumbers rhythm={rhythm} />}
    <p className={styles.note}>{formatRange(start, end)} · One count per day</p>
  </>;
}

function RhythmNumbers({ rhythm }: { rhythm: NonNullable<WrappedRecap["highlights"]["rhythm"]> }) {
  return <div className={styles.rhythmPrint}>
    {(["weekday", "weekend"] as const).map(group => {
      const { logged, dates } = rhythm[group];
      return <div key={group}>
        <p>{group === "weekday" ? "Weekdays" : "Weekends"}</p>
        <strong>{percent.format(logged / dates)}</strong>
        <span>{number.format(logged)} of {quantity(dates, "day")}</span>
      </div>;
    })}
  </div>;
}

function YearPrint({ recap, today }: { recap: WrappedRecap; today: string }) {
  const marks = useMemo(() => {
    const first = `${recap.year}-01-01`;
    const last = recap.yearToDate ? today : `${recap.year}-12-31`;
    const days = 1 + (Date.parse(last) - Date.parse(first)) / 86_400_000;
    const result = Array<number>(days).fill(0);
    for (const [key, count] of recap.dailyTotals) {
      result[(Date.parse(key) - Date.parse(first)) / 86_400_000] = count === recap.busiestDay?.logs ? 2 : 1;
    }
    return result;
  }, [recap, today]);
  return <WrappedArtwork motif="year" marks={marks} />;
}

function sleepDuration(minutes: number) {
  if (minutes < 60) return `${minutes}m`;
  return `${Math.floor(minutes / 60)}h` + (minutes % 60 ? ` ${minutes % 60}m` : "");
}

function peakDetails(activities: { name: string; logs: number }[]) {
  if (activities.length === 1) return activities[0].name;
  const shown = activities.length <= 4 ? activities.length : 3;
  const parts = activities.slice(0, shown).map(row => `${number.format(row.logs)} for ${row.name}`);
  if (shown < activities.length) {
    const rest = activities.slice(shown);
    parts.push(`${number.format(rest.reduce((sum, row) => sum + row.logs, 0))} across ${rest.length} more activities`);
  }
  return `${parts.slice(0, -1).join(", ")} and ${parts.at(-1)}.`;
}

function splitFrequency(split: number, nights: number) {
  const interval = Math.round(nights / split);
  if (split === nights) return "Every night";
  if (interval * split === nights) return `1 in ${interval}`;
  if (interval >= 2 && Math.abs(split / nights - 1 / interval) <= .02) return `About 1 in ${interval}`;
  return `${percent.format(split / nights)} of nights`;
}

function SleepPrint({ sleep, year }: { sleep: NonNullable<WrappedRecap["sleep"]>; year: number }) {
  const { longest, shortest, uninterrupted } = sleep;
  const sharedRecord = longest.day === uninterrupted.day && longest.minutes === uninterrupted.minutes && longest.ties === uninterrupted.ties;
  const recordDate = (record: typeof longest) => record.ties > 1 ? `${quantity(record.ties, "night")} tied` : formatDate(record.day);
  const peak = Math.max(...sleep.chart.map(night => night.duration));
  const showScale = sleep.chart.length > 5;
  const intervalMinutes = peak <= 3_600_000 ? 30 : Math.ceil(peak / 7_200_000) * 60;
  const scale = showScale ? intervalMinutes * 2 * 60_000 : peak;
  const same = sleep.shortest.minutes === sleep.longest.minutes;
  const spoken = (minutes: number) => `${quantity(Math.floor(minutes / 60), "hour")} ${quantity(minutes % 60, "minute")}`;
  return <>
    <WrappedArtwork motif="night" />
    <div className={styles.sleepHighlights}>
      <div className={styles.sleepAverage}>
        <strong aria-label={spoken(sleep.averageMinutes)}>{sleepDuration(sleep.averageMinutes)}</strong>
        <p>{sleep.nights === 1 ? `Asleep on ${formatDate(longest.day)}` : `Across ${number.format(sleep.nights)} saved nights in ${year}`}</p>
        {sleep.nights > 1 && sleep.splitNights > 0 && <span>
          {quantity(sleep.splitNights, "split night")} · {splitFrequency(sleep.splitNights, sleep.nights)}
        </span>}
        {sleep.nights > 1 && same && <span>All saved nights round to this duration.</span>}
      </div>
      {sleep.nights > 1 && !same && <dl className={styles.sleepDetails}>
        <div><dt>Longest night</dt><dd><strong aria-label={spoken(longest.minutes)}>{sleepDuration(longest.minutes)}</strong>
          <span>{recordDate(longest)}</span></dd></div>
        <div><dt>Shortest night</dt><dd><strong aria-label={spoken(shortest.minutes)}>{sleepDuration(shortest.minutes)}</strong>
          <span>{recordDate(shortest)}</span></dd></div>
      </dl>}
      {!sharedRecord && <p className={styles.note}>Longest stretch <strong aria-label={spoken(uninterrupted.minutes)}>{sleepDuration(uninterrupted.minutes)}</strong> · {recordDate(uninterrupted)}</p>}
      {sleep.estimated > 0 && <p className={styles.note}>Includes estimates</p>}
      {sleep.chart.length > 1 && <div className={styles.sleepChart}>
          <p>Last {sleep.chart.length} saved nights</p>
          <div className={styles.nightBars} role="img" aria-label={sleep.chart.map(night =>
            `${formatDate(night.day)}, ${spoken(Math.round(night.duration / 60000))} total, ${spoken(Math.round(night.uninterrupted / 60000))} uninterrupted`).join(". ")}>
            {showScale && <div className={styles.nightScale} aria-hidden>
              <span>{sleepDuration(2 * intervalMinutes)}</span><span>{sleepDuration(intervalMinutes)}</span>
            </div>}
            {sleep.chart.map(night => <div key={night.day}>
              <i style={{ height: `${100 * night.duration / scale}%` }}>
                {!showScale && <span>{sleepDuration(Math.round(night.duration / 60000))}</span>}
                <b style={{ height: `${100 * night.uninterrupted / night.duration}%` }} />
              </i>
              {!showScale && <small>{formatDate(night.day)}</small>}
            </div>)}
          </div>
          {showScale && <div className={styles.nightRange}>
            <span>{formatDate(sleep.chart[0].day)}</span><span>{formatDate(sleep.chart.at(-1)!.day)}</span>
          </div>}
          {sleep.chart.some(night => night.duration > night.uninterrupted) && <div className={styles.nightKey}>
            <span>Longest stretch</span><span>Other sleep</span>
          </div>}
        </div>}
    </div>
  </>;
}

function YearGrid({ year, dailyTotals, peak, today }: { year: number; dailyTotals: ReadonlyMap<string, number>; peak: number; today: string }) {
  return <figure className={styles.yearGrid}>
    <div aria-hidden className={styles.calendar}>
      {Array.from({ length: 12 }, (_, monthIndex) => {
        const prefix = `${String(year).padStart(4, "0")}-${String(monthIndex + 1).padStart(2, "0")}`;
        const first = dateFromKey(`${prefix}-01`);
        const end = new Date(first.getTime());
        end.setUTCMonth(monthIndex + 1, 0);
        const last = end.getUTCDate();
        const offset = (first.getUTCDay() + 6) % 7;
        return <div key={monthIndex} className={styles.calendarMonth} style={{ "--tile": monthIndex } as CSSProperties}>
          <span>{shortMonth.format(monthDate(monthIndex))}</span>
          <div>{Array.from({ length: 42 }, (_, i) => {
            const day = i + 1 - offset;
            const key = `${prefix}-${String(day).padStart(2, "0")}`;
            const available = day > 0 && day <= last && key <= today;
            const count = available ? dailyTotals.get(key) ?? 0 : 0;
            const shade = count > 0 ? .34 + .66 * Math.ceil(count * 4 / peak) / 4 : 0;
            return <i key={i} data-day={available} data-logged={count > 0} style={{ "--density": shade } as CSSProperties} />;
          })}</div>
        </div>;
      })}
    </div>
    <figcaption>Darker squares mean more logs.</figcaption>
  </figure>;
}

function ActivityCard({ activity, total }: { activity: WrappedRecap["leaders"][number]; total: number }) {
  const [flipped, setFlipped] = useState(false);
  const detailsId = useId();
  const days = activity.streak.days;
  const columns = days <= 21 ? days : days <= 84 ? 28 : 53;
  const rows = Math.ceil(days / columns);
  return (
    <div className={styles.cardScene}>
      <button type="button" className={styles.activityCard}
        aria-label={flipped ? "Show total logs" : "Show activity streak"}
        aria-describedby={detailsId} onClick={() => setFlipped(value => !value)}>
        <span className={styles.cardFaces}>
          <span className={styles.cardFront} aria-hidden={flipped}>
            <span className={styles.cardLabel}>
              <span>Most logged</span><span className={styles.flipChip}>Streak <Repeat2 size={13} aria-hidden /></span>
            </span>
            <strong className={styles.cardName} title={activity.name} data-long={activity.name.length > 16 ? "" : undefined}
              style={{ "--letters": activity.name.length } as CSSProperties}>{activity.name}</strong>
            <span className={styles.cardStats}><b>{quantity(activity.logs, "log")}</b> {percent.format(activity.logs / total)} of your logs</span>
          </span>
          <span className={styles.cardBack} aria-hidden={!flipped}>
            <span className={styles.cardLabel}>
              <span><span className={styles.cardContext} title={activity.name}>{activity.name}</span><small>Best streak</small></span><span className={styles.flipChip}>Logs <Repeat2 size={13} aria-hidden /></span>
            </span>
            <strong>{quantity(activity.streak.days, "day")}</strong>
            <span className={styles.cardStats}>{formatRange(activity.streak.start, activity.streak.end)}
              <svg className={styles.cardStamps} aria-hidden viewBox={`0 0 ${columns * 10} ${rows * 10}`}
                width={columns * (columns === 53 ? 5 : 10)} fill="currentColor">
                {Array.from({ length: days }, (_, index) => <rect key={index} width="7.6" height="7.6"
                  x={index % columns * 10} y={Math.floor(index / columns) * 10} />)}
              </svg>
            </span>
          </span>
        </span>
      </button>
      <span id={detailsId} className={styles.sr} role="status">{flipped
        ? `Best streak for ${activity.name}, ${quantity(activity.streak.days, "day")}, ${formatRange(activity.streak.start, activity.streak.end)}.`
        : `${activity.name}, ${quantity(activity.logs, "log")}, ${percent.format(activity.logs / total)} of your logs.`}</span>
    </div>
  );
}

export function WrappedStory({ activities, today, demo, onDone, recapYear, onReady }: {
  activities: Activities; today: string; demo: boolean; onDone: () => void; recapYear: number; onReady?: () => void;
}) {
  const storyContainer = useRef<HTMLDivElement>(null);
  useEffect(() => { onReady?.(); }, [onReady]);
  useEffect(() => {
    const element = storyContainer.current;
    const update = () => element?.toggleAttribute("data-hidden", document.hidden);
    update();
    document.addEventListener("visibilitychange", update);
    return () => document.removeEventListener("visibilitychange", update);
  }, []);
  const wrapped = useMemo(() => prepareWrapped(activities, today), [activities, today]);
  const [pickedYear, setPickedYear] = useState<number>();
  const [chapter, setChapter] = useState<string>();
  const [guess, setGuess] = useState<string | null>(null);
  const [pickedMonth, setPickedMonth] = useState<number>();
  const [direction, setDirection] = useState<"forward" | "back">("forward");
  const [instantMotion, setInstantMotion] = useState(false);
  const hasTurned = useRef(false);
  const keyboardMotion = useRef(false);
  const [swipeFrom, setSwipeFrom] = useState<number>();
  const [previewIndex, setPreviewIndex] = useState<number>();
  const [scrollable, setScrollable] = useState(false);
  const snapTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  useEffect(() => () => clearTimeout(snapTimer.current), []);
  const gesture = useRef<{ pointer: number; x: number; y: number; time: number; locked: boolean; travel: number } | null>(null);
  const result = useRef<HTMLHeadingElement>(null);
  const pickedBounds = useRef<DOMRect | null>(null);
  const suppressClick = useRef(false);
  const incoming = useRef<HTMLDivElement>(null);
  const outgoing = useRef<HTMLDivElement>(null);
  const headerRoot = useRef<HTMLElement>(null);
  const pageRoot = useRef<HTMLDivElement>(null);
  const pageAnimation = useRef<ReturnType<typeof slidePage> | null>(null);
  const exitAnimation = useRef<ReturnType<typeof slidePage> | null>(null);
  useEffect(() => () => exitAnimation.current?.cancel(), []);
  function leaveScene(previousDirection: "back" | "forward", swipe = false) {
    const source = pageRoot.current;
    const destination = outgoing.current;
    if (!source || !destination || !headerRoot.current) return;
    exitAnimation.current?.cancel();
    destination.replaceChildren();
    if (keyboardMotion.current || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;

    // Leave a noninteractive copy so the new chapter can take focus and respond immediately.
    const oldHeader = headerRoot.current.cloneNode(true) as HTMLElement;
    const ghost = source.cloneNode(true) as HTMLElement;
    ghost.removeAttribute("id");
    ghost.querySelectorAll("[id]").forEach(node => node.removeAttribute("id"));
    const palette = getComputedStyle(source);
    for (const token of ["surface", "ink", "accent", "muted", "wash", "rule"]) {
      ghost.style.setProperty(`--${token}`, palette.getPropertyValue(`--${token}`));
    }
    // A clone loses the live select value and canvas pixels. Keep the last frame through the turn.
    const pickers = source.querySelectorAll("select");
    ghost.querySelectorAll("select").forEach((picker, i) => { picker.value = pickers[i].value; });
    const originals = source.querySelectorAll("canvas");
    ghost.querySelectorAll("canvas").forEach((canvas, i) => {
      const original = originals[i];
      if (original.width && original.height) canvas.getContext("2d")?.drawImage(original, 0, 0);
    });
    destination.append(ghost, oldHeader);
    const originalScroll = source.querySelector<HTMLElement>(`.${styles.scroll}`);
    const clonedScroll = ghost.querySelector<HTMLElement>(`.${styles.scroll}`);
    if (originalScroll && clonedScroll) clonedScroll.scrollTop = originalScroll.scrollTop;
    const distance = previousDirection === "forward" ? -source.clientWidth : source.clientWidth;
    const exit = slidePage(ghost, source.getBoundingClientRect().left, distance, swipe, oldHeader);
    exitAnimation.current = exit;
    const removeSheet = () => { ghost.remove(); oldHeader.remove(); };
    exit.motion.onfinish = removeSheet;
    exit.motion.oncancel = removeSheet;
  }
  function reveal(choice: string, source?: HTMLElement, drag?: number) {
    const swipe = drag !== undefined && !matchMedia("(prefers-reduced-motion: reduce)").matches;
    pickedBounds.current = source?.getBoundingClientRect() ?? null;
    setSwipeFrom(swipe ? (pageRoot.current?.clientWidth ?? 0) + drag : undefined);
    setInstantMotion(keyboardMotion.current);
    if (swipe) leaveScene("forward", true);
    else exitAnimation.current?.cancel();
    finishDrag();
    hasTurned.current = swipe;
    setDirection("forward");
    setGuess(choice);
    requestAnimationFrame(() => result.current?.focus({ preventScroll: true }));
  }
  const year = pickedYear ?? recapYear;
  const previousYear = wrapped.years.find(option => option < year);
  const recap = useMemo(() => wrapped.recap(year), [wrapped, year]);
  const { days, logs, leaders, leadersTied, activityStreak, streak, busiestMonths, busiestDay, months, yearToDate } = recap;
  const { firstMark, peakDay, doubleAct, comeback, rhythm } = recap.highlights;
  const monthCount = yearToDate ? Number(today.slice(5, 7)) : months.length;
  const top = leaders[0];
  const peakMonth = busiestMonths[0];
  const peakNames = busiestMonths.map(index => month.format(monthDate(index)));
  const peakSummary = peakNames.length > 2 ? `${peakNames.length} months tied` : peakNames.join(" & ");
  const selectedMonth = pickedMonth !== undefined && pickedMonth < monthCount ? pickedMonth : peakMonth;
  const monthCaption = (index: number) => `${month.format(monthDate(index))} · ${quantity(months[index], "log")}${yearToDate && index === monthCount - 1 ? " so far" : ""}`;
  function reset(yearToShow: number) {
    finishDrag();
    setSwipeFrom(undefined);
    setInstantMotion(keyboardMotion.current);
    leaveScene("back");
    hasTurned.current = true;
    setPickedYear(yearToShow);
    setChapter(undefined);
    setGuess(null);
    setPickedMonth(undefined);
    setDirection("back");
  }
  const canGuess = recap.chapters.guess;
  const showingGuess = canGuess && guess === null;
  const options = [...leaders].sort((left, right) => left.id < right.id ? -1 : Number(left.id > right.id));
  const pickedActivity = leaders.find(activity => activity.id === guess);
  const sparse = days === 1;
  const shortlist = (items: typeof leaders, targetLogs?: number) => <ul className={styles.leaders}>
    {items.map(activity => <li key={activity.id}>
      <span>{activity.name}</span><strong>{quantity(activity.logs, "log")}</strong>
      {targetLogs !== undefined && <span aria-hidden className={styles.rankTrack}>
        <i style={{ width: `${activity.logs / targetLogs * 100}%` }} />
      </span>}
    </li>)}
  </ul>;
  const historyNote = <p className={styles.note}>Includes activities you still track.</p>;
  const slides: Slide[] = !logs && recap.sleep ? [] : [{
    id: "opening", label: "Logs", title: logs ? "You logged on" : `No logs in ${year}`,
    body: logs ? <>
      <div className={styles.number}><span>{number.format(days)}</span><small>{days === 1 ? "day" : "days"}</small></div>
      <p>{quantity(logs, "log")} across {quantity(recap.activities, "activity", "activities")}.</p>
      <p className={styles.period}>{yearToDate ? `Through ${formatDate(today)}` : `January to December ${year}`}</p>
      {!sparse && <YearGrid year={year} dailyTotals={recap.dailyTotals} peak={busiestDay?.logs ?? 1} today={today} />}
      {sparse && busiestDay && <>
        <p>{formatDate(busiestDay.day)}</p>
        {shortlist(leaders)}
        {recap.activities > leaders.length && <p className={styles.note}>And {quantity(recap.activities - leaders.length, "more activity", "more activities")}.</p>}
      </>}
      {sparse && historyNote}
      <WrappedArtwork />
    </> : previousYear
      ? <button className={styles.inlineAction} onClick={() => reset(previousYear)}>View {previousYear} recap</button>
      : <p>Log an activity to start building your recap.</p>,
  }];
  const coverSubject = logs ? "in logs." : "in sleep.";
  if (recap.chapters.story || (recap.sleep?.nights ?? 0) >= 2) {
    slides.unshift({
      id: "cover", label: "Start", title: `Your year ${coverSubject}`,
      body: <>
        <div className={styles.coverPrint}>
          <WrappedArtwork motif="loops" />
          <div className={styles.coverPattern} aria-hidden />
          <div className={styles.coverStamp}>
            <p className={styles.coverYear}>{year}</p>
            {yearToDate && <p className={styles.period}>Through {formatDate(today)}</p>}
          </div>
        </div>
      </>,
    });
  }
  let answer: Slide | undefined;
  if (top && recap.chapters.story) {
    const prompt = (
      <div className={styles.guess}>
        <p>Choose an activity to reveal the result.</p>
        <WrappedArtwork />
        {options.map((activity, index) => <button key={activity.id} data-long={activity.name.length > 40 ? "" : undefined} onClick={event => reveal(activity.id, event.currentTarget)}
          style={{ "--tile": index } as CSSProperties}>
          <i aria-hidden /> <span title={activity.name}>{activity.name}</span>
        </button>)}
      </div>
    );
    answer = {
      id: "top", label: "Top", title: leadersTied > 1 ? "A tie at the top." : guess === top.id ? "You got it." : "Your top activity.",
      body: <>
        {pickedActivity && canGuess && guess !== top.id && <p className={styles.verdict}>You picked {pickedActivity.name}.</p>}
        {leadersTied === 1 ? <>
          <ActivityCard activity={top} total={logs} />
          <WrappedArtwork motif="share" marks={[top.logs / logs]} />
          {leaders.length > 1 && shortlist(leaders.slice(1), top.logs)}
        </> : <div className={styles.tiePlaque}>
          <p className={styles.hero}>{leadersTied} activities tied</p>
          <p>{quantity(top.logs, "log")} each</p>
          {shortlist(leaders.slice(0, leadersTied))}
          {leadersTied > leaders.length && <p className={styles.note}>
            And {quantity(leadersTied - leaders.length, "more activity", "more activities")} tied.
          </p>}
        </div>}
        {leadersTied > 1 && <WrappedArtwork motif="share" marks={[top.logs / logs]} />}
        {leadersTied > 1 && leadersTied < leaders.length && shortlist(leaders.slice(leadersTied), top.logs)}
      </>,
    };
    slides.push(showingGuess ? { id: "top", label: "Guess", title: "What did you log most?", body: prompt } : answer);
  }
  if (streak && activityStreak && recap.chapters.streak) {
    const sameRun = streak.start === activityStreak.start && streak.end === activityStreak.end;
    slides.push({
      id: "streak", label: "Streak", title: "Longest streak", body: <>
        <div className={styles.number}><span>{number.format(streak.days)}</span><small>days in a row</small></div>
        <p className={styles.runDates}>{formatRange(streak.start, streak.end)}</p>
        <p>At least one log each day</p>
        <WrappedArtwork motif="streak" tiles={streak.days} />
        <div className={styles.streakDetails}>
          <div className={styles.detail}>{sameRun
            ? <p><strong className={styles.activityName} title={activityStreak.name}>{activityStreak.name}</strong>You logged it every day of this streak.</p>
            : <p><strong className={styles.activityName} title={activityStreak.name}>{activityStreak.name}</strong>
                Best streak for one activity · {quantity(activityStreak.days, "day")} · {formatRange(activityStreak.start, activityStreak.end)}
              </p>}
          </div>
        </div>
      </>,
    });
  }
  if (recap.chapters.months) {
    slides.push({
      id: "months", label: "Months", title: busiestMonths.length > 1 ? "Your busiest months" : "Your busiest month", body: <>
        <p className={styles.hero}>{peakSummary}</p>
        <p>{quantity(months[peakMonth], "log")}{busiestMonths.length > 1 ? " each" : ""}</p>
        <ol className={styles.chart} aria-label="Logs by month">
          {months.map((logsInMonth, index) => {
            const partial = yearToDate && index === monthCount - 1;
            const inspected = pickedMonth === index && index < monthCount;
            const level = logsInMonth ? `max(2px, ${logsInMonth / months[peakMonth] * 100}%)` : "0px";
            const bar = <span className={styles.barTrack} data-inspected={inspected} aria-hidden
              style={{ "--level": level, "--tile": index } as CSSProperties}>
              <span data-peak={busiestMonths.includes(index)} data-empty={logsInMonth === 0} data-partial={partial && logsInMonth > 0}
                style={{ height: "var(--level)" }} />
              {inspected && <b className={styles.monthValue}>{logsInMonth < 10000 ? number.format(logsInMonth) : shortNumber.format(logsInMonth)}</b>}
            </span>;
            const label = <span className={styles.monthLabel} aria-hidden>{shortMonth.format(monthDate(index))}</span>;
            return (
              <li key={index} data-future={index >= monthCount}>
                {index < monthCount
                  ? <button aria-label={monthCaption(index)} aria-pressed={selectedMonth === index}
                      onClick={() => setPickedMonth(index)}>{bar}{label}</button>
                  : <div aria-hidden>{bar}{label}</div>}
              </li>
            );
          })}
        </ol>
        <label className={styles.monthPicker}>
          <span>Month details</span>
          <select value={selectedMonth} onChange={event => setPickedMonth(Number(event.target.value))}>
            {months.slice(0, monthCount).map((_, index) => <option key={index} value={index}>{monthCaption(index)}</option>)}
          </select>
        </label>
        {yearToDate && <p className={styles.note}>{month.format(monthDate(monthCount - 1))} counted through {formatDate(today)}.</p>}
      </>,
    });
  }
  if (recap.chapters.weekdays && recap.weekdays) {
    slides.push({
      id: "weekdays", label: "Weekdays", title: "Your week in logs.",
      body: <WeekdayPrint report={recap.weekdays} rhythm={recap.highlights.rhythm} />,
    });
  }
  if (recap.sleep) {
    slides.push({
      id: "sleep", label: "Sleep", title: recap.sleep.nights === 1 ? "A night for the record" : "Your average night",
      body: <SleepPrint sleep={recap.sleep} year={year} />,
    });
  }
  if (recap.chapters.story) {
    const shownTies = Math.min(2, leadersTied);
    slides.push({
      id: "recap", label: "Recap", title: `Your ${year} in LogIt`, body: <div className={styles.recapPoster}>
        <div className={styles.ticketYear}>
          <strong>{year}</strong>
          <span>{yearToDate ? <>Your year so far<br />Through {formatDate(today)}</> : <>Your year<br />in LogIt</>}</span>
        </div>
        {top && <div className={styles.recapLead}>
          <div>
            <p className={styles.recapEyebrow}>Most logged</p>
            <p className={styles.hero} title={leadersTied === 1 ? top.name : undefined}>{leadersTied > 1 ? `${leadersTied} activities tied` : top.name}</p>
          </div>
          <p className={styles.recapCount}>{leadersTied > 1 ? `${quantity(top.logs, "log")} each`
            : doubleAct ? <>You logged it on {number.format(top.activeDays)} days, {number.format(doubleAct.days)} of them with <b title={doubleAct.names[1]}>{doubleAct.names[1]}</b>.</>
            : top.activeDays === days ? `You logged it on all ${number.format(days)} active days.`
            : `You logged it on ${number.format(top.activeDays)} of your ${number.format(days)} active days.`}</p>
          {leadersTied > 1 && <ul className={styles.recapTies}>
            {leaders.slice(0, shownTies).map(leader => <li key={leader.id} title={leader.name}>{leader.name}</li>)}
          </ul>}
          {leadersTied > shownTies && <p className={styles.note}>
            And {quantity(leadersTied - shownTies, "more activity", "more activities")} tied.
          </p>}
        </div>}
        <dl className={styles.recap}>
          <div><dt>Days logged</dt><dd>{number.format(days)}</dd></div>
          <div><dt>Total logs</dt><dd>{number.format(logs)}</dd></div>
          <div><dt>Longest streak</dt><dd>{quantity(streak?.days ?? 0, "day")}</dd></div>
          <div><dt>Activities logged</dt><dd>{number.format(recap.activities)}</dd></div>
        </dl>
        <dl className={styles.recapPeaks}>
          {peakSummary && <div>
            <dt>{busiestMonths.length > 1 ? "Peak months" : "Peak month"}</dt>
            <dd><strong>{peakSummary}</strong><span>{quantity(months[peakMonth], "log")}{busiestMonths.length > 1 ? " each" : ""}</span></dd>
          </div>}
          {busiestDay && !recap.peakOnReturn && <div>
            <dt>Peak day</dt>
            <dd><strong>{quantity(busiestDay.logs, "log")} on {formatDate(busiestDay.day)}</strong>
              {busiestDay.ties > 1 && <span>Earliest of {number.format(busiestDay.ties)} tied dates</span>}</dd>
          </div>}
          {recap.sleep && <div>
            <dt>{recap.sleep.nights === 1 ? "Sleep" : "Avg. sleep"}</dt>
            <dd><strong>{sleepDuration(recap.sleep.averageMinutes)}</strong> {recap.sleep.nights === 1
              ? `on ${formatDate(recap.sleep.longest.day)}`
              : `across ${number.format(recap.sleep.nights)} nights`}</dd>
          </div>}
        </dl>
        {recap.peakOnReturn && comeback && busiestDay && <div className={styles.closingLine}>
          <p>After a {number.format(comeback.days)}-day break, you logged</p>
          <strong>{number.format(comeback.logs)} times on {formatDate(comeback.end)}.</strong>
          {busiestDay.ties > 1 && <span>Earliest of {busiestDay.ties} tied peak days</span>}
        </div>}
        <YearPrint recap={recap} today={today} />
      </div>,
    });
  }

  if (firstMark) slides.push({ id: "first", label: "First log", title: "Your first mark.", body: <>
    <WrappedArtwork />
    <div className={styles.chapterTicket}>
    <p className={styles.chapterEyebrow}>Where this year began</p><p className={styles.chapterDate}>{formatDate(firstMark.day)}</p>
    <p className={styles.chapterNames}>{firstMark.names.slice(0, 2).join(" + ")}</p>
    {firstMark.names.length > 2 && <p>And {quantity(firstMark.names.length - 2, "more activity", "more activities")}.</p>}
  </div></> });
  if (doubleAct) slides.push({ id: "duo", label: "Double act", title: "A familiar double act.", body: <div className={styles.duoPrint}>
    <p className={styles.chapterEyebrow}>Your top two activities by logs</p>
    <p className={styles.duoCount}><b>{number.format(doubleAct.days)}</b> days with logs for both</p>
    <WrappedArtwork motif="pair" />
    <div className={styles.banners}>{doubleAct.names.map((name, position) => <strong key={position} title={name}><span>{name}</span></strong>)}</div>
  </div> });
  if (peakDay) slides.push({ id: "peak", label: "Biggest day", title: recap.peakOnReturn ? "You came back with" : "Most logs in a day", body: <>
    <div className={styles.peakTotal}>
      <WrappedArtwork motif="burst" />
      <p className={styles.chapterNumber} style={{ "--digits": number.format(peakDay.logs).length } as CSSProperties}>{number.format(peakDay.logs)}</p>
    </div>
    <div>
      <p className={styles.chapterDate}>logs on {formatDate(peakDay.day)}</p>
      {recap.peakOnReturn && <p className={styles.peakReturn}>{peakDay.ties > 1 ? "That tied your biggest day." : "Your biggest day of the year."}</p>}
      <p className={styles.peakDetails}>{peakDetails(peakDay.activities)}</p>
      {peakDay.ties > 1 && <p className={styles.note}>Earliest of {number.format(peakDay.ties)} tied dates.</p>}
    </div>
  </> });
  if (comeback) slides.push({ id: "comeback", label: "Comeback", title: "Your longest break", body: <>
    <div className={styles.breakDial}>
      <WrappedArtwork motif="gap" tiles={comeback.days} />
      <p><b>{number.format(comeback.days)}</b> days</p>
    </div>
    <div className={styles.breakDates}>
      <p>No logs · {formatRange(shiftDay(comeback.start, 1), shiftDay(comeback.end, -1))}</p>
      {comeback.ties > 1 && <p className={styles.note}>First of {number.format(comeback.ties)} equally long breaks.</p>}
    </div>
    <div className={styles.returnTicket}>
      <p>{recap.peakOnReturn ? `Then came ${formatDate(comeback.end)}.` : `Back on ${formatDate(comeback.end)}`}</p>
      {!recap.peakOnReturn && <p>{quantity(comeback.logs, "log")}{busiestDay?.logs === comeback.logs && busiestDay.ties > 1 && " · Tied for your biggest day"}</p>}
    </div>
  </> });
  if (rhythm?.lead && recap.weekdays) {
    const { weekday, weekend } = rhythm;
    const title = rhythm.lead === "weekday" ? "You logged more often on weekdays." : "You logged more often on weekends.";
    slides.push({ id: "rhythm", label: "Your rhythm", title, body: <>
      <WrappedArtwork motif="rhythm" marks={[weekday.logged / weekday.dates, weekend.logged / weekend.dates]} />
      <RhythmNumbers rhythm={rhythm} />
      <p className={styles.note}>{formatRange(recap.weekdays.start, recap.weekdays.end)} · Days with at least one log</p>
    </> });
  }
  const highlights = recap.peakOnReturn ? ["months", "comeback", "peak"] : ["peak", "months", "comeback"];
  const storyOrder = ["cover", "opening", "first", "top", "duo", ...highlights, "weekdays", "streak", "rhythm", "sleep", "recap"];
  slides.sort((a, b) => storyOrder.indexOf(a.id) - storyOrder.indexOf(b.id));

  const index = Math.max(0, slides.findIndex(section => section.id === chapter));
  const slide = slides[index];
  const last = index === slides.length - 1;
  const guessPrompt = showingGuess && slide.id === "top";
  const scene = `${year}-${slide.id}-${guessPrompt}`;
  // A forward swipe on the quiz reveals the answer in the same chapter.
  const preview = previewIndex === undefined ? undefined : previewIndex === index ? answer : slides[previewIndex];
  const previewSide = previewIndex !== undefined && previewIndex < index ? -1 : 1;
  useLayoutEffect(() => {
    const from = pickedBounds.current;
    pickedBounds.current = null;
    const card = incoming.current?.querySelector<HTMLElement>(`.${styles.cardScene}`);
    if (!from || !card || instantMotion || matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const to = card.getBoundingClientRect();
    const x = from.x - to.x + (from.width - to.width) / 2;
    const y = from.y - to.y + (from.height - to.height) / 2;
    const inset = Math.max(0, (to.height - from.height) / 2);
    const deal = card.animate([
      { transform: `translate(${x}px, ${y}px) scale(.97)`, clipPath: `inset(${inset}px 0)` },
      { transform: "none", clipPath: "inset(-6px)" },
    ], { duration: 420, easing: turnEasing });
    const captions = Array.from(card.querySelectorAll(`.${styles.cardFront} .${styles.cardLabel}, .${styles.cardFront} .${styles.cardStats}`),
      element => element.animate([{ opacity: 0, transform: "translateY(4px)" }, { opacity: 1, transform: "none" }],
        { duration: 180, delay: 210, fill: "backwards", easing: turnEasing }));
    return () => { deal.cancel(); captions.forEach(animation => animation.cancel()); };
  }, [scene, instantMotion]);
  useEffect(() => {
    const scroll = incoming.current;
    if (!scroll) return;
    function update() {
      if (!scroll) return;
      const hiddenHeight = scroll.scrollHeight - scroll.clientHeight;
      scroll.dataset.scrolled = String(scroll.scrollTop > 3);
      scroll.dataset.more = String(hiddenHeight - scroll.scrollTop > 3);
      setScrollable(hiddenHeight > 3);
    }
    const resize = new ResizeObserver(update);
    resize.observe(scroll);
    const article = scroll.querySelector("article");
    if (article) resize.observe(article);
    scroll.addEventListener("scroll", update, { passive: true });
    update();
    return () => {
      resize.disconnect();
      scroll.removeEventListener("scroll", update);
    };
  }, [scene]);
  useLayoutEffect(() => {
    const page = pageRoot.current;
    if (!page || !hasTurned.current || instantMotion || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const from = swipeFrom ?? (direction === "forward" ? 1 : -1) * page.clientWidth;
    const previousCount = outgoing.current?.querySelector(`.${styles.chapterSelect} span`);
    if (previousCount) previousCount.textContent = `${index + 1}/${slides.length}`;
    outgoing.current?.querySelectorAll("nav button").forEach((marker, position) => {
      if (position === index) marker.setAttribute("aria-current", "step");
      else marker.removeAttribute("aria-current");
      marker.setAttribute("data-passed", String(position <= index));
    });
    const animation = slidePage(page, from, 0, swipeFrom !== undefined);
    pageAnimation.current = animation;
    return () => {
      animation.cancel();
      page.style.removeProperty("transform");
    };
  }, [scene, direction, instantMotion, swipeFrom, index]);
  function finishEntrance() {
    for (const animation of incoming.current?.getAnimations({ subtree: true }) ?? []) {
      if (!(animation instanceof CSSTransition) && animation.effect?.getTiming().iterations !== Infinity) animation.finish();
    }
  }
  const nextLabels: Record<string, string> = {
    opening: "Start recap", top: showingGuess ? "Take a guess" : "See top activities", streak: "See your streak",
    first: "Where it began", duo: "Meet your double act", peak: recap.peakOnReturn ? "See your comeback" : "See your biggest day", rhythm: "Find your rhythm", comeback: "Between logs", months: "See your months", weekdays: "See your week", sleep: "See your sleep", recap: "See your recap",
  };
  function advance() {
    if (guessPrompt) reveal("");
    else if (last) onDone();
    else navigate(index + 1);
  }
  function navigate(target: number, drag?: number) {
    if (target < 0 || target > slides.length - 1 || target === index) return;
    if (showingGuess && target > slides.findIndex(section => section.id === "top")) setGuess("");
    const swipeSheet = drag !== undefined && !window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    setSwipeFrom(swipeSheet ? (pageRoot.current?.clientWidth ?? 0) * Math.sign(target - index) + (drag ?? 0) : undefined);
    setInstantMotion(keyboardMotion.current);
    const nextDirection = target > index ? "forward" : "back";
    leaveScene(nextDirection, swipeSheet);
    finishDrag();
    hasTurned.current = true;
    setDirection(nextDirection);
    setChapter(slides[target].id);
    if (document.activeElement?.closest(`.${styles.scroll}`)) {
      requestAnimationFrame(() => result.current?.focus({ preventScroll: true }));
    }
  }
  function renderSheet(item: Slide, preview = false) {
    return (
      <article className={styles.slide} data-section={item.id}>
        <div className={styles.copy}>
          <h2 className={item.id === "recap" ? styles.sr : undefined} tabIndex={-1} ref={preview ? undefined : result}>
            {item.id === "cover" ? <><span className={styles.coverLine}><span>Your year</span></span>{" "}<span className={styles.coverLine}><span>{coverSubject}</span></span></> : item.title}
          </h2>
          {item.body}
        </div>
      </article>
    );
  }
  function renderChrome(pageIndex: number, previewSide?: number) {
    return <header className={styles.header} ref={previewSide ? undefined : headerRoot}
      data-section={previewSide ? preview?.id : slide.id} data-side={previewSide} inert={!!previewSide}>
      {slides.length > 1 && <label className={styles.chapterSelect}>
        <span aria-hidden>{pageIndex + 1}/{slides.length}</span>
        <ChevronDown aria-hidden size={14} />
        <select aria-label="Choose chapter" value={pageIndex}
          onChange={event => navigate(Number(event.target.value))}>
          {slides.map(({ id, label }, position) =>
            <option key={id} value={position}>{position + 1}. {label}</option>)}
        </select>
      </label>}
      <nav className={styles.progress} aria-label="Recap sections">
        {slides.map(({ id, label }, position) => <button
          key={id} type="button" aria-current={position === pageIndex ? "step" : undefined}
          aria-label={`Step ${position + 1}: ${label}`} title={label}
          data-passed={position <= pageIndex} onClick={() => navigate(position)}
        ><span className={styles.marker} aria-hidden /></button>)}
      </nav>
      <Dialog.Close className={styles.close} aria-label="Close Wrapped" title="Close Wrapped"><X size={20} aria-hidden /></Dialog.Close>
    </header>;
  }
  function renderFooter(pageIndex: number, prompt: boolean) {
    const atEnd = pageIndex === slides.length - 1;
    const nextLabel = prompt ? "Skip guess" : atEnd ? "Done" : nextLabels[slides[pageIndex + 1].id];
    return (
        <footer className={styles.footer}>
          {pageIndex > 0 && <button className={styles.back} aria-label="Previous chapter" onClick={() => navigate(index - 1)}>
            <ArrowLeft size={22} aria-hidden />
          </button>}
          {slides[pageIndex].id === "recap" && <button className={styles.replay} onClick={() => {
            reset(year);
            requestAnimationFrame(() => result.current?.focus({ preventScroll: true }));
          }}>Replay</button>}
          <button className={prompt ? styles.replay : styles.primary} onClick={advance}>
            <span className={styles.nextLabel} key={nextLabel}>{nextLabel}</span>
            {!atEnd && !prompt && <ArrowRight size={20} aria-hidden />}
          </button>
        </footer>
    );
  }
  function finishDrag() {
    clearTimeout(snapTimer.current);
    storyContainer.current?.removeAttribute("data-settling");
    storyContainer.current?.style.removeProperty("--drag-x");
    pageRoot.current?.removeAttribute("data-dragging");
    pageRoot.current?.style.removeProperty("transform");
    pageRoot.current?.style.removeProperty("transition");
    setPreviewIndex(undefined);
  }
  function snapBack(travel: number) {
    // A reversal can finish exactly at the origin with a preview still mounted.
    if (!travel) return finishDrag();
    const sheet = pageRoot.current;
    if (!sheet) return;
    sheet.style.transition = "transform 300ms var(--ease-out)";
    sheet.style.transform = "none";
    const story = sheet.closest<HTMLElement>(`.${styles.story}`);
    story?.setAttribute("data-settling", "");
    story?.style.removeProperty("--drag-x");
    clearTimeout(snapTimer.current);
    snapTimer.current = setTimeout(finishDrag, 300);
  }
  function cancelDrag(pointer: number) {
    const start = gesture.current;
    if (start?.pointer !== pointer) return;
    gesture.current = null;
    if (start.locked) snapBack(start.travel);
  }
  return (
    <Dialog.Portal>
      <Dialog.Overlay className={styles.overlay} />
      <Dialog.Content ref={storyContainer}
        className={styles.story}
        data-section={slide.id}
        data-empty={slide.id === "opening" && !logs ? "" : undefined}
        data-motion={instantMotion ? "instant" : "full"}
        onPointerDownCapture={() => {
          keyboardMotion.current = false;
          suppressClick.current = false;
          pageAnimation.current?.finish();
          exitAnimation.current?.cancel();
          finishEntrance();
        }}
        onClickCapture={event => {
          if (suppressClick.current && event.detail) {
            event.preventDefault();
            event.stopPropagation();
          }
          suppressClick.current = false;
        }}
        onKeyDownCapture={event => {
          if (event.key === "ArrowLeft" || event.key === "ArrowRight") keyboardMotion.current = true;
        }}
        onOpenAutoFocus={event => {
          event.preventDefault();
          result.current?.focus({ preventScroll: true });
        }}
        onKeyDown={event => {
          if (event.defaultPrevented || (event.target as HTMLElement).closest("select")) return;
          if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
            event.preventDefault();
            if (event.key === "ArrowRight" && guessPrompt) reveal("");
            else navigate(index + (event.key === "ArrowRight" ? 1 : -1));
          }
        }}
      >
        <Dialog.Title asChild><span className={styles.sr}>LogIt Wrapped</span></Dialog.Title>
        <Dialog.Description className={styles.sr}>Your annual recap. Swipe left or right, use Previous and Next, or the arrow keys. Chapters never advance automatically.</Dialog.Description>
        <div aria-hidden inert ref={outgoing} className={styles.leaving} />
        {renderChrome(index)}
        {previewIndex !== undefined && preview && <>
          {renderChrome(index, previewSide)}
          <div className={`${styles.page} ${styles.preview}`}
            data-section={preview.id} aria-hidden inert
            style={{ "--preview-side": previewSide } as CSSProperties}
          >
            <div className={styles.stage}><div className={styles.scroll} data-section={preview.id}>
              {renderSheet(preview, true)}
            </div></div>
            {renderFooter(previewIndex, preview.id === "top" && preview !== answer && showingGuess)}
          </div>
        </>}
        <div className={styles.page} ref={pageRoot} data-section={slide.id} data-swipe={swipeFrom !== undefined ? "" : undefined}>
          <div className={styles.stage}>
            <div key={`content-${scene}`} ref={incoming} className={styles.scroll} data-section={slide.id}
              tabIndex={scrollable ? 0 : undefined} role={scrollable ? "region" : undefined} aria-label={scrollable ? "Chapter content" : undefined}
              onPointerDown={event => {
                if (event.button !== 0 || !event.isPrimary) return;
                finishDrag();
                gesture.current = !(event.target as Element).closest("select, a")
                  ? { pointer: event.pointerId, x: event.clientX, y: event.clientY, time: performance.now(), locked: false, travel: 0 } : null;
              }}
              onPointerMove={event => {
                const start = gesture.current;
                if (start?.pointer !== event.pointerId) return;
                const dx = event.clientX - start.x;
                const dy = event.clientY - start.y;
                if (!start.locked && Math.abs(dy) > 12 && Math.abs(dy) > Math.abs(dx)) {
                  gesture.current = null;
                  return;
                }
                if (!start.locked && Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.5) {
                  start.locked = true;
                  suppressClick.current = true;
                  event.currentTarget.setPointerCapture(event.pointerId);
                }
                if (!start.locked || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
                const sheet = pageRoot.current;
                if (!sheet) return;
                const target = dx < 0 && guessPrompt ? index : index + (dx < 0 ? 1 : -1);
                const canPreview = target >= 0 && target < slides.length;
                const distance = canPreview ? Math.min(Math.abs(dx), sheet.clientWidth) : Math.min(Math.abs(dx) * .2, 14);
                const travel = Math.sign(dx) * distance;
                start.travel = travel;
                sheet.setAttribute("data-dragging", "");
                setPreviewIndex(canPreview ? target : undefined);
                sheet.closest<HTMLElement>(`.${styles.story}`)?.style.setProperty("--drag-x", `${travel}px`);
                sheet.style.transition = "none";
                sheet.style.transform = `translateX(${travel}px)`;
              }}
              onPointerCancel={event => cancelDrag(event.pointerId)}
              onLostPointerCapture={event => {
                // Touch starts with implicit capture on the touched child.
                // Its loss as the sheet captures the pointer is part of the turn.
                if (event.target === event.currentTarget) cancelDrag(event.pointerId);
              }}
              onPointerUp={event => {
                const start = gesture.current;
                if (start?.pointer !== event.pointerId) return;
                gesture.current = null;
                const dx = event.clientX - start.x;
                const dy = event.clientY - start.y;
                const velocity = Math.abs(dx) / Math.max(1, performance.now() - start.time);
                const swipe = start.locked && (Math.abs(dx) > 56 || (Math.abs(dx) > 24 && velocity > .45)) && Math.abs(dx) > Math.abs(dy) * 1.5;
                const target = index + (dx < 0 ? 1 : -1);
                if (swipe && dx < 0 && guessPrompt) {
                  reveal("", undefined, start.travel);
                } else if (swipe && target >= 0 && target < slides.length) {
                  navigate(target, start.travel);
                } else if (start.locked) {
                  snapBack(start.travel);
                }
              }}
            >
              {renderSheet(slide)}
            </div>
          </div>
          {renderFooter(index, guessPrompt)}
        </div>
        <p className={styles.sr} role="status">
          Step {index + 1} of {slides.length}. {slide.title}.
          {slide.id === "top" && !showingGuess && top && leadersTied === 1
            ? ` ${top.name}, ${quantity(top.logs, "log")}.`
            : ""}
        </p>
      </Dialog.Content>
    </Dialog.Portal>
  );
}
