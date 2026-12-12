import { useLayoutEffect, useRef } from "react";
import styles from "./wrapped.module.css";

type Motif = "wave" | "burst" | "loops" | "night" | "gap" | "streak";

function paintArtwork(ctx: CanvasRenderingContext2D, motif: Motif, ink: string, accent: string, phase: number) {
  const { width, height } = ctx.canvas;
  ctx.clearRect(0, 0, width, height);
  if (motif === "burst") {
    for (let layer = 0; layer < 2; layer++) {
      ctx.beginPath();
      for (let i = 0; i < 48; i++) {
        const angle = (i + layer * .65) * Math.PI / 24 + phase * (layer === 0 ? .42 : -.32);
        const radius = i % 2 === 0 ? 1 : .8;
        ctx.lineTo(width * (.5 + Math.cos(angle) * (.64 - layer * .08) * radius),
          height * (.5 + Math.sin(angle) * (.5 - layer * .05) * radius));
      }
      ctx.closePath();
      ctx.fillStyle = layer === 0 ? accent : ink;
      ctx.fill();
    }
    return;
  }
  if (motif === "loops") {
    ctx.lineWidth = Math.min(width * .034, height * .052);
    for (let side = 0; side < 2; side++) {
      ctx.strokeStyle = side === 0 ? ink : accent;
      const x = width * (.21 + side * .58);
      const y = height * (.4 + side * .2 + phase * (side === 0 ? .11 : -.11));
      for (let i = 0; i < 5; i++) {
        ctx.beginPath();
        ctx.ellipse(x, y, width * (.42 - .069 * i), height * (.46 - .073 * i), 0, 0, Math.PI * 2);
        ctx.stroke();
      }
    }
    return;
  }
  if (motif === "night") {
    const radius = Math.min(width * .25, height * .45);
    const x = width * .92;
    const y = height * (.52 - .07 * phase);
    ctx.fillStyle = ink;
    ctx.beginPath();
    ctx.arc(x, y, radius, 0, Math.PI * 2);
    ctx.fill();
    ctx.globalCompositeOperation = "destination-out";
    ctx.beginPath();
    ctx.arc(x + radius * .38, y - radius * .34, radius * .92, 0, Math.PI * 2);
    ctx.fill();
    ctx.globalCompositeOperation = "source-over";
    for (let i = 0; i < 12; i++) {
      const pulse = .5 + .5 * Math.sin(i * 2.6 + phase * 5);
      ctx.globalAlpha = .42 + pulse * .58;
      ctx.beginPath();
      ctx.arc(width * ((i * 37 + 8 + phase * 8) % 100) / 100, height * ((i * 29 + 13) % 80 + 10) / 100,
        width * .0035 * (1 + pulse), 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.globalAlpha = 1;
    return;
  }

  if (motif === "streak") {
    const count = Number(ctx.canvas.dataset.tiles);
    const columns = Math.min(14, count);
    const rows = Math.ceil(count / columns);
    const cell = width / columns;
    const size = Math.min(cell * .94, height * .64 / rows);
    for (let i = 0; i < count; i++) {
      const x = (i % columns + .5) * cell;
      const pulse = Math.sin(i * .57 + phase * Math.PI * 2);
      const y = height * (.5 + .15 * pulse) + (Math.floor(i / columns) - (rows - 1) / 2) * size;
      const radius = size * (.41 + .06 * pulse);
      ctx.fillStyle = i % 4 === 0 ? accent : ink;
      for (let echo = 3; echo >= 0; echo--) {
        ctx.globalAlpha = 1 - .28 * echo;
        ctx.fillRect(x - radius, y - radius - echo * size * .24, radius * 2, radius * 2);
      }
    }
    return;
  }
  function edge(x: number, row: number) {
    const angle = x * 2 * Math.PI + .55 + phase * 1.8;
    return height * (.5 + .21 * Math.sin(angle) + (row - .5) * (.42 + .14 * Math.cos(angle)));
  }
  for (let i = 0; i < 16; i++) {
    const shift = motif === "gap" ? (i < 8 ? -1 : 1) * (.03 + phase * .12) : 0;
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

export function WrappedArtwork({ motif = "wave", tiles }: { motif?: Motif; tiles?: number }) {
  const ref = useRef<HTMLCanvasElement>(null);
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
    let frame = 0;
    function redraw() {
      if (!ctx || !ctx.canvas.width || !ctx.canvas.height) return;
      const animate = !reduced.matches && !preview && parent?.dataset.motion !== "instant" && !document.hidden;
      const phase = animate ? (1 - Math.cos((performance.now() - start) * Math.PI / 2800)) / 2 : 0;
      paintArtwork(ctx, motif, ink, accent, phase);
      if (animate) frame = requestAnimationFrame(redraw);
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
  return <div className={styles.artwork} aria-hidden><canvas ref={ref} data-tiles={tiles} /></div>;
}
