// The small pieces every screen is built from.
import { ListPlus, MusicNotes, Queue, type Icon } from "@phosphor-icons/react";
import { Component, type CSSProperties, type ReactNode, useLayoutEffect, useRef, useState } from "react";
import { type Song, api } from "./api";
import { art, clock } from "./state";

interface IconButtonProps {
  icon: Icon;
  label: string;
  onClick: () => void;
  size?: number;
  filled?: boolean;
  /** For a button that stays on or off; "on" wears the accent. */
  on?: boolean;
  className?: string;
  disabled?: boolean;
}

export function IconButton({ icon: Glyph, label, onClick, size = 20, filled, on, className = "", disabled }: IconButtonProps) {
  return (
    <button className={`icon-button ${className}`} aria-label={label} title={label} aria-pressed={on} disabled={disabled} onClick={onClick}>
      <Glyph size={size} weight={filled ? "fill" : "regular"} />
    </button>
  );
}

/** A cover, or a music note where there is none or it does not load. */
export function Cover({ url, size, under, className = "" }: { url?: string | null; size: number; /** A small copy, already fetched for something else, to show until a big one arrives. */ under?: number; className?: string }) {
  const [broken, setBroken] = useState<string | null>(null);
  const src = art(url, Math.ceil(size * Math.max(devicePixelRatio, 1.5)));
  return (
    <span className={`cover ${className}`} style={under && url ? { background: `url("${art(url, under)}") center / cover` } : undefined}>
      {src && src !== broken ? <img src={src} alt="" loading={under ? "eager" : "lazy"} draggable={false} onError={() => setBroken(src)} /> : <MusicNotes size={Math.min(size * 0.4, 72)} />}
    </span>
  );
}

/** One line of text. When it is wider than its space it slides right to left on a loop instead of being cut off. */
export function Marquee({ text, className = "" }: { text: string; className?: string }) {
  const box = useRef<HTMLSpanElement>(null);
  const [width, setWidth] = useState(0); // of the text, when it does not fit; else 0
  useLayoutEffect(() => {
    const measure = () => {
      const [outer, inner] = [box.current, box.current?.querySelector("span")];
      if (outer && inner) setWidth(inner.offsetWidth > outer.clientWidth + 1 ? inner.offsetWidth : 0);
    };
    measure();
    const watch = new ResizeObserver(measure);
    watch.observe(box.current!);
    void document.fonts.ready.then(measure);
    return () => watch.disconnect();
  }, [text]);
  const style = { "--run": `${-(width + 56)}px`, "--time": `${(width + 56) / 42 + 1.6}s` } as CSSProperties;
  return (
    <span className={`marquee ${className}`} ref={box} title={text}>
      <span className={width ? "slides" : ""} style={style} key={text}>{text}</span>
      {width > 0 && <span className="slides" style={style} aria-hidden>{text}</span>}
    </span>
  );
}

interface SliderProps {
  label: string;
  value: number;
  max: number;
  onCommit: (value: number) => void;
  onMove?: (value: number | null) => void;
  disabled?: boolean;
  valueText?: string;
  step?: number;
}

/** The scrubber for the song and for the volume. It follows the hand while held and commits on release. */
export function Slider({ label, value, max, onCommit, onMove, disabled, valueText, step = 1 }: SliderProps) {
  const [held, setHeld] = useState<number | null>(null);
  const move = (v: number | null) => { setHeld(v); onMove?.(v); };
  const commit = () => { if (held !== null) { onCommit(held); move(null); } };
  const at = held ?? value;
  return (
    <input
      type="range" className="slider" aria-label={label} aria-valuetext={valueText} min={0} max={max || 1} step={step} value={at} disabled={disabled}
      style={{ "--done": `${(100 * at) / (max || 1)}%` } as CSSProperties}
      onChange={(e) => move(e.currentTarget.valueAsNumber)} onPointerUp={commit} onKeyUp={commit} onBlur={commit}
    />
  );
}

interface SongRowProps {
  song: Song;
  onPlay: () => void;
  current?: boolean;
  /** Instead of "play next" and "add to queue". */
  actions?: ReactNode;
}

export function SongRow({ song, onPlay, current, actions }: SongRowProps) {
  return (
    <div className="song-row" data-current={current || undefined}>
      <button className="song-row-main" onClick={onPlay} aria-label={`Play ${song.title} by ${song.artist}`}>
        <Cover url={song.thumbnailUrl} size={44} />
        <span className="song-row-words"><b>{song.title}</b><i>{song.artist}</i></span>
      </button>
      <span className="song-row-actions">
        {actions ?? (
          <>
            <IconButton icon={Queue} label="Play next" onClick={() => void api.playNext(song)} size={18} />
            <IconButton icon={ListPlus} label="Add to queue" onClick={() => void api.addToQueue([song])} size={18} />
          </>
        )}
      </span>
      <span className="song-row-time">{song.durationSec > 0 && clock(song.durationSec * 1000)}</span>
    </div>
  );
}

/** An error in one part stays in that part: the rest of the window, and the music, go on. */
export class Guard extends Component<{ children: ReactNode }, { broken: boolean }> {
  state = { broken: false };
  static getDerivedStateFromError = () => ({ broken: true });
  render() {
    return this.state.broken ? <Failed message="This part of Mero stopped working." retry={() => this.setState({ broken: false })} /> : this.props.children;
  }
}

/** Something could not be fetched: what, and a way to try again (spec §9). */
export function Failed({ message, retry }: { message: string; retry: () => void }) {
  return <div className="note" role="alert">{message}<button className="text-button" onClick={retry}>Try again</button></div>;
}
