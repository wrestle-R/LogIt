"use client";

import { useEffect, useState, type MouseEvent } from "react";
import { flushSync } from "react-dom";
import { frames } from "./theme-switch/effect";
import { switchTheme, upcoming } from "./theme-switch/switch";

export function useLogItTheme() {
  const [dark, setDark] = useState(true);
  useEffect(() => {
    const sync = () => setDark(document.documentElement.classList.contains("dark"));
    sync();
    window.addEventListener("pageshow", sync);
    return () => window.removeEventListener("pageshow", sync);
  }, []);

  function toggle(event: MouseEvent<HTMLButtonElement>) {
    const next = !upcoming(dark);
    switchTheme(event, frames, next, () => {
      document.documentElement.classList.toggle("dark", next);
      flushSync(() => setDark(next));
      try {
        localStorage.setItem("logit-theme", next ? "dark" : "light");
      } catch { /* The theme still works with storage disabled. */ }
    });
  }

  return { dark, toggle };
}
