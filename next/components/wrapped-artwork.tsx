import { useLayoutEffect, useRef } from "react";
import styles from "./wrapped.module.css";

// The gap and closing ticket print once. The other motifs loop.
const cycles = { wave: 8400, burst: 6800, loops: 11200, pair: 7400, night: 12600, gap: 810, streak: 5800, share: 11200, rhythm: 12600, year: 940 };
type Motif = keyof typeof cycles;
const tau = Math.PI * 2;
// Keep the title clear as it wraps beside the crescent.
const nightStars = [[.72, .15], [.82, .06], [.97, .11], [.94, .36], [.74, .86], [.69, .72], [.98, .55], [.88, .96]];

function paintArtwork(ctx: CanvasRenderingContext2D, motif: Motif, ink: string, accent: string,
  phase: number, tiles: number, marks: readonly number[], settling: number) {
  const { width, height } = ctx.canvas;
  ctx.clearRect(0, 0, width, height);
  const angle = phase * tau;
  const drift = .5 - .5 * Math.cos(angle);
  if (motif === "share" || motif === "rhythm") {
    // A hundred punched shapes per band. Filled stamps show the share.
    const bands = motif === "share" ? 1 : 2;
    const columns = 20;
    const pitch = width / columns;
    const band = height / bands;
    const size = Math.min(pitch, band / 6.8);
    const amplitude = .33 + .10 * Math.cos(settling * Math.PI);
    ctx.lineWidth = size * .085;
    for (let b = 0; b < bands; b++) {
      ctx.fillStyle = ctx.strokeStyle = b ? accent : ink;
      const amount = Math.round(marks[b] * 100);
      for (let i = 0; i < 100; i++) {
        const col = Math.floor(i / 5), row = i % 5;
        const curve = (col / columns + (b ? phase : -phase)) * tau;
        const pulse = Math.sin(curve + row * .21);
        const x = (col + .5) * pitch;
        const y = band * (b + .5) + (row - 2) * size + pulse * (band - 5 * size) * amplitude;
        const radius = size * (.39 + .044 * Math.cos(curve));
        ctx.save();
        ctx.translate(x, y);
        ctx.rotate(pulse * .29);
        if (i < amount) ctx.fillRect(-radius, -radius, 2 * radius, 2 * radius);
        else ctx.strokeRect(-radius, -radius, 2 * radius, 2 * radius);
        ctx.restore();
      }
    }
    return;
  }
  if (motif === "gap") {
    // One mark for every date between the last log and the return.
    const radius = Math.min(width, height) * .48;
    const step = tau * .82 / tiles;
    const start = tau * .34;
    for (let i = 0; i < tiles; i++) {
      const at = start + step * i;
      const fill = Math.min(1, Math.max(0, phase * (tiles + 2) - i) / 3);
      ctx.beginPath();
      ctx.arc(width / 2, height / 2, radius * .855, at + step * .05, at + step * .95);
      ctx.lineWidth = radius * .265;
      ctx.strokeStyle = accent;
      ctx.stroke();
      if (fill) {
        ctx.lineWidth = radius * .265 * fill;
        ctx.strokeStyle = ink;
        ctx.stroke();
      }
      ctx.beginPath();
      ctx.arc(width / 2, height / 2, radius * .663, at + step * .05, at + step * .95);
      ctx.lineWidth = radius * .048;
      ctx.strokeStyle = accent;
      ctx.stroke();
    }
    return;
  }
  if (motif === "year") {
    const columns = Math.ceil(marks.length / 7);
    const pitch = Math.min(width / columns, height / 10);
    const left = (width - columns * pitch) / 2;
    const amplitude = Math.min((height - 9 * pitch) / 2, width * .095);
    const settle = (1 - Math.cos(phase * Math.PI)) / 2;
    for (let col = 0; col < columns; col++) {
      const x = left + col * pitch;
      const u = (col + .5) / columns;
      const wave = Math.sin(angle + u * tau);
      const y = height / 2 + amplitude * (wave * (1 - settle) + (1 - 2 * u) * settle);
      ctx.fillStyle = ink;
      ctx.fillRect(x, y - pitch * 4.5, pitch + .6, pitch * 9);
      for (let row = 0; row < 7; row++) {
        const mark = marks[col * 7 + row];
        if (mark === undefined) break;
        ctx.fillStyle = mark === 2 ? accent : "#faf0d9";
        ctx.globalAlpha = mark ? 1 : .19;
        ctx.fillRect(x + pitch * .08, y + (row - 3.42) * pitch, pitch * .84, pitch * .84);
      }
      ctx.globalAlpha = 1;
    }
    return;
  }
  if (motif === "burst") {
    for (let layer = 0; layer < 2; layer++) {
      ctx.beginPath();
      for (let i = 0; i < 48; i++) {
        const ray = (i + layer * .65) * Math.PI / 24 + angle * (layer === 0 ? 3 : -2) / 24;
        const radius = i % 2 === 0 ? 1 : .8;
        ctx.lineTo(width * (.5 + Math.cos(ray) * (.64 - layer * .08) * radius),
          height * (.5 + Math.sin(ray) * (.5 - layer * .05) * radius));
      }
      ctx.closePath();
      ctx.fillStyle = layer === 0 ? accent : ink;
      ctx.fill();
    }
    return;
  }
  if (motif === "loops" || motif === "pair") {
    const pair = motif === "pair";
    ctx.lineWidth = Math.min(width * .034, height * .052);
    // Thread the second ring through the first on the double-act poster.
    for (let pass = 0; pass < (pair ? 3 : 2); pass++) {
      const side = pass % 2;
      ctx.save();
      if (pass === 2) {
        ctx.beginPath();
        ctx.rect(0, height / 2, width, height / 2);
        ctx.clip();
      }
      ctx.strokeStyle = side === 0 ? ink : accent;
      const sign = side ? -1 : 1;
      const x = width * (.5 - sign * (pair ? .24 + .04 * Math.cos(angle) : .29));
      const y = height * (.5 + sign * (pair ? .05 * Math.sin(angle) : -.055 * Math.cos(angle)));
      for (let i = 0; i < 5; i++) {
        ctx.beginPath();
        ctx.ellipse(x, y, width * (.42 - .069 * i), height * (.435 - .073 * i),
          pair ? 0 : .08 * Math.sin(angle + .25 * i), 0, tau);
        ctx.stroke();
      }
      ctx.restore();
    }
    return;
  }
  if (motif === "night") {
    const radius = Math.min(width * .25, height * .45);
    const x = width * .92;
    const y = height * (.52 - .07 * drift);
    ctx.fillStyle = ink;
    ctx.beginPath();
    ctx.arc(x, y, radius, 0, Math.PI * 2);
    ctx.fill();
    ctx.globalCompositeOperation = "destination-out";
    ctx.beginPath();
    ctx.arc(x + radius * .38, y - radius * .34, radius * .92, 0, Math.PI * 2);
    ctx.fill();
    ctx.globalCompositeOperation = "source-over";
    nightStars.forEach(([left, top], i) => {
      const sx = width * left, sy = height * top;
      const pulse = .5 + .5 * Math.sin(i * 2.6 + angle * 3);
      ctx.globalAlpha = .42 + pulse * .58;
      ctx.beginPath();
      if (i % 3 === 0) {
        const size = radius * (.05 + .055 * pulse);
        ctx.moveTo(sx, sy - size);
        ctx.quadraticCurveTo(sx, sy, sx + size, sy);
        ctx.quadraticCurveTo(sx, sy, sx, sy + size);
        ctx.quadraticCurveTo(sx, sy, sx - size, sy);
        ctx.quadraticCurveTo(sx, sy, sx, sy - size);
      } else ctx.arc(sx, sy, width * .0035 * (1 + pulse), 0, tau);
      ctx.fill();
    });
    ctx.globalAlpha = 1;
    return;
  }

  if (motif === "streak") {
    const count = tiles;
    const columns = count <= 14 ? count : count <= 28 ? 7 : count <= 84 ? 14 : 28;
    const rows = Math.ceil(count / columns);
    const cell = width / columns;
    const size = Math.min(cell * .94, height * .64 / rows);
    for (let i = 0; i < count; i++) {
      const x = (i % columns + .5) * cell;
      const pulse = Math.sin(i % columns * .65 - angle);
      const y = height * (.5 + .15 * pulse) + (Math.floor(i / columns) - (rows - 1) / 2) * size;
      const radius = size * (.41 + .06 * pulse);
      ctx.fillStyle = i % 7 === 6 || i === count - 1 ? accent : ink;
      for (let echo = rows === 1 ? 3 : 0; echo >= 0; echo--) {
        ctx.globalAlpha = 1 - .28 * echo;
        ctx.fillRect(x - radius, y - radius - echo * size * .24, radius * 2, radius * 2);
      }
    }
    ctx.globalAlpha = 1;
    return;
  }
  function edge(x: number, row: number) {
    const angle = (x - phase) * tau + .55;
    return height * (.5 + .21 * Math.sin(angle) + (row - .5) * (.42 + .14 * Math.cos(angle)));
  }
  for (let i = 0; i < 20; i++) {
    const shift = -phase / 4;
    const left = i / 16 + shift;
    const right = (i + .94) / 16 + shift;
    for (let j = 0; j < 6; j++) {
      const top = j / 6;
      const bottom = (j + .94) / 6;
      ctx.fillStyle = (i + j) % 2 === 0 ? ink : accent;
      ctx.beginPath();
      ctx.moveTo(left * width, edge(left, top));
      ctx.lineTo(right * width, edge(right, top));
      ctx.lineTo(right * width, edge(right, bottom));
      ctx.lineTo(left * width, edge(left, bottom));
      ctx.closePath();
      ctx.fill();
    }
  }
}

