import type { Metadata } from "next";
import styles from "./wrapped-guide.module.css";

export const metadata: Metadata = {
  title: "LogIt Wrapped eligibility",
  description: "See which logs count and which chapters appear in your LogIt recap.",
  robots: { index: false, follow: false },
};

const questions = [
  { question: "Why do different people get different chapters?", answer: "Chapters follow the data. First log and biggest day need multiple logged dates. The double act needs at least three dates shared by your top two activities and a clear top activity. Rhythm needs four weeks of history and five logged dates. A comeback needs at least seven dates without logs followed by a logged return. Sparse histories stay short." },
  { question: "What music plays during Wrapped?", answer: "Wrapped plays short highlight clips. Use the speaker to mute or resume, and Next song to change tracks. Chill is by Alex McCulloch (Pro Sensory), released under CC0 on OpenGameArt.org. The other four tracks are owner-provided song excerpts, not CC0 music. Music stops when you close Wrapped." },
  {
    question: "When can I open Wrapped?",
    answer: "Each year’s Wrapped opens December 25. The entry card appears above your activities until you open it. After that, replay it from Settings. The opened state is remembered on this device. The released recap stays available through the next year; the next recap unlocks on December 25.",
  },
  {
    question: "Which entries count?",
    answer: "Wrapped uses the history of activities you still track. Logs recorded by hand or saved by automatic tracking count once they appear in that history. Deleted activities and dates after today are left out. Older checkmarks count as one log unless there is a positive count for the same activity and date.",
  },
  {
    question: "What's the difference between logs and days logged?",
    answer: "A log is one recorded count. A day logged is a calendar date with at least one log. Five logs split across two activities on the same date still count as one day logged.",
  },
  {
    question: "When do I get the guessing game?",
    answer: "You need at least two logged days, two activities with logs, and one clear leader by total logs. A single activity goes straight to its result. Tied leaders get a shared result.",
  },
  {
    question: "How do you calculate the longest streak?",
    answer: "A streak counts consecutive dates within the recap year. The main streak uses any logged activity on each date. The best streak for one activity needs a log for that same activity every day. The streak chapter appears when you have at least two consecutive logged dates.",
  },
  {
    question: "What decides my busiest month or day?",
    answer: "Wrapped compares total logs. The month chapter appears when at least two months have logs. It marks the current month as in progress and shows all peak months in the chart. If peak days tie, the summary shows the earliest date and tells you how many days tied.",
  },
  {
    question: "How do you find my quietest weekdays?",
    answer: "Wrapped looks at complete dates in the recap year, starting with your first observed activity log or January 1, whichever is later. Each weekday compares dates with no activity logs against all its dates in that window. A tie stays a tie. Shorter windows show counts, and the ranking starts after 14 dates. An empty window has no weekday chapter. A date without a log says nothing about which activities you planned or did.",
  },
  {
    question: "When does the sleep chapter appear?",
    answer: "On the web it appears when the year has saved sleep summaries. Android also shows it for the current year when sleep tracking is enabled and there are no nights to summarize yet. The chapter uses up to one completed sleep interval per recorded date, including valid nights that ended today. It shows your shortest and longest recorded nights with dates, plus the average across saved nights. Ties are preserved; one saved night is shown without inventing a comparison. Estimates and edited entries are included.",
  },
  {
    question: "Can anyone else see my stats here?",
    answer: "This page explains the rules. Your personal recap opens inside your signed-in LogIt dashboard or app. A local demo uses its own sample history.",
  },
];

const examples = [
  ["Ten logs on one day", "You get the short recap, even if those logs span several activities."],
  ["One activity on Friday and Saturday", "You get the full story and a two-day streak. Wrapped shows your top activity directly."],
  ["Two activities tie across January and February", "You get a shared top result and the months chapter. You get a streak chapter if any logged dates are consecutive."],
];

export default function WrappedGuide() {
  return (
    <main className={styles.guide}>
      <div className={styles.inner}>
        <header className={styles.cover}>
          <p className={styles.brand}>LogIt Wrapped</p>
          <h1>Your logs.<br />Your year.</h1>
          <p>See what counts toward your recap and why some chapters appear only in certain years.</p>
        </header>
        <section aria-labelledby="eligibility" className={styles.section}>
          <h2 id="eligibility">What will I see?</h2>
          <dl className={styles.thresholds}>
            <div><dt>0 logged days</dt><dd>An empty recap. You can still choose an earlier year with logs.</dd></div>
            <div><dt>1 logged day</dt><dd>A short recap with the date, your total and the activities you logged.</dd></div>
            <div><dt>2+ logged days</dt><dd>You get the full story with a calendar, your most-logged activities and a summary. Extra chapters depend on your logs.</dd></div>
          </dl>
        </section>
        <section aria-labelledby="examples" className={styles.section}>
          <h2 id="examples">A few examples</h2>
          <dl className={styles.examples}>
            {examples.map(([history, outcome]) => <div key={history}><dt>{history}</dt><dd>{outcome}</dd></div>)}
          </dl>
        </section>
        <section aria-labelledby="questions" className={styles.section}>
          <h2 id="questions">Wrapped questions</h2>
          <div className={styles.questions}>
            {questions.map(({ question, answer }) => <details key={question}>
              <summary>{question}</summary>
              <p>{answer}</p>
            </details>)}
          </div>
        </section>
      </div>
    </main>
  );
}
