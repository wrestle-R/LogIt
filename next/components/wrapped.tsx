import { useEffect, useLayoutEffect, useId, useMemo, useRef, useState, type CSSProperties, type ReactNode } from "react";
import { Dialog } from "radix-ui";
import { ArrowLeft, ArrowRight, Repeat2, X } from "lucide-react";
import { shiftDay } from "@/lib/model.mjs";
import { prepareWrapped, type WrappedRecap } from "@/lib/wrapped";
import styles from "./wrapped.module.css";

type Activities = Parameters<typeof prepareWrapped>[0];
type Slide = { id: string; label: string; title: string; body: ReactNode };

const number = new Intl.NumberFormat();
const percent = new Intl.NumberFormat(undefined, { style: "percent", maximumFractionDigits: 1 });
const date = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric", timeZone: "UTC" });
const month = new Intl.DateTimeFormat(undefined, { month: "long", timeZone: "UTC" });
const narrowMonth = new Intl.DateTimeFormat(undefined, { month: "narrow", timeZone: "UTC" });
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

function WeekdayPrint({ report }: { report: NonNullable<WrappedRecap["weekdays"]> }) {
  const { start, end, days, quiet, quietest } = report;
  const lead = !quiet ? "You logged every day"
    : days < 14 ? "A short stretch of history"
    : quietest.length === 7 ? "Every weekday tied"
    : quietest.length === 1 ? weekdays[quietest[0]] : `${quietest.length} weekdays tied`;
  return <>
    <p className={styles.hero}>{lead}</p>
    <p className={styles.period}>{formatRange(start, end)} · {quantity(days, "completed date")}</p>
    <div className={styles.weekdayPrint}>
      <div className={styles.weekdayKey} aria-hidden><span>Weekday</span><span>Dates without logs</span></div>
      <ul aria-label="Dates without activity logs by weekday">
      {report.weekdays.filter(row => row.dates > 0).map(({ weekday, quiet, dates }, index) => (
        <li key={weekday} data-quietest={quietest.includes(weekday)}
          style={{ "--tile": index, "--rate": `${100 * quiet / dates}%` } as CSSProperties}>
          <span>{weekdays[weekday]}</span>
          <span className={styles.weekdayTrack} aria-hidden><i /></span>
          <span><span className={styles.sr}>{quiet} of {dates} dates without logs{quietest.includes(weekday) ? ", highest rate" : ""}</span><span aria-hidden>{quiet}/{dates}</span></span>
        </li>
      ))}
      </ul>
    </div>
    <p className={styles.note}>Completed dates since your first log. A missing log is not a missed activity.</p>
    {days < 14 && <p className={styles.note}>Quietest weekdays are ranked after two full weeks.</p>}
  </>;
}

