"use client";

import { useMemo, useState } from "react";
import { ArrowLeft } from "lucide-react";
import { Button } from "@/components/ui/button";
import { count, dayKey, goalProgress, shiftDay, total } from "@/lib/model.mjs";

type Activity = { id: string; name: string; color?: number; completions: string[]; dailyCounts?: Record<string, number> };
const formatDate = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", timeZone: "UTC" });
const dateLabel = (day: string) => formatDate.format(new Date(day + "T00:00:00Z"));

export function Statistics({
  habits,
  palette,
  onBack,
  getTotal = total,
}: {
  habits: Activity[];
  palette: string[];
  onBack: () => void;
  getTotal?: (habit: Activity) => number;
}) {
  const [range, setRange] = useState(28);
  const [activity, setActivity] = useState("");
  const selected = useMemo(
    () => (activity ? habits.filter(item => item.id === activity) : habits),
    [activity, habits],
  );
  const today = dayKey();
  const start = shiftDay(today, 1 - range);
  const { counts, perActivityInRange } = useMemo(() => {
    const days = Array.from({ length: range }, (_, i) => shiftDay(start, i));
    const totals = new Array<number>(range).fill(0);
    const byId = new Map<string, number>();
    for (const item of selected) {
      let itemTotal = 0;
      for (let i = 0; i < range; i++) {
        const c = count(item, days[i]);
        totals[i] += c;
        itemTotal += c;
      }
      byId.set(item.id, itemTotal);
    }
    return { counts: totals, perActivityInRange: byId };
  }, [range, selected, start]);
  const totalById = useMemo(() => {
    const map = new Map<string, number>();
    for (const item of habits) map.set(item.id, getTotal(item));
    return map;
  }, [habits, getTotal]);
  const step = range === 7 ? 1 : 7;
  const { bars, barLabels, maxBar, chartAriaLabel, startLabel, todayLabel } = useMemo(() => {
    const barCount = range / step;
    const values = new Array<number>(barCount);
    const labels = new Array<string>(barCount);
    const ariaParts = new Array<string>(barCount);
    let max = 0;
    for (let i = 0; i < barCount; i++) {
      let sum = 0;
      const offset = i * step;
      for (let j = 0; j < step; j++) sum += counts[offset + j];
      values[i] = sum;
      if (sum > max) max = sum;
      const label = `${dateLabel(shiftDay(start, offset))}: ${sum} logs`;
      labels[i] = label;
      ariaParts[i] = label;
    }
    return {
      bars: values,
      barLabels: labels,
      maxBar: max,
      chartAriaLabel: ariaParts.join(", "),
      startLabel: dateLabel(start),
      todayLabel: dateLabel(today),
    };
  }, [counts, range, start, step, today]);
  const logs = counts.reduce((sum, value) => sum + value, 0);
  const activeDays = counts.filter(Boolean).length;
  const best = Math.max(0, ...counts);
  const color = selected.length === 1 ? palette[selected[0].color || 0] : palette[0];
  return (
    <main className="shell stats-page">
      <Button size="sm" variant="ghost" onClick={onBack}><ArrowLeft /> Activities</Button>
      <header className="stats-heading"><h1>Your statistics</h1><p>See how often you showed up.</p></header>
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
        <div><strong>{best}</strong><span>Most logs in a day</span></div>
      </div>
      <section className="stats-chart">
        <h2>Activity over time</h2>
        <p>{step === 1 ? "Logs by day" : "Logs by week"}</p>
        {logs ? <>
          <div className="stats-columns" role="img" aria-label={chartAriaLabel}
            style={{ gridTemplateColumns: `repeat(${bars.length}, minmax(0, 1fr))` }}>
            {bars.map((value, i) => <div key={i} title={barLabels[i]}>
              <span>{value}</span><i style={{ height: Math.max(2, value * 112 / (maxBar || 1)), background: value ? color : "var(--border)" }} />
            </div>)}
          </div>
          <p className="logit-chart-range"><span>{startLabel}</span><span>{todayLabel}</span></p>
        </> : <p className="stats-empty">Your next log will show up here.</p>}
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
    </main>
  );
}
