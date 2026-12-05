import type { Metadata } from "next";
import styles from "./wrapped-guide.module.css";

export const metadata: Metadata = {
  title: "LogIt Wrapped eligibility",
  description: "See which logs count and which chapters appear in your LogIt recap.",
  robots: { index: false, follow: false },
};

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
            <div><dt>2+ logged days</dt><dd>The full story starts with your calendar and ends with a summary. Extra chapters depend on your logs.</dd></div>
          </dl>
        </section>
      </div>
    </main>
  );
}