function SleepPrint({ sleep }: { sleep: NonNullable<WrappedRecap["sleep"]> }) {
  const duration = (minutes: number) => `${Math.floor(minutes / 60)}h ${minutes % 60}m`;
  const peak = Math.max(...sleep.chart.map(night => night.duration));
  const same = sleep.shortest.minutes === sleep.longest.minutes;
  const spoken = (minutes: number) => `${quantity(Math.floor(minutes / 60), "hour")} ${quantity(minutes % 60, "minute")}`;
  return <>
    <div className={styles.sleepOrbit} aria-hidden><span>z</span><span>z</span><span>Z</span></div>
    <div className={styles.sleepHighlights}>
      <div className={styles.sleepLongest}>
        <p>{sleep.nights === 1 ? "Total time asleep" : "Longest night"}</p>
        <strong aria-label={spoken(sleep.longest.minutes)}>{duration(sleep.longest.minutes)}</strong>
        <p>{formatDate(sleep.longest.day)}{sleep.longest.ties > 1 ? ` · Earliest of ${quantity(sleep.longest.ties, "tied night")}` : ""}</p>
        {sleep.chart.length > 1 && <>
          <div className={styles.nightBars} role="img" aria-label={sleep.chart.map(night =>
            `${formatDate(night.day)}, ${spoken(Math.round(night.duration / 60000))} total, ${spoken(Math.round(night.uninterrupted / 60000))} uninterrupted`).join(". ")}>
            {sleep.chart.map(night => <i key={night.day} style={{ height: `${100 * night.duration / peak}%` }}>
              <b style={{ height: `${100 * night.uninterrupted / night.duration}%` }} />
            </i>)}
          </div>
          <span>Last {sleep.chart.length} saved nights · Dark bars show the longest stretch</span>
        </>}
        {sleep.nights > 1 && same && <span>All saved nights round to this duration.</span>}
      </div>
      {sleep.nights > 1 && !same && <div className={styles.sleepShortest}>
        <div><p>Shortest recorded sleep</p><strong aria-label={spoken(sleep.shortest.minutes)}>{duration(sleep.shortest.minutes)}</strong></div>
        <div><p>{formatDate(sleep.shortest.day)}</p>{sleep.shortest.ties > 1 && <span>Earliest of {quantity(sleep.shortest.ties, "tied night")}</span>}</div>
      </div>}
      {sleep.nights > 1 && <p className={styles.sleepAverage}>Average night <strong aria-label={spoken(sleep.averageMinutes)}>{duration(sleep.averageMinutes)}</strong></p>}
    </div>
    <p>Longest stretch <strong>{duration(sleep.uninterrupted.minutes)}</strong> · {formatDate(sleep.uninterrupted.day)}
      {sleep.uninterrupted.ties > 1 && ` · Earliest of ${sleep.uninterrupted.ties} ties`}</p>
    {sleep.splitNights > 0 && <p className={styles.note}>Awake time excluded on {quantity(sleep.splitNights, "night")}</p>}
    <p className={styles.note}>{quantity(sleep.nights, "saved night")}{sleep.estimated > 0 ? " · Includes estimates" : ""}</p>
  </>;
}

function StoryDigits({ value }: { value: string }) {
  return <span className={styles.digits}>
    <span className={styles.sr}>{value}</span>
    <span aria-hidden>
      {Array.from(value, (digit, index) => <span key={index} style={{ "--tile": index } as CSSProperties}>{digit}</span>)}
    </span>
  </span>;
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
            return <i key={i} data-day={available} data-logged={count > 0} style={{ "--density": shade, "--cell": Math.max(0, day - 1) } as CSSProperties} />;
          })}</div>
        </div>;
      })}
    </div>
    <figcaption>Brighter squares mean more logs.</figcaption>
  </figure>;
}

