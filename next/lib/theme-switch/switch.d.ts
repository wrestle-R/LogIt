import type { frames } from './effect'

export function upcoming(dark: boolean): boolean
export function switchTheme(
  event: { currentTarget: EventTarget | null; detail: number; clientX?: number; clientY?: number },
  effect: typeof frames,
  dark: boolean,
  applyTheme: () => void | Promise<void>,
): void
