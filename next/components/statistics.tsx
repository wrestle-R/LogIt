"use client";

import { useMemo, useState } from "react";
import { Button } from "@/components/ui/button";
import { dayKey, goalProgress, total } from "@/lib/model.mjs";
import { summarizeStatistics } from "@/lib/statistics";

type Activity = { id: string; name: string; color?: number; completions: string[]; dailyCounts?: Record<string, number> };

export function Statistics({
  habits,
  palette,
  getTotal = total,
}: {
  habits: Activity[];
  palette: string[];
  getTotal?: (habit: Activity) => number;
}) {
  const [range, setRange] = useState(28);
  const [activity, setActivity] = useState("");
  const selected = useMemo(
    () => (activity ? habits.filter(item => item.id === activity) : habits),
    [activity, habits],
  );
  const today = dayKey();
  const {
    step,
    perActivityInRange,
    bars,
    barDates,
    compactBarDates,
    maxBar,
    chartAriaLabel,
    startLabel,
    todayLabel,
    logs,
    activeDays,
    best,
  } = useMemo(() => summarizeStatistics(selected, range, today), [selected, range, today]);
  const totalById = useMemo(() => {
    const map = new Map<string, number>();
    for (const item of habits) map.set(item.id, getTotal(item));
    return map;
  }, [habits, getTotal]);
  const color = selected.length === 1 ? palette[selected[0].color || 0] : palette[0];
  return (
    <>
      <div className="stats-heading"><h1>Your statistics</h1><p>See how often you showed up.</p></div>
      <div className="stats-filters">
        <div className="stats-segments" role="group" aria-label="Time range">
          {[7, 28, 84].map(days => <Button key={days} size="sm" variant={range === days ? "secondary" : "ghost"}
            aria-pressed={range === days} onClick={() => setRange(days)}>{days} days</Button>)}
        </div>
        <select aria-label="Activity" className="logit-select" value={activity} onChange={event => setActivity(event.target.value)}>
          <option value="">All activities</option>
          {habits.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
        </select>
      </div>
      <div className="stats-metrics">
        <div><strong>{logs}</strong><span>Logs</span></div>
        <div><strong>{activeDays}<small> / {range}</small></strong><span>Active days</span></div>
        <div><strong>{best}</strong><span>Daily high</span></div>
      </div>
      <section className="stats-chart">
        <h2>Activity over time</h2>
        <p>{step === 1 ? "Logs by day" : "Logs by week"} · {startLabel}–{todayLabel}</p>
        {logs ? (
          <div className="stats-columns" data-bar-count={bars.length} role="img" aria-label={chartAriaLabel}
            style={{ gridTemplateColumns: `repeat(${bars.length}, minmax(0, 1fr))` }}>
            {bars.map((value, i) => <div className="stats-column" key={i}>
              <div className="stats-bar">
                <span>{value}</span>
                <i style={{ height: Math.max(2, value * 112 / maxBar), background: value ? color : "var(--border)" }} />
              </div>
              <span className="stats-bar-date">
                <span className="stats-date-full">{barDates[i]}</span>
                <span className="stats-date-compact">{compactBarDates[i]}</span>
              </span>
            </div>)}
          </div>
        ) : <p className="stats-empty">Your next log will show up here.</p>}
      </section>
      <section className="stats-breakdown">
        <h2>By activity</h2>
        {selected.map(item => {
          const inRange = perActivityInRange.get(item.id) || 0;
          const goal = goalProgress(item, today);
          return <div key={item.id} className="stats-activity">
            <i style={{background: palette[item.color || 0]}} aria-hidden />
            <div><h3>{item.name}</h3><p>{totalById.get(item.id) ?? 0} all time{goal && ` · ${goal.logged} of ${goal.target} ${goal.period === "weekly" ? "this week" : "today"}`}</p></div>
            <strong>{inRange}<small> logs</small></strong>
          </div>;
        })}
        {!selected.length && <p>Add an activity to start tracking it.</p>}
      </section>
    </>
  );
}