function ActivityCard({ activity, total }: { activity: WrappedRecap["leaders"][number]; total: number }) {
  const [flipped, setFlipped] = useState(false);
  const detailsId = useId();
  return (
    <div className={styles.cardScene}>
      <button type="button" className={styles.activityCard}
        aria-label={flipped ? "Show total logs" : "Show activity streak"}
        aria-describedby={detailsId} onClick={() => setFlipped(value => !value)}>
        <span className={styles.cardFaces} data-flipped={flipped}>
          <span className={styles.cardFront} aria-hidden={flipped}>
            <span className={styles.cardLabel}>
              <span>Most logged</span><span className={styles.flipChip}>Streak <Repeat2 size={13} aria-hidden /></span>
            </span>
            <strong className={styles.cardName} title={activity.name}>{activity.name}</strong>
            <span className={styles.cardStats}><b>{quantity(activity.logs, "log")}</b> {percent.format(activity.logs / total)} of your logs</span>
          </span>
          <span className={styles.cardBack} aria-hidden={!flipped}>
            <span className={styles.cardLabel}>
              <span><span className={styles.cardContext} title={activity.name}>{activity.name}</span><small>Best streak</small></span><span className={styles.flipChip}>Logs <Repeat2 size={13} aria-hidden /></span>
            </span>
            <strong>{quantity(activity.streak.days, "day")}</strong>
            <span className={styles.cardStats}>{formatRange(activity.streak.start, activity.streak.end)}
              <span className={styles.cardStamps} aria-hidden>
                {Array.from({ length: Math.min(activity.streak.days, 10) }, (_, index) => <i key={index} />)}
              </span>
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
    const memory = (navigator as Navigator & { deviceMemory?: number }).deviceMemory;
    element?.toggleAttribute("data-economy", memory !== undefined && memory <= 4);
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
  const keyboardMotion = useRef(false);
  const [swipeFrom, setSwipeFrom] = useState<number>();
  const [previewIndex, setPreviewIndex] = useState<number>();
  const [scrollable, setScrollable] = useState(false);
  const snapTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  useEffect(() => () => clearTimeout(snapTimer.current), []);
  const gesture = useRef<{ pointer: number; x: number; y: number; time: number; locked: boolean; travel: number } | null>(null);
  const result = useRef<HTMLHeadingElement>(null);
  const incoming = useRef<HTMLDivElement>(null);
  const outgoing = useRef<HTMLDivElement>(null);
  const pageRoot = useRef<HTMLDivElement>(null);
  const pageAnimation = useRef<Animation | null>(null);
  function leaveScene(previousDirection: "back" | "forward", swipe = false) {
    const source = pageRoot.current;
    const destination = outgoing.current;
    if (!source || !destination) return;
    destination.replaceChildren();
    if (keyboardMotion.current || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;

    // Leave a noninteractive copy so the new chapter can take focus and respond immediately.
    const ghost = source.cloneNode(true) as HTMLElement;
    ghost.removeAttribute("id");
    ghost.querySelectorAll("[id]").forEach(node => node.removeAttribute("id"));
    const palette = getComputedStyle(source);
    for (const token of ["surface", "ink", "accent", "muted", "wash", "rule"]) {
      ghost.style.setProperty(`--${token}`, palette.getPropertyValue(`--${token}`));
    }
    destination.dataset.direction = previousDirection;
    destination.append(ghost);
    const originalScroll = source.querySelector<HTMLElement>(`.${styles.scroll}`);
    const clonedScroll = ghost.querySelector<HTMLElement>(`.${styles.scroll}`);
    if (originalScroll && clonedScroll) clonedScroll.scrollTop = originalScroll.scrollTop;
    const distance = previousDirection === "forward" ? -1 : 1;
    const start = { transform: palette.transform, opacity: 1 };
    const end = {
      transform: `translateX(${distance * 100}%)`,
      opacity: 1,
    };
    const timing = { duration: swipe ? 360 : 440, easing: "cubic-bezier(.23,1,.32,1)", fill: "forwards" as const };
    const exit = ghost.animate([start, end], timing);
    const removeSheet = () => ghost.remove();
    exit.onfinish = removeSheet;
    exit.oncancel = removeSheet;
  }
  function reveal(choice: string) {
    setSwipeFrom(undefined);
    setInstantMotion(keyboardMotion.current);
    leaveScene("forward");
    setGuess(choice);
    requestAnimationFrame(() => result.current?.focus());
  }
  const year = pickedYear ?? recapYear;
  const previousYear = wrapped.years.find(option => option < year);
  const recap = useMemo(() => wrapped.recap(year), [wrapped, year]);
  const { days, logs, leaders, leadersTied, activityStreak, streak, busiestMonths, busiestDay, months, yearToDate } = recap;
  const monthCount = yearToDate ? Number(today.slice(5, 7)) : months.length;
  const top = leaders[0];
  const peakMonth = busiestMonths[0];
  const peakNames = busiestMonths.map(index => month.format(monthDate(index)));
  const peakSummary = peakNames.length > 2 ? `${peakNames.length} months tied` : peakNames.join(" & ");
  const selectedMonth = pickedMonth !== undefined && pickedMonth < monthCount ? pickedMonth : peakMonth;
  const monthCaption = (index: number) => `${month.format(monthDate(index))} · ${quantity(months[index], "log")}${yearToDate && index === monthCount - 1 ? " so far" : ""}`;
  function reset(yearToShow: number) {
    setSwipeFrom(undefined);
    setInstantMotion(keyboardMotion.current);
    leaveScene("back");
    setPickedYear(yearToShow);
    setChapter(undefined);
    setGuess(null);
    setPickedMonth(undefined);
    setDirection("forward");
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
      <div className={styles.number} data-hero="overview"><span>{number.format(days)}</span><small>{days === 1 ? "day" : "days"}</small></div>
      <p>{quantity(logs, "log")} across {quantity(recap.activities, "activity", "activities")}.</p>
      {!sparse && <YearGrid year={year} dailyTotals={recap.dailyTotals} peak={busiestDay?.logs ?? 1} today={today} />}
      {sparse && busiestDay && <>
        <p>{formatDate(busiestDay.day)}</p>
        {shortlist(leaders)}
        {recap.activities > leaders.length && <p className={styles.note}>And {quantity(recap.activities - leaders.length, "more activity", "more activities")}.</p>}
      </>}
      {sparse && historyNote}
    </> : previousYear
      ? <button className={styles.inlineAction} onClick={() => reset(previousYear)}>View {previousYear} recap</button>
      : <p>Log an activity to start building your recap.</p>,
  }];
  if (recap.chapters.story || (recap.sleep?.nights ?? 0) >= 2) {
    slides.unshift({
      id: "cover", label: "Start", title: "Your year in logs.",
      body: <>
        <div className={styles.coverPrint}>
          <div className={styles.coverPattern} aria-hidden />
          <div className={styles.coverStamp}>
            <p className={styles.coverYear}><StoryDigits value={String(year)} /></p>
            {yearToDate && <p className={styles.period}>Through {formatDate(today)}</p>}
          </div>
        </div>
      </>,
    });
  }
  if (top && recap.chapters.story) {
    slides.push({
      id: "top", label: canGuess ? "Guess" : "Top", title: showingGuess ? "What did you log most?" : "Your most-logged activity",
      body: showingGuess ? <div className={styles.guess}>
        <p>Choose an activity to reveal the result.</p>
        {options.map((activity, index) => <button key={activity.id} onClick={() => reveal(activity.id)}
          style={{ "--tile": index } as CSSProperties}>
          <i aria-hidden /> <span>{activity.name}</span>
        </button>)}
      </div> : <>
        {pickedActivity && canGuess && <p className={styles.verdict}>{guess === top.id ? "You got it." : `You picked ${pickedActivity.name}.`}</p>}
        {leadersTied === 1 ? <>
          <ActivityCard activity={top} total={logs} />
          {leaders.length > 1 && shortlist(leaders.slice(1), top.logs)}
        </> : <div className={styles.tiePlaque}>
          <p className={styles.hero}>{leadersTied} activities tied</p>
          <p>{quantity(top.logs, "log")} each</p>
          {shortlist(leaders.slice(0, leadersTied))}
          {leadersTied > leaders.length && <p className={styles.note}>
            And {quantity(leadersTied - leaders.length, "more activity", "more activities")} tied.
          </p>}
        </div>}
        {leadersTied > 1 && leadersTied < leaders.length && shortlist(leaders.slice(leadersTied), top.logs)}
      </>,
    });
  }
  if (streak && activityStreak && recap.chapters.streak) {
    const sameRun = streak.start === activityStreak.start && streak.end === activityStreak.end;
    slides.push({
      id: "streak", label: "Streak", title: "Longest streak", body: <>
        <div className={styles.number}><span>{number.format(streak.days)}</span><small>days in a row</small></div>
        <p className={styles.runDates}>{formatRange(streak.start, streak.end)}</p>
        <p>At least one log each day</p>
        <div className={styles.streakDetails}>
          <div className={styles.streakTrail} data-long={streak.days >= 14} aria-hidden>
            {Array.from({ length: Math.min(streak.days, 28) }, (_, index) =>
              <span key={index} style={{ "--tile": index } as CSSProperties} />)}
          </div>
          <div className={styles.detail}>{sameRun
            ? <p><strong>{activityStreak.name}</strong> was logged every day of this streak.</p>
            : <p><strong>{activityStreak.name}</strong><br />
                Best streak for one activity · {quantity(activityStreak.days, "day")} · {formatRange(activityStreak.start, activityStreak.end)}
              </p>}
          </div>
        </div>
      </>,
    });
  }
  if (recap.chapters.months) {
    slides.push({
      id: "months", label: "Months", title: busiestMonths.length > 1 ? "Months tied for most logs" : "Most logged month", body: <>
        <p className={styles.hero}>{peakSummary}</p>
        <p>{quantity(months[peakMonth], "log")}{busiestMonths.length > 1 ? " each" : ""}</p>
        <ol className={styles.chart} aria-label="Logs by month">
          {months.map((logsInMonth, index) => {
            const partial = yearToDate && index === monthCount - 1;
            const bar = <span className={styles.barTrack} aria-hidden>
              <span data-peak={busiestMonths.includes(index)} data-empty={logsInMonth === 0} data-partial={partial && logsInMonth > 0}
                style={{ height: logsInMonth ? `max(2px, ${logsInMonth / months[peakMonth] * 100}%)` : 0, "--tile": index } as CSSProperties} />
            </span>;
            const label = <span aria-hidden>
              <span className={styles.fullMonth}>{shortMonth.format(monthDate(index))}</span>
              <span className={styles.shortMonth}>{narrowMonth.format(monthDate(index))}</span>
            </span>;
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
      id: "weekdays", label: "Weekdays", title: "Your quietest weekdays",
      body: <WeekdayPrint report={recap.weekdays} />,
    });
  }
  if (recap.sleep) {
    slides.push({
      id: "sleep", label: "Sleep", title: recap.sleep.nights === 1 ? "A night for the record" : "Your nights in numbers",
      body: <SleepPrint sleep={recap.sleep} />,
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
          <p className={styles.recapCount}>{quantity(top.logs, "log")}{leadersTied > 1 ? " each" : ""}</p>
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
          {busiestDay && <div>
            <dt>Peak day</dt>
            <dd><strong>{quantity(busiestDay.logs, "log")} on {formatDate(busiestDay.day)}</strong>
              {busiestDay.ties > 1 && <span>Earliest of {number.format(busiestDay.ties)} tied dates</span>}</dd>
          </div>}
        </dl>
        <div className={styles.ticketStrip} role="img"
          aria-label={`Months with logs: ${months.flatMap((total, index) => total > 0 ? [month.format(monthDate(index))] : []).join(", ")}`}>
          <span aria-hidden>Months with logs</span>
          <div aria-hidden>
            {months.slice(0, monthCount).map((total, index) => <span key={index} title={monthCaption(index)}>
              <i data-printed={total > 0} />
              {narrowMonth.format(monthDate(index))}
            </span>)}
          </div>
        </div>
      </div>,
    });
  }

  const { firstMark, peakDay, doubleAct, comeback, rhythm } = recap.highlights;
  if (firstMark) slides.push({ id: "first", label: "First log", title: "Your first mark.", body: <div className={styles.chapterTicket}>
    <p className={styles.chapterEyebrow}>Where this year began</p><p className={styles.chapterDate}>{formatDate(firstMark.day)}</p>
    <p className={styles.chapterNames}>{firstMark.names.slice(0, 2).join(" + ")}</p>
    {firstMark.names.length > 2 && <p>And {quantity(firstMark.names.length - 2, "more activity", "more activities")}.</p>}
  </div> });
  if (doubleAct) slides.push({ id: "duo", label: "Double act", title: "A familiar double act.", body: <div className={styles.duoPrint}>
    <p className={styles.chapterEyebrow}>Your top two activities by logs</p>
    <p className={styles.duoCount}><b>{number.format(doubleAct.days)}</b> days with logs for both</p>
    <div>{doubleAct.names.map((name, position) => <strong key={position} title={name}><span>{name}</span></strong>)}</div>
  </div> });
  if (peakDay) slides.push({ id: "peak", label: "Biggest day", title: "Most logs in a day", body: <div className={styles.chapterTicket}>
    <div className={styles.peakTotal}>
      <p className={styles.chapterNumber}>{number.format(peakDay.logs)}<small> logs</small></p>
    </div>
    <div>
      <p className={styles.chapterDate}>{formatDate(peakDay.day)}</p>
      <p className={styles.chapterNames}>{peakDay.names.slice(0, 2).join(" + ")}</p>
      {peakDay.names.length > 2 && <p>And {quantity(peakDay.names.length - 2, "more activity", "more activities")}.</p>}
      {peakDay.ties > 1 && <p className={styles.note}>Earliest of {number.format(peakDay.ties)} tied dates.</p>}
    </div>
  </div> });
  if (comeback) slides.push({ id: "comeback", label: "Comeback", title: "Your longest gap between logs", body: <div className={styles.comebackPrint}>
    <div>
      <p><b>{number.format(comeback.days)}</b> days without logs</p>
      <p>{formatRange(shiftDay(comeback.start, 1), shiftDay(comeback.end, -1))}</p>
      {comeback.ties > 1 && <p className={styles.note}>Earliest of {number.format(comeback.ties)} equally long gaps.</p>}
    </div>
    <div>
      <p className={styles.chapterDate}>Next log on {formatDate(comeback.end)}</p>
      <p>{quantity(comeback.logs, "log")} on that date.</p>
    </div>
  </div> });
  if (rhythm && recap.weekdays) {
    const { weekday, weekend } = rhythm;
    const difference = weekday.logged * weekend.dates - weekend.logged * weekday.dates;
    const similar = Math.abs(difference) * 50 < weekday.dates * weekend.dates;
    const title = similar ? "Similar logging rates" : difference > 0 ? "More often on weekdays" : "More often on weekends";
    slides.push({ id: "rhythm", label: "Your rhythm", title, body: <>
      <p className={styles.period}>{formatRange(recap.weekdays.start, recap.weekdays.end)} · Completed days</p>
      <div className={styles.rhythmPrint}>
        {(["weekday", "weekend"] as const).map(group => {
          const { logged, dates } = rhythm[group];
          return <div key={group}><p>{group === "weekday" ? "Weekdays" : "Weekends"}</p><strong>{percent.format(logged / dates)}</strong><i aria-hidden style={{ "--fill": `${100 * logged / dates}%` } as CSSProperties} /><span>{number.format(logged)} of {quantity(dates, "day")} with logs</span></div>;
        })}
      </div>
      <p className={styles.note}>Rates count days with at least one saved log.</p>
    </> });
  }
  const storyOrder = ["cover", "opening", "first", "top", "duo", "peak", "months", "rhythm", "weekdays", "comeback", "streak", "sleep", "recap"];
  slides.sort((a, b) => storyOrder.indexOf(a.id) - storyOrder.indexOf(b.id));

  const index = Math.max(0, slides.findIndex(section => section.id === chapter));
  const slide = slides[index];
  const last = index === slides.length - 1;
  const guessPrompt = showingGuess && slide.id === "top";
  const scene = `${year}-${slide.id}-${guessPrompt}`;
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
    if (!page || instantMotion || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const from = swipeFrom ?? (direction === "forward" ? page.clientWidth : -page.clientWidth);
    const animation = page.animate(
      [{ transform: `translateX(${from}px)` }, { transform: "translateX(0)" }],
      { duration: swipeFrom !== undefined ? 360 : 440, easing: "cubic-bezier(.23,1,.32,1)" },
    );
    pageAnimation.current = animation;
    return () => {
      animation.cancel();
      page.style.removeProperty("transform");
    };
  }, [scene, direction, instantMotion, swipeFrom]);
  useLayoutEffect(() => {
    if (instantMotion || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const copy = incoming.current?.querySelector<HTMLElement>(`.${styles.copy}`);
    if (!copy) return;
    const groups = [styles.guess, styles.sleepHighlights, styles.duoPrint, styles.comebackPrint, styles.recapPoster, styles.chapterTicket, styles.chart];
    const blocks = [...copy.children].flatMap(element =>
      groups.some(group => element.classList.contains(group)) ? [...element.children] : [element],
    ).filter(element => !element.classList.contains(styles.sr));
    const animations = blocks.map((block, position) => block.animate([
      { opacity: 0, transform: `translateY(${slide.id === "streak" ? 26 : 18}px) scale(.98)` },
      { opacity: 1, transform: "translateY(0) scale(1)" },
    ], {
      delay: 100 + Math.min(position, 9) * 85,
      duration: 440,
      easing: "cubic-bezier(.23,1,.32,1)",
      fill: "backwards",
    }));
    return () => animations.forEach(animation => animation.cancel());
  }, [scene, instantMotion]);
  function finishEntrance() {
    for (const animation of pageRoot.current?.getAnimations({ subtree: true }) ?? []) {
      if (animation !== pageAnimation.current && animation.effect?.getTiming().iterations !== Infinity) animation.finish();
    }
  }
  const nextLabels: Record<string, string> = {
    opening: "Start recap", top: canGuess ? "Take a guess" : "See top activities", streak: "See your streak",
    first: "Where it began", duo: "Meet your double act", peak: "See your biggest day", rhythm: "Find your rhythm", comeback: "Your comeback", months: "See your months", weekdays: "See your weekdays", sleep: "See your sleep", recap: "See your recap",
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
    setDirection(nextDirection);
    setChapter(slides[target].id);
    if (document.activeElement?.closest(`.${styles.scroll}`)) {
      requestAnimationFrame(() => result.current?.focus());
    }
  }
  function renderSheet(item: Slide, preview = false) {
    return <>
      <div className={styles.motionPrint} aria-hidden><i /><i /><i /></div>
      <article className={styles.slide} data-direction={direction} data-section={item.id}>
        <div className={styles.copy}>
          {item.id === "opening" && <p className={styles.period}>{yearToDate ? `Year to date · Through ${formatDate(today)}` : `January to December ${year}`}</p>}
          <h2 className={item.id === "recap" ? styles.sr : undefined} tabIndex={-1} ref={preview ? undefined : result}>
            {item.id === "cover" ? <><span className={styles.coverLine}><span>Your year</span></span>{" "}<span className={styles.coverLine}><span>in logs.</span></span></> : item.title}
          </h2>
          {item.body}
        </div>
      </article>
    </>;
  }
  function renderChrome(pageIndex: number, preview = false) {
    return <header className={styles.header}>
      <nav className={styles.progress} aria-label="Recap sections">
        {slides.map(({ id, label }, position) => <button
          key={id} type="button" aria-current={position === pageIndex ? "step" : undefined}
          aria-label={`Step ${position + 1}: ${label}`} title={label}
          data-passed={position <= pageIndex} onClick={() => navigate(position)}
        ><span className={styles.marker} aria-hidden /></button>)}
      </nav>
      {preview
        ? <button type="button" className={styles.close} aria-label="Close Wrapped"><X size={20} aria-hidden /></button>
        : <Dialog.Close className={styles.close} aria-label="Close Wrapped" title="Close Wrapped"><X size={20} aria-hidden /></Dialog.Close>}
    </header>;
  }
  function renderFooter(pageIndex: number) {
    const item = slides[pageIndex];
    const prompt = item.id === "top" && canGuess && guess === null;
    const isLast = pageIndex === slides.length - 1;
    return (
        <footer className={styles.footer}>
          {pageIndex > 0 && <button className={styles.back} aria-label="Previous chapter" onClick={() => navigate(pageIndex - 1)}>
            <ArrowLeft size={22} aria-hidden />
          </button>}
          {item.id === "recap" && <button className={styles.replay} onClick={() => {
            reset(year);
            requestAnimationFrame(() => result.current?.focus());
          }}>Replay</button>}
          <button className={prompt ? styles.replay : styles.primary} onClick={pageIndex === index ? advance : undefined}>
            {prompt ? "Skip guess" : isLast ? "Done" : nextLabels[slides[pageIndex + 1].id]}
            {!isLast && !prompt && <ArrowRight size={20} aria-hidden />}
          </button>
        </footer>
    );
  }
  function snapBack(content: HTMLDivElement) {
    const sheet = pageRoot.current;
    if (!sheet) return;
    sheet.style.transition = "transform 300ms var(--ease-out)";
    sheet.style.transform = "none";
    const story = sheet.closest<HTMLElement>(`.${styles.story}`);
    story?.setAttribute("data-settling", "");
    story?.style.removeProperty("--drag-x");
    clearTimeout(snapTimer.current);
    snapTimer.current = setTimeout(() => {
      setPreviewIndex(undefined);
      story?.removeAttribute("data-settling");
      content.removeAttribute("data-cover-pull");
      sheet.removeAttribute("data-dragging");
      sheet.style.removeProperty("transform");
      sheet.style.removeProperty("transition");
    }, 300);
  }
  function cancelDrag(sheet: HTMLDivElement, pointer: number) {
    const start = gesture.current;
    if (start?.pointer !== pointer) return;
    gesture.current = null;
    if (start.locked) snapBack(sheet);
  }
  return (
    <Dialog.Portal>
      <Dialog.Overlay className={styles.overlay} />
      <Dialog.Content ref={storyContainer}
        className={styles.story}
        data-section={slide.id}
        data-empty={slide.id === "opening" && !logs ? "" : undefined}
        data-motion={instantMotion ? "instant" : "full"}
        onPointerDownCapture={() => { keyboardMotion.current = false; }}
        onKeyDownCapture={event => {
          if (event.key === "ArrowLeft" || event.key === "ArrowRight") keyboardMotion.current = true;
        }}
        onOpenAutoFocus={event => {
          event.preventDefault();
          result.current?.focus();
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
        {previewIndex !== undefined && slides[previewIndex] && <div className={`${styles.page} ${styles.preview}`}
          data-section={slides[previewIndex].id} data-direction={previewIndex > index ? "forward" : "back"} aria-hidden inert
          style={{ "--preview-side": Math.sign(previewIndex - index) } as CSSProperties}
        >
          {renderChrome(previewIndex, true)}
          <div className={styles.stage}><div className={styles.scroll} data-section={slides[previewIndex].id}>
            {renderSheet(slides[previewIndex], true)}
          </div></div>
          {renderFooter(previewIndex)}
        </div>}
        <div className={styles.page} ref={pageRoot} data-section={slide.id}>
          {renderChrome(index)}
        <div className={styles.stage}>
          <div key={`content-${scene}`} ref={incoming} className={styles.scroll} data-section={slide.id}
            tabIndex={scrollable ? 0 : undefined} role={scrollable ? "region" : undefined} aria-label={scrollable ? "Chapter content" : undefined}
            data-swipe={swipeFrom !== undefined ? "" : undefined}
            onPointerDownCapture={finishEntrance}
            onPointerDown={event => {
              if (event.button !== 0 || !event.isPrimary) return;
              clearTimeout(snapTimer.current);
              pageAnimation.current?.finish();
              pageRoot.current?.style.removeProperty("transition");
              pageRoot.current?.style.removeProperty("transform");
              pageRoot.current?.removeAttribute("data-dragging");
              event.currentTarget.removeAttribute("data-cover-pull");
              setPreviewIndex(undefined);
              event.currentTarget.closest(`.${styles.story}`)?.removeAttribute("data-settling");
              gesture.current = !(event.target as Element).closest("button, select, a")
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
                event.currentTarget.setPointerCapture(event.pointerId);
              }
              if (!start.locked || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
              const sheet = pageRoot.current;
              if (!sheet) return;
              const target = index + (dx < 0 ? 1 : -1);
              const canPreview = target >= 0 && target < slides.length && !(dx < 0 && guessPrompt);
              const distance = canPreview ? Math.min(Math.abs(dx), sheet.clientWidth) : Math.min(Math.abs(dx) * .2, 14);
              const travel = Math.sign(dx) * distance;
              start.travel = travel;
              sheet.setAttribute("data-dragging", "");
              setPreviewIndex(canPreview ? target : undefined);
              sheet.closest<HTMLElement>(`.${styles.story}`)?.style.setProperty("--drag-x", `${travel}px`);
              sheet.style.transition = "none";
              sheet.style.transform = `translateX(${travel}px)`;
            }}
            onPointerCancel={event => cancelDrag(event.currentTarget, event.pointerId)}
            onLostPointerCapture={event => {
              // Touch starts with implicit capture on the touched child.
              // Its loss as the sheet captures the pointer is part of the turn.
              if (event.target === event.currentTarget) cancelDrag(event.currentTarget, event.pointerId);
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
              if (swipe && !(dx < 0 && guessPrompt) && target >= 0 && target < slides.length) {
                setPreviewIndex(undefined);
                navigate(target, start.travel);
              } else if (start.locked) {
                snapBack(event.currentTarget);
              }
            }}
          >
            {renderSheet(slide)}
          </div>
        </div>
          {renderFooter(index)}
        </div>
        <p className={styles.sr} role="status">
          Step {index + 1} of {slides.length}. {slide.title}.
          {slide.id === "top" && !showingGuess && top && leadersTied === 1
            ? ` ${guess === top.id ? "You got it. " : ""}${top.name}, ${quantity(top.logs, "log")}.`
            : ""}
        </p>
      </Dialog.Content>
    </Dialog.Portal>
  );
}
