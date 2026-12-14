import type { Metadata } from "next";
import styles from "./wrapped-guide.module.css";

export const metadata: Metadata = {
  title: "LogIt Wrapped eligibility",
  description: "See which logs count and which chapters appear in your LogIt recap.",
  robots: { index: false, follow: false },
};

const questions = [
  { question: "Why do different people get different chapters?", answer: "Chapters follow your history. Your first log and biggest day need multiple logged dates. A double act needs two clear leaders with at least three dates in common. A comeback needs at least seven days without logs followed by a day you logged again." },
  {
    question: "When can I open Wrapped?",
    answer: "Each year’s Wrapped opens December 25. If you have logs or saved nights for that year, the card appears above your activities until you open it on this device. Settings lets you replay your latest available recap.",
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
    answer: "Wrapped compares total logs. The month chapter appears when at least two months have logs. It marks the current month as in progress and shows all peak months in the chart. Tap a month to see its total. The biggest day gets a chapter when you have logged on multiple days and recorded at least two logs on one day. If dates tie, Wrapped shows the earliest and tells you how many tied.",
  },
  {
    question: "How does my weekly breakdown work?",
    answer: "Wrapped counts each completed date with a log once. It starts on January 1 or your first log, whichever is later. After 14 full days and at least two logged dates, you can see how many Mondays, Tuesdays and other days you logged. Days with the same count tie.",
  },
  {
    question: "When do I see my weekday and weekend rhythm?",
    answer: "After four weeks and five logged dates, Wrapped compares the percentage of weekdays you logged with the percentage of weekend days you logged. If the rates differ by less than two percentage points, they appear together in the weekly breakdown. A larger difference gets its own chapter.",
  },
  {
    question: "When does the sleep chapter appear?",
    answer: "One saved night is enough. Wrapped counts one completed night per date, including nights that ended today. It adds up your sleep stretches and leaves out time awake. When you have more than one night, you can compare your longest and shortest nights with your average. Estimates and edited entries count too.",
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
            <div><dt>0 logged days</dt><dd>Saved nights still get a sleep recap. Without any logs or saved nights, there’s no recap for that year.</dd></div>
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
