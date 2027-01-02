"use client";

import type { ReactElement } from "react";
import { Badge } from "@/components/ui/badge";
import {
  Tooltip,
  TooltipContent,
  TooltipTrigger,
} from "@/components/ui/tooltip";
import type { WrappedSleepSummary } from "@/lib/wrapped";

export type Goal = { period: "daily" | "weekly"; target: number; since: string };
export type Habit = {
  goal?: Goal | null;
  logOps?: Record<string, boolean>;
  id: string;
  name: string;
  completions: string[];
  dailyCounts?: Record<string, number>;
  sleepSummaries?: Record<string, WrappedSleepSummary>;
  order: number;
  color?: number;
  longestStreak?: number;
  userId?: string;
};

export const palette = [
  "#4ade80",
  "#22d3ee",
  "#60a5fa",
  "#a78bfa",
  "#f472b6",
  "#fb7185",
  "#fb923c",
  "#facc15",
  "#a3e635",
  "#2dd4bf",
];

export const names = [
  "Green",
  "Cyan",
  "Blue",
  "Violet",
  "Pink",
  "Rose",
  "Orange",
  "Yellow",
  "Lime",
  "Teal",
];

export function Hint({
  label,
  children,
}: {
  label: string;
  children: ReactElement;
}) {
  return (
    <Tooltip>
      <TooltipTrigger asChild>{children}</TooltipTrigger>
      <TooltipContent>{label}</TooltipContent>
    </Tooltip>
  );
}

export function Definition({ heading: Heading = "h2" }: { heading?: "h1" | "h2" }) {
  return (
    <section className="persistence" aria-labelledby="persistence-title">
      <div className="definition-title">
        <Heading id="persistence-title">persistence</Heading>
        <span>/pərˈsɪstəns/</span>
      </div>
      <Badge variant="secondary">noun</Badge>
      <p>
        the fact of continuing in an opinion or course of action in spite of
        difficulty or opposition.
      </p>
      <p className="definition-quote">
        “Persistence and endurance will make you omnipotent.”
      </p>
    </section>
  );
}
