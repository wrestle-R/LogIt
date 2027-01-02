"use client";

import { Button } from "./ui/button";
import type { useLogItTheme } from "@/lib/use-logit-theme";

export function ThemeToggle({ dark, toggle }: ReturnType<typeof useLogItTheme>) {
  const label = dark ? "Use light theme" : "Use dark theme";
  return (
    <Button
      type="button"
      variant="ghost"
      size="icon"
      className="theme-toggle"
      aria-label={label}
      title={label}
      onClick={toggle}
    >
      <svg aria-hidden="true" viewBox="0 0 12 12" className="size-6" fill="currentColor" shapeRendering="crispEdges">
        {dark ? (
          <path d="M5 0h2v2H5zM1 1h2v2H1zm8 0h2v2H9zM4 3h4v1h1v4H8v1H4V8H3V4h1zM0 5h2v2H0zm10 0h2v2h-2zM1 9h2v2H1zm8 0h2v2H9zm-4 1h2v2H5z" />
        ) : (
          <path d="M5 1h2v1H5v2H4v3h1v2h2v1h3v1H4v-1H2V8H1V5h1V3h2V2h1zM9 2h1v1h1v1h-1v1H9V4H8V3h1z" />
        )}
      </svg>
    </Button>
  );
}
