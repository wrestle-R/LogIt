import { useMemo, useRef, useState, type ReactNode } from "react";
import { Dialog } from "radix-ui";
import { ArrowLeft, ArrowRight, Grid2X2, X } from "lucide-react";
import { prepareWrapped } from "@/lib/wrapped";
import styles from "./wrapped.module.css";

type Activities = Parameters<typeof prepareWrapped>[0];
type Slide = { id: string; title: string; tone: string; body: ReactNode };

const number = new Intl.NumberFormat();
const date = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric", timeZone: "UTC" });
const month = new Intl.DateTimeFormat(undefined, { month: "long", timeZone: "UTC" });
const shortMonth = new Intl.DateTimeFormat(undefined, { month: "short", timeZone: "UTC" });
const dateFromKey = (key: string) => new Date(key + "T00:00:00Z");
const monthDate = (index: number) => new Date(Date.UTC(2000, index, 1));
const formatDate = (key: string) => date.format(dateFromKey(key));
const formatRange = (start: string, end: string) =>
  date.formatRange(dateFromKey(start), dateFromKey(end));
const quantity = (count: number, word: string, plural = word + "s") =>
  `${number.format(count)} ${count === 1 ? word : plural}`;

export function Wrapped({ activities, today, demo }: { activities: Activities; today: string; demo: boolean }) {
  const [open, setOpen] = useState(false);
  return (
    <Dialog.Root open={open} onOpenChange={setOpen}>
      <Dialog.Trigger className={styles.launch}><Grid2X2 size={16} aria-hidden /> LogIt Wrapped</Dialog.Trigger>
      {open && <WrappedStory activities={activities} today={today} demo={demo} onDone={() => setOpen(false)} />}
    </Dialog.Root>
  );
}

