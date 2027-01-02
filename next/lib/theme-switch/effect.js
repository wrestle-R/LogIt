// Pixel transition from wrestle-R/Theme-Toggles (3e0b78e).
export function frames({ dark }) {
  const unit = Math.max(7, Math.ceil(innerWidth / 135))
  const height = Math.min(innerHeight * 0.15, innerWidth * 0.14)

  function horizon(offset) {
    const edge = ['0 0', '100% 0']
    for (let x = innerWidth; x > 0; x -= unit) {
      const t = x / innerWidth
      const wave = 0.75 * Math.cos(Math.PI * t) + 0.25 * Math.sin(9 * t)
      const y = offset + Math.round(height * wave / unit) * unit
      const left = x - unit
      edge.push(`${x}px ${y}px`, `${left}px ${y}px`)
      // Trace a detached square, then retrace the connecting edge.
      if (Math.round(x / unit) % 2) {
        edge.push(
          `${left}px ${y + unit}px`, `${x}px ${y + unit}px`,
          `${x}px ${y + 2 * unit}px`, `${left}px ${y + 2 * unit}px`,
          `${left}px ${y}px`
        )
      }
    }
    return `polygon(evenodd, ${edge.join(',')})`
  }

  const pad = height + 3 * unit
  return {
    clip: [horizon(-pad), horizon(innerHeight + pad)],
    reverse: !dark,
    duration: 420, // 2.6 × the 160 ms log button transition
    easing: 'ease-in-out'
  }
}
