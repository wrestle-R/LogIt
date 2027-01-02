"use client";

import { useState, type CSSProperties } from "react";
import { BookOpen, ChevronLeft, ChevronRight, Flame, Footprints, NotebookPen } from "lucide-react";
import { examples, sampleCount } from "@/lib/demo-habits";
import { palette } from "@/app/dashboard-shared";
import { Button } from "./ui/button";
import "./habit-preview.css";

const icons = [BookOpen, Footprints, NotebookPen];
const samples = examples.map((example, index) => {
  const counts = Array.from({ length: 364 }, (_, i) => sampleCount(index, 363 - i));
  return { ...example, counts, days: counts.filter(Boolean).length, recentDays: counts.slice(-182).filter(Boolean).length };
});

export function HabitPreview() {
  const [index, setIndex] = useState(0);
  const { color, name, counts, days, recentDays, streak } = samples[index];
  const Icon = icons[index];
  function step(offset: number) {
    setIndex(current => (current + offset + samples.length) % samples.length);
  }
  return (
    <section className="sample" aria-label="Sample activity history" style={{ "--ink": palette[color] } as CSSProperties}>
      <div className="sample-title">
        <div aria-live="polite" aria-atomic="true">
          <Icon aria-hidden size={22} />
          <h2>{name}</h2>
          <span><Flame aria-hidden size={16} /> {streak} day streak</span>
          <span className="sr-only">{days} active days in 52 weeks</span>
        </div>
        <div>
          <Button variant="ghost" size="icon" aria-label="Previous example" onClick={() => step(-1)}><ChevronLeft /></Button>
          <Button variant="ghost" size="icon" aria-label="Next example" onClick={() => step(1)}><ChevronRight /></Button>
        </div>
      </div>
      <div className="sample-grid" aria-hidden="true">
        {counts.map((level, i) => <i key={i} data-level={level} />)}
      </div>
      <div className="sample-caption">
        <span className="sample-year">{days} active days in 52 weeks</span>
        <span className="sample-half">{recentDays} active days in 26 weeks</span>
        <span aria-hidden="true">Less {[0, 1, 2, 3, 4].map(n => <i key={n} data-level={n} />)} More</span>
      </div>
    </section>
  );
}
