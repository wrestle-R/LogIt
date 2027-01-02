"use client";

import { Moon, Sun } from "lucide-react";
import { Button } from "./ui/button";
import { Hint } from "@/app/dashboard-shared";
import type { useLogItTheme } from "@/lib/use-logit-theme";

export function ThemeToggle({ dark, toggle }: ReturnType<typeof useLogItTheme>) {
  const label = dark ? "Use light theme" : "Use dark theme";
  return (
    <Hint label={label}>
      <Button type="button" variant="ghost" size="icon" className="theme-toggle" aria-label={label} onClick={toggle}>
        <span data-active={dark}><Moon /></span><span data-active={!dark}><Sun /></span>
      </Button>
    </Hint>
  );
}