function WrappedStory({ activities, today, demo, onDone }: {
  activities: Activities; today: string; demo: boolean; onDone: () => void;
}) {
  const wrapped = useMemo(() => prepareWrapped(activities, today), [activities, today]);
  const [pickedYear, setPickedYear] = useState<number>();
  const [step, setStep] = useState(0);
  const [guess, setGuess] = useState<string | null>(null);
  const gesture = useRef<{ x: number; y: number } | null>(null);
  const result = useRef<HTMLHeadingElement>(null);
  function reveal(choice: string) {
    setGuess(choice);
    requestAnimationFrame(() => result.current?.focus());
  }
  const year = pickedYear && wrapped.years.includes(pickedYear) ? pickedYear : wrapped.years[0];
  const recap = useMemo(() => wrapped.recap(year), [wrapped, year]);
  const { days, logs, leaders, leadersTied, activityStreak, streak, busiestMonths, busiestDay, months, yearToDate } = recap;
  const hasMultipleMonths = months.filter(value => value > 0).length > 1;
  const visibleMonths = yearToDate ? months.slice(0, Number(today.slice(5, 7))) : months;
  const top = leaders[0];
  const peakMonth = busiestMonths[0];
  const canGuess = days > 1 && leadersTied === 1 && leaders.length > 1;
  const showingGuess = canGuess && guess === null;
  const options = [...leaders].sort((left, right) => left.id < right.id ? -1 : Number(left.id > right.id));
  const sparse = days === 1;
  const historyNote = <p className={styles.note}>Includes activities you still track.</p>;
  const slides: Slide[] = [{
    id: "opening", title: logs ? "Days you logged" : "No logs this year", tone: "ink",
    body: logs ? <>
      <div className={styles.number}>{number.format(days)}</div>
      <p>{quantity(logs, "log")} across {quantity(recap.activities, "activity", "activities")}.</p>
      {sparse && busiestDay && <p>{formatDate(busiestDay.day)}{top && recap.activities === 1 ? ` · ${top.name}` : ""}</p>}
      {historyNote}
    </> : <p>{wrapped.years.length > 1 ? "Choose another year to see your logs." : "Log an activity to start building your recap."}</p>,
  }];
  if (top && days > 1) {
    slides.push({
      id: "top", title: showingGuess ? "Guess your most logged activity" : "Most logged", tone: "lime",
      body: showingGuess ? <div className={styles.guess}>
        {options.map(activity => <button key={activity.id} onClick={() => reveal(activity.id)}>{activity.name}</button>)}
        <button className={styles.skip} onClick={() => reveal("")}>Skip guess</button>
      </div> : <>
        {guess && canGuess && <p>{guess === top.id ? "You got it." : "Here's what you logged most."}</p>}
        <p className={styles.hero}>{leadersTied > 1 ? `${leadersTied} activities tied` : top.name}</p>
        <p>{quantity(top.logs, "log")}{leadersTied > 1 ? " each" : ""}</p>
        {leaders.length > 1 && <ul className={styles.leaders}>
          {leaders.slice(leadersTied > 1 ? 0 : 1).map(activity => <li key={activity.id}>
            <span>{activity.name}</span><strong>{quantity(activity.logs, "log")}</strong>
          </li>)}
        </ul>}
      </>,
    });
  }
  if (streak && activityStreak && streak.days > 1) {
    const sameRun = streak.start === activityStreak.start && streak.end === activityStreak.end;
    slides.push({
      id: "streak", title: "Longest streak", tone: "lilac", body: <>
        <div className={styles.number}>{quantity(streak.days, "day")}</div>
        <p>{sameRun ? <>Logging <strong>{activityStreak.name}</strong></> : "Logging at least one activity each day"}<br />{formatRange(streak.start, streak.end)}</p>
        {!sameRun && <p className={styles.detail}><strong>{activityStreak.name}</strong><br />
          Best streak for one activity · {quantity(activityStreak.days, "day")} · {formatRange(activityStreak.start, activityStreak.end)}
        </p>}
        <p className={styles.note}>Streaks count days within {year}.</p>
      </>,
    });
  }
  if (hasMultipleMonths) {
    slides.push({
      id: "months", title: busiestMonths.length > 1 ? "Months tied for most logs" : "Most logged month", tone: "blue", body: <>
        <p className={styles.hero}>{busiestMonths.length > 2 ? `${busiestMonths.length} months tied` : busiestMonths.map(index => month.format(monthDate(index))).join(" & ")}</p>
        <p>{quantity(months[peakMonth], "log")}{busiestMonths.length > 1 ? " each" : ""}</p>
        <ol className={styles.chart} aria-label="Logs by month">
          {visibleMonths.map((logsInMonth, index) => {
            const partial = yearToDate && index === visibleMonths.length - 1;
            return (
              <li key={index} title={`${month.format(monthDate(index))}: ${quantity(logsInMonth, "log")}${partial ? " so far" : ""}`}>
                <span className={styles.sr}>{month.format(monthDate(index))}, {quantity(logsInMonth, "log")}{partial ? " so far" : ""}</span>
                <div className={styles.barTrack} aria-hidden>
                  <div data-peak={busiestMonths.includes(index)} data-partial={partial && logsInMonth > 0}
                    style={{ height: `${logsInMonth / months[peakMonth] * 100}%` }} />
                </div>
                <span aria-hidden>{shortMonth.format(monthDate(index))}</span>
              </li>
            );
          })}
        </ol>
        {yearToDate && <p className={styles.note}>Includes the current month so far.</p>}
      </>,
    });
  }
  if (logs && !sparse) {
    slides.push({
      id: "recap", title: "Your year in LogIt", tone: "ink", body: <>
        <dl className={styles.recap}>
          <div><dt>Days logged</dt><dd>{number.format(days)}</dd></div>
          <div><dt>Total logs</dt><dd>{number.format(logs)}</dd></div>
          <div><dt>Longest streak</dt><dd>{quantity(streak?.days ?? 0, "day")}</dd></div>
          {top && <div><dt>Most logged</dt><dd>{leadersTied > 1 ? `${leadersTied} activities tied` : top.name}</dd></div>}
        </dl>
        {busiestDay && <p>{quantity(busiestDay.logs, "log")} on {formatDate(busiestDay.day)}{busiestDay.ties > 1 ? ` · One of ${busiestDay.ties} days tied` : ""}</p>}
      </>,
    });
  }

  const index = Math.min(step, slides.length - 1);
  const slide = slides[index];
  const last = index === slides.length - 1;
  return (
    <Dialog.Portal>
      <Dialog.Overlay className={styles.overlay} />
      <Dialog.Content
        className={styles.story}
        data-tone={slide.tone}
        onKeyDown={event => {
          if (event.defaultPrevented || (event.target as HTMLElement).closest("select")) return;
          if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
            event.preventDefault();
            setStep(Math.max(0, Math.min(index + (event.key === "ArrowRight" ? 1 : -1), slides.length - 1)));
          }
        }}
      >
        <Dialog.Title className={styles.sr}>LogIt Wrapped</Dialog.Title>
        <Dialog.Description className={styles.sr}>Your annual recap. Use Previous and Next or the arrow keys.</Dialog.Description>
        <header className={styles.header}>
          <span>LogIt Wrapped{demo ? " · Demo" : ""}</span>
          <div>
            <select aria-label="Recap year" value={year} onChange={event => {
              setPickedYear(Number(event.target.value));
              setStep(0);
              setGuess(null);
            }}>
              {wrapped.years.map(option => <option key={option} value={option}>{option}</option>)}
            </select>
            <Dialog.Close aria-label="Close Wrapped"><X size={20} aria-hidden /></Dialog.Close>
          </div>
        </header>
        <nav className={styles.progress} aria-label="Recap sections">
          {slides.map(({ id, title }, position) => <button
            key={id} type="button" aria-current={position === index ? "step" : undefined}
            aria-label={`Step ${position + 1}: ${title}`} title={title}
            data-passed={position <= index} onClick={() => setStep(position)}
          ><span aria-hidden /></button>)}
        </nav>
        <div key={`${year}-${slide.id}`} className={styles.scroll}
          onPointerDown={event => {
            gesture.current = event.pointerType === "touch" && !(event.target as Element).closest("button")
              ? { x: event.clientX, y: event.clientY }
              : null;
          }}
          onPointerCancel={() => { gesture.current = null; }}
          onPointerUp={event => {
            const start = gesture.current;
            gesture.current = null;
            if (!start) return;
            const dx = event.clientX - start.x;
            const dy = event.clientY - start.y;
            if (Math.abs(dx) > 48 && Math.abs(dx) > Math.abs(dy) * 1.5) {
              setStep(Math.max(0, Math.min(index + (dx < 0 ? 1 : -1), slides.length - 1)));
            }
          }}
        >
          <article key={slide.id} className={styles.slide}>
            <div className={styles.tiles} aria-hidden><i /><i /><i /><i /><i /></div>
            <div className={styles.copy}>
              <p className={styles.period}>{yearToDate ? `Year to date · Through ${formatDate(today)}` : String(year)}</p>
              <h2 tabIndex={-1} ref={result}>{slide.title}</h2>
              {slide.body}
            </div>
          </article>
        </div>
        <footer className={styles.footer}>
          <button disabled={index === 0} onClick={() => setStep(index - 1)}><ArrowLeft size={16} aria-hidden /> Previous</button>
          <span aria-hidden>{index + 1} / {slides.length}</span>
          <button onClick={last ? onDone : () => setStep(index + 1)}>
            {last ? "Done" : "Next"}{!last && <ArrowRight size={16} aria-hidden />}
          </button>
        </footer>
        <p className={styles.sr} role="status">Step {index + 1} of {slides.length}. {slide.title}.</p>
      </Dialog.Content>
    </Dialog.Portal>
  );
}