const empty: readonly number[] = [];

export function WrappedArtwork({ motif = "wave", tiles = 0, marks = empty }: {
  motif?: Motif; tiles?: number; marks?: readonly number[];
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  const data = useRef(marks);
  data.current = marks;
  useLayoutEffect(() => {
    const canvas = ref.current;
    const ctx = canvas?.getContext("2d");
    if (!canvas || !ctx) return;
    const palette = getComputedStyle(canvas);
    const ink = palette.color;
    const accent = palette.getPropertyValue("--art-accent").trim();
    const reduced = matchMedia("(prefers-reduced-motion: reduce)");
    const parent = canvas.closest<HTMLElement>("[data-motion]");
    const preview = canvas.closest("[inert]");
    const start = performance.now();
    const oneShot = motif === "gap" || motif === "year";
    let frame = 0;
    function redraw() {
      if (!ctx || !ctx.canvas.width || !ctx.canvas.height) return;
      const animate = !reduced.matches && !preview && parent?.dataset.motion !== "instant" && !document.hidden;
      const elapsed = performance.now() - start;
      const phase = oneShot
        ? animate ? Math.max(0, Math.min(1, (elapsed - 320) / cycles[motif])) : preview && !reduced.matches ? 0 : 1
        : animate ? elapsed % cycles[motif] / cycles[motif] : 0;
      const settling = animate ? Math.min(1, elapsed / 940) : preview && !reduced.matches ? 0 : 1;
      paintArtwork(ctx, motif, ink, accent, phase, tiles, data.current, settling);
      if (animate && phase < 1) frame = requestAnimationFrame(redraw);
    }
    function resize() {
      if (!canvas) return;
      cancelAnimationFrame(frame);
      const density = Math.min(2, devicePixelRatio);
      canvas.width = Math.round(canvas.clientWidth * density);
      canvas.height = Math.round(canvas.clientHeight * density);
      redraw();
    }
    const observer = new ResizeObserver(resize);
    observer.observe(canvas);
    reduced.addEventListener("change", resize);
    document.addEventListener("visibilitychange", resize);
    resize();
    return () => {
      observer.disconnect();
      cancelAnimationFrame(frame);
      reduced.removeEventListener("change", resize);
      document.removeEventListener("visibilitychange", resize);
    };
  }, [motif, tiles]);
  return <div className={styles.artwork} aria-hidden><canvas ref={ref} /></div>;
}
