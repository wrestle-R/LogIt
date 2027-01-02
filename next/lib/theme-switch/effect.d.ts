export interface Effect {
  duration: number
  easing?: string
  reverse?: boolean
  over?: boolean
  steps?: number
  clip?: [string, string]
  draw?: (t: number) => string | Record<string, string | number>
  enter?: string
  exit?: string
}
export function frames(options: { dark: boolean; x: number; y: number }): Effect
