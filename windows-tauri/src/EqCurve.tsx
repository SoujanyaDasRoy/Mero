// The equalizer as a curve to drag (EqCurve.kt): a point per band, left and right for its frequency, up and down for its gain,
// the wheel for how wide it is. What is playing moves behind it.
import { type KeyboardEvent, type PointerEvent, useEffect, useRef, useState } from "react";
import { type EqBand, api } from "./api";

const W = 800, H = 280, PAD = 14, MAX = 12;
const RATE = 48_000;
const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
const x = (hz: number) => (W * Math.log(hz / 20)) / Math.log(1000);
const y = (db: number) => H / 2 - (db / MAX) * (H / 2 - PAD);
const hz = (px: number) => clamp(20 * 1000 ** (px / W), 20, 20_000);
const gain = (py: number) => clamp(Math.round((((H / 2 - py) / (H / 2 - PAD)) * MAX) * 2) / 2, -MAX, MAX);
const name = (f: number) => (f >= 1000 ? `${Math.round(f / 100) / 10}k` : `${Math.round(f)}`);

/** One band's lift or cut at a frequency: the same peaking filter the player runs. */
function response({ freq, gain: g, q }: EqBand, f: number) {
  if (!g) return 0;
  const a = 10 ** (g / 40), w0 = (2 * Math.PI * freq) / RATE, alpha = Math.sin(w0) / (2 * q), cos = Math.cos(w0), w = (2 * Math.PI * f) / RATE;
  const power = (c0: number, c1: number, c2: number) => (c0 + c1 * Math.cos(w) + c2 * Math.cos(2 * w)) ** 2 + (c1 * Math.sin(w) + c2 * Math.sin(2 * w)) ** 2;
  return 10 * Math.log10(power(1 + alpha * a, -2 * cos, 1 - alpha * a) / power(1 + alpha / a, -2 * cos, 1 - alpha / a));
}

function Spectrum() {
  const bars = useRef<SVGGElement>(null);
  useEffect(() => {
    const timer = setInterval(() => {
      if (document.hidden) return;
      void api.eqSpectrum().then((levels) => levels.forEach((level, i) => {
        const bar = bars.current?.children[i] as SVGRectElement | undefined;
        bar?.setAttribute("y", String(H - level * (H - 40)));
        bar?.setAttribute("height", String(level * (H - 40)));
      }));
    }, 90);
    return () => clearInterval(timer);
  }, []);
  return <g ref={bars} className="eq-spectrum" aria-hidden>{Array.from({ length: 32 }, (_, i) => <rect key={i} x={(i * W) / 32 + 2} y={H} width={W / 32 - 4} height={0} rx={3} />)}</g>;
}

export function EqCurve({ bands, disabled, onCommit }: { bands: EqBand[]; disabled: boolean; onCommit: (bands: EqBand[]) => void }) {
  const [held, setHeld] = useState<EqBand[] | null>(null);
  const [active, setActive] = useState<number | null>(null);
  const svg = useRef<SVGSVGElement>(null);
  const dragging = useRef<number | null>(null);
  const shown = held ?? bands;
  const change = (i: number, b: Partial<EqBand>) => shown.map((old, n) => (n === i ? { ...old, ...b } : old));

  const move = (e: PointerEvent) => {
    const i = dragging.current;
    const box = svg.current?.getBoundingClientRect();
    if (i === null || !box) return;
    setHeld(change(i, { freq: Math.round(hz(((e.clientX - box.left) / box.width) * W)), gain: gain(((e.clientY - box.top) / box.height) * H) }));
  };
  const release = () => {
    dragging.current = null;
    if (held) onCommit(held);
    setHeld(null);
  };
  const key = (i: number) => (e: KeyboardEvent) => {
    const b = shown[i];
    const to: Partial<Record<string, Partial<EqBand>>> = {
      ArrowUp: { gain: clamp(b.gain + 0.5, -MAX, MAX) }, ArrowDown: { gain: clamp(b.gain - 0.5, -MAX, MAX) },
      ArrowRight: { freq: Math.round(clamp(b.freq * 2 ** (1 / 12), 20, 20_000)) }, ArrowLeft: { freq: Math.round(clamp(b.freq / 2 ** (1 / 12), 20, 20_000)) },
      PageUp: { q: clamp(b.q * 1.15, 0.3, 6) }, PageDown: { q: clamp(b.q / 1.15, 0.3, 6) },
    };
    const next = to[e.key];
    if (!next || disabled) return;
    e.preventDefault();
    onCommit(change(i, next));
  };

  // the wheel over a point changes its width; a passive listener could not stop the page scrolling with it
  useEffect(() => {
    const el = svg.current;
    const wheel = (e: WheelEvent) => {
      const i = Number((e.target as Element).getAttribute("data-band") ?? NaN);
      if (disabled || !Number.isInteger(i)) return;
      e.preventDefault();
      onCommit(bands.map((b, n) => (n === i ? { ...b, q: clamp(b.q * (e.deltaY < 0 ? 1.15 : 1 / 1.15), 0.3, 6) } : b)));
    };
    el?.addEventListener("wheel", wheel, { passive: false });
    return () => el?.removeEventListener("wheel", wheel);
  }, [bands, disabled, onCommit]);

  const line = Array.from({ length: 161 }, (_, i) => {
    const f = hz((i * W) / 160);
    return `${(i * W) / 160},${clamp(y(shown.reduce((sum, b) => sum + response(b, f), 0)), 0, H)}`;
  }).join(" ");
  const at = active === null ? null : shown[active];

  return (
    <figure className="eq-curve" data-off={disabled || undefined}>
      <svg ref={svg} viewBox={`0 0 ${W} ${H}`} onPointerMove={move} onPointerUp={release} onPointerCancel={release}>
        <Spectrum />
        {[100, 1000, 10000].map((f) => <line key={f} className="eq-grid" x1={x(f)} x2={x(f)} y1={0} y2={H} />)}
        {[-6, 0, 6].map((g) => <line key={g} className="eq-grid" x1={0} x2={W} y1={y(g)} y2={y(g)} />)}
        <polyline className="eq-line" points={line} />
        {shown.map((b, i) => (
          <circle
            key={i} data-band={i} cx={x(b.freq)} cy={y(b.gain)} r={9} tabIndex={disabled ? -1 : 0} role="slider"
            aria-label={`Band ${i + 1}`} aria-valuemin={-MAX} aria-valuemax={MAX} aria-valuenow={b.gain} aria-valuetext={`${name(b.freq)} hertz, ${b.gain} decibels, width ${b.q.toFixed(1)}`}
            onPointerDown={(e) => { if (disabled) return; dragging.current = i; setActive(i); e.currentTarget.setPointerCapture(e.pointerId); }}
            onFocus={() => setActive(i)} onPointerEnter={() => setActive(i)} onKeyDown={key(i)}
          />
        ))}
      </svg>
      <figcaption>{at ? `${name(at.freq)} Hz, ${at.gain > 0 ? "+" : ""}${at.gain} dB, width ${at.q.toFixed(1)}` : "Drag a point. The wheel changes how wide it is."}</figcaption>
    </figure>
  );
}
