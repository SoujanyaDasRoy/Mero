// The pieces every screen is built from: buttons, covers, cards, shelves, song rows and their menu, the dialog that asks for a name.
import {
  Broadcast, User, ImageSquare, CaretLeft, CaretRight, Check, DotsThree, DownloadSimple, Heart, Link, ListPlus, MusicNotes, Play, Plus, Queue, SpinnerGap, ThumbsDown, Trash, type Icon,
} from "@phosphor-icons/react";
import { useVirtualizer } from "@tanstack/react-virtual";
import { useReducedMotion } from "motion/react";
import { ContextMenu, DropdownMenu } from "radix-ui";
import { Component, type CSSProperties, type FormEvent, type ReactNode, createContext, useContext, useEffect, useLayoutEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { create } from "zustand";
import { type Song, api, songLink, why } from "./api";
import { go, art, clock, playFrom, playSimilar, songLine, useLibrary, usePlayer, useQueue } from "./state";
import { copySongCard } from "./share-card";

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

export function Button({ icon: Glyph, children, onClick, kind = "plain", disabled }: { icon?: Icon; children: ReactNode; onClick: () => void; kind?: "primary" | "plain" | "quiet"; disabled?: boolean }) {
  return (
    <button className={`button ${kind}`} onClick={onClick} disabled={disabled}>
      {Glyph && <Glyph size={18} weight={kind === "primary" ? "fill" : "regular"} />}{children}
    </button>
  );
}

/** A cover, a mosaic of four, or a music note where there is none or it does not load. */
export function Cover({ url, size, under, mosaic, className = "" }: { url?: string | null; size: number; under?: number; mosaic?: string[]; className?: string }) {
  const [broken, setBroken] = useState<string | null>(null);
  if (mosaic && mosaic.length >= 4) {
    return <span className={`cover mosaic ${className}`}>{mosaic.slice(0, 4).map((u) => <img key={u} src={art(u, Math.ceil(size))} alt="" loading="lazy" draggable={false} />)}</span>;
  }
  const src = url?.startsWith("data:") ? url : art(url ?? mosaic?.[0], Math.ceil(size * Math.max(devicePixelRatio, 1.5)));
  return (
    <span className={`cover ${className}`} style={under && url ? { background: `url("${art(url, under)}") center / cover` } : undefined}>
      {src && src !== broken ? <img src={src} alt="" loading={under ? "eager" : "lazy"} draggable={false} onError={() => setBroken(src)} /> : <MusicNotes size={Math.min(size * 0.4, 72)} />}
    </span>
  );
}

/** One line of text. When it is wider than its space it slides right to left on a loop instead of being cut off. */
export function Marquee({ text, className = "" }: { text: string; className?: string }) {
  const box = useRef<HTMLSpanElement>(null);
  const [width, setWidth] = useState(0);
  const [rested, setRested] = useState(false); // the slides are over: the edge fade goes, so the first letter is not left dim
  useLayoutEffect(() => {
    const measure = () => {
      const [outer, inner] = [box.current, box.current?.querySelector(".track > span")];
      if (outer && inner instanceof HTMLElement) setWidth(inner.offsetWidth > outer.clientWidth + 1 ? inner.offsetWidth : 0);
    };
    measure();
    const watch = new ResizeObserver(measure);
    watch.observe(box.current!);
    void document.fonts.ready.then(measure);
    return () => watch.disconnect();
  }, [text]);
  const [lap, setLap] = useState(0); // bumped to slide again: the key below restarts the animation
  useLayoutEffect(() => setRested(false), [text, width, lap]);
  // a title that has stopped is cut off for good, so it slides again every 20 s, or when the pointer lands on it
  useEffect(() => {
    if (!rested || !width) return;
    const again = setTimeout(() => setLap((n) => n + 1), 20_000);
    return () => clearTimeout(again);
  }, [rested, width]);
  const style = { "--run": `${-(width + 56)}px`, "--time": `${(width + 56) / 42 + 1.6}s` } as CSSProperties;
  // both copies ride one track, so they move as one and never overlap; the key restarts it for a new title
  return (
    <span className={`marquee ${className}`} ref={box} title={text} data-run={(width > 0 && !rested) || undefined} onMouseEnter={() => rested && setLap((n) => n + 1)}>
      <span className={width ? "track slides" : "track"} style={style} onAnimationEnd={() => setRested(true)} key={`${text}-${width > 0}-${lap}`}>
        <span>{text}</span>
        {width > 0 && <span aria-hidden>{text}</span>}
      </span>
    </span>
  );
}

interface SliderProps {
  label: string;
  value: number;
  max: number;
  min?: number;
  onCommit: (value: number) => void;
  onMove?: (value: number | null) => void;
  disabled?: boolean;
  valueText?: string;
  step?: number;
  /** How far an arrow key goes, when `step` is too fine for one. */
  keyStep?: number;
  vertical?: boolean;
  /** The played part is drawn as a wave, which drifts while `moving`. For the song's own bar. */
  wavy?: boolean;
  moving?: boolean;
}

/** The scrubber for the song, the volume and the equalizer. It follows the hand while held and commits on release. */
export function Slider({ label, value, max, min = 0, onCommit, onMove, disabled, valueText, step = 1, keyStep, vertical, wavy, moving }: SliderProps) {
  const [held, setHeld] = useState<number | null>(null);
  const move = (v: number | null) => { setHeld(v); onMove?.(v); };
  const commit = () => { if (held !== null) { onCommit(held); move(null); } };
  const at = held ?? value;
  const done = { "--done": `${(100 * (at - min)) / ((max || 1) - min)}%` } as CSSProperties;
  const input = (
    <input
      type="range" className={`slider ${vertical ? "vertical" : ""}`} aria-label={label} aria-valuetext={valueText} min={min} max={max || 1} step={step} value={at} disabled={disabled}
      style={wavy ? undefined : done}
      onChange={(e) => move(e.currentTarget.valueAsNumber)} onPointerUp={commit}
      onKeyDown={(e) => {
        const by = { ArrowRight: 1, ArrowUp: 1, ArrowLeft: -1, ArrowDown: -1 }[e.key];
        if (!keyStep || !by || e.ctrlKey || e.altKey) return;
        e.preventDefault();
        move(Math.min(max, Math.max(min, at + by * keyStep)));
      }}
      onKeyUp={commit} onBlur={commit}
    />
  );
  // the bars sit under the (see-through) input, which still does all the work
  return wavy
    ? <span className="wavy">{input}<SongBars moving={!!moving} done={(at - min) / ((max || 1) - min)} /></span>
    : input;
}

const BAR = 3, GAP = 3;

/** The song's bar as bars that rise and fall with what is heard, each with its own pitch; `done` (0 to 1) of them wear the accent. */
function SongBars({ moving, done }: { moving: boolean; done: number }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const played = useRef(done);
  const paint = useRef(() => {});
  const live = !useReducedMotion() && moving;
  useEffect(() => {
    const c = canvas.current!, g = c.getContext("2d")!, colours = getComputedStyle(c);
    let heard: number[] = [], loudest: number[] = [], heights: number[] = [], waiting = false;
    paint.current = () => {
      const w = c.clientWidth, h = c.clientHeight, dpr = devicePixelRatio;
      if (c.width !== Math.round(w * dpr) || c.height !== Math.round(h * dpr)) { c.width = Math.round(w * dpr); c.height = Math.round(h * dpr); }
      g.setTransform(dpr, 0, 0, dpr, 0, 0);
      g.clearRect(0, 0, w, h);
      const n = Math.floor((w + GAP) / (BAR + GAP));
      for (const [colour, from, to] of [[colours.color, 0, played.current * w], [colours.fill, played.current * w, w + BAR]] as const) {
        g.fillStyle = colour;
        g.beginPath();
        for (let i = 0; i < n; i++) {
          const x = i * (BAR + GAP), tall = BAR + (heights[i] ?? 0) * (h - BAR);
          if (x + BAR / 2 >= from && x + BAR / 2 < to) g.roundRect(x, (h - tall) / 2, BAR, tall, BAR / 2);
        }
        g.fill();
      }
    };
    const step = () => {
      if (document.hidden) return;
      if (live && !waiting) {
        waiting = true;
        void api.eqSpectrum().then((levels) => {
          // against the loudest that pitch has been lately, so a quiet song and the treble move as much as a loud bass
          loudest = levels.map((l, i) => Math.max(0.3, l, (loudest[i] ?? 0) * 0.998));
          heard = levels.map((l, i) => (l / loudest[i]) ** 2.2);
        }).catch(() => {}).finally(() => { waiting = false; });
      }
      const n = Math.floor((c.clientWidth + GAP) / (BAR + GAP));
      let still = true;
      heights = Array.from({ length: n }, (_, i) => {
        // neighbours far apart in pitch, and not all as tall: a waveform, not a hill
        const to = live && heard.length ? heard[(i * 13) % heard.length] * (0.55 + 0.45 * Math.abs(Math.sin(i * 2.4))) : 0;
        const from = heights[i] ?? 0, next = from + (to - from) * (to > from ? 0.75 : 0.3);
        if (Math.abs(next - to) > 0.01) still = false;
        return next;
      });
      paint.current();
      if (!live && still) clearInterval(timer);
    };
    const timer = setInterval(step, 33); // not every frame of the screen: it looks the same and costs half
    step();
    const resized = new ResizeObserver(() => paint.current());
    resized.observe(c);
    return () => { clearInterval(timer); resized.disconnect(); };
  }, [live]);
  useEffect(() => { played.current = done; paint.current(); }, [done]);
  return <canvas ref={canvas} className="song-bars" aria-hidden />;
}

// --- asking for a name, without a window of its own ---

interface Question { title: string; label: string; value: string; confirm: string; optional: boolean; answer: (text: string | null) => void }
const useQuestion = create<{ q: Question | null }>(() => ({ q: null }));

/** Asks for some words in a small dialog; null when the person cancels. `optional` words may be left empty, which clears them. */
export const ask = (title: string, label: string, value = "", confirm = "Save", optional = false) =>
  new Promise<string | null>((answer) => useQuestion.setState({ q: { title, label, value, confirm, optional, answer } }));

export function QuestionDialog() {
  const q = useQuestion((s) => s.q);
  const dialog = useRef<HTMLDialogElement>(null);
  const [text, setText] = useState("");
  useEffect(() => { if (q) { setText(q.value); dialog.current?.showModal(); } }, [q]);
  if (!q) return null;
  const done = (answer: string | null) => { dialog.current?.close(); useQuestion.setState({ q: null }); q.answer(answer); };
  const submit = (e: FormEvent) => { e.preventDefault(); if (text.trim() || q.optional) done(text.trim()); };
  return (
    <dialog ref={dialog} onClose={() => useQuestion.getState().q && done(null)} aria-labelledby="question-title">
      <form onSubmit={submit}>
        <h2 id="question-title">{q.title}</h2>
        <label>{q.label}<input value={text} onChange={(e) => setText(e.currentTarget.value)} maxLength={80} autoFocus /></label>
        <footer><button type="button" className="text-button" onClick={() => done(null)}>Cancel</button><button className="text-button primary" disabled={!text.trim() && !q.optional}>{q.confirm}</button></footer>
      </form>
    </dialog>
  );
}

/** Runs something the person asked for; a failure is said in a toast instead of lost. */
export async function attempt(work: Promise<unknown>, done?: string) {
  try {
    await work;
    if (done) toast(done);
  } catch (e) {
    toast.error(why(e));
  }
}

/** Downloads a song, saying so from the start: it can take a minute. */
export async function keepSong(song: Song) {
  const waiting = toast.loading(`Downloading ${song.title}…`);
  await attempt(api.keep(song), `Downloaded ${song.title}`);
  toast.dismiss(waiting);
}

function playNext(song: Song) {
  const now = usePlayer.getState().song;
  if (now?.id === song.id) return void toast(`${song.title} is already playing`);
  void attempt(api.playNext(song), now ? `${song.title} plays next` : undefined);
}

export async function newPlaylistWith(songs: Song[], name = "") {
  const chosen = await ask("New playlist", "Name", name, "Create");
  if (chosen) await attempt(api.createPlaylist(chosen, songs), songs.length ? `Added to ${chosen}` : `Made ${chosen}`);
}

/** The artist's page: the first artist found by that name, else a search for it (the phone's rule). */
export async function goToArtist(name: string) {
  try {
    const found = (await api.search(name, "artist"))[0];
    go(found ? { page: "artist", id: found.id } : { page: "search", query: name });
  } catch (e) {
    toast.error(why(e));
  }
}

/** This song, then more like it, ranked for this listener. */
export const startRadio = (song: Song) => attempt(playSimilar("Radio", song), `Radio from ${song.title}`);

// --- the song menu: the same everywhere, from the ⋯ button or a right-click ---

interface MenuProps {
  song: Song;
  /** Inside one of the person's own playlists: also "Remove from this playlist". */
  remove?: { label: string; run: () => void };
}

function useSongActions({ song, remove }: MenuProps) {
  const { liked, kept, playlists } = useLibrary();
  const local = song.id.startsWith("local-");
  const own = playlists.filter((p) => p.kind === "playlist" && !p.group);
  // only songs Mero chose (autoplay, a mix) can be turned down; a song the person picked is theirs
  const suggested = useQueue((q) => q.suggested.includes(song.id));
  // a file on this PC or a podcast episode: nothing for YouTube to find, and no link to share
  const elsewhere = local || song.id.startsWith("pod:");
  return { liked: liked.has(song.id), kept: kept.has(song.id), local, elsewhere, own, remove, suggested };
}

type Parts = typeof DropdownMenu | typeof ContextMenu;

/** The person's playlists as menu choices, each ticked if the song is in it; choosing one adds the song or takes it out again. */
function PlaylistChoices({ song, of: M }: { song: Song; of: Parts }) {
  const { playlists, inPlaylists } = useLibrary();
  const own = playlists.filter((p) => p.kind === "playlist" && !p.group);
  const has = new Set(inPlaylists[song.id] ?? []);
  return (
    <>
      <M.Item className="menu-item" onSelect={() => void newPlaylistWith([song], "")}><Plus size={16} />New playlist…</M.Item>
      {own.length > 0 && <M.Separator className="menu-line" />}
      {own.map((p) => (
        <M.Item key={p.id} className="menu-item" onSelect={() => void attempt(has.has(p.id) ? api.removeFromPlaylist(p.id, song.id) : api.addToPlaylist(p.id, [song]).then(() => undefined), has.has(p.id) ? `Removed from ${p.name}` : `Added to ${p.name}`)}>
          <span className="choice-name">{p.name}</span>{has.has(p.id) && <Check size={16} weight="bold" className="end tick" />}
        </M.Item>
      ))}
    </>
  );
}

/** A circled plus beside the heart: a ticked circle once the song is in a playlist. Opens the playlists to add it to, or take it out of. */
export function AddButton({ song, size = 20 }: { song: Song; size?: number }) {
  const added = useLibrary((l) => (l.inPlaylists[song.id]?.length ?? 0) > 0);
  const Mark = added ? Check : Plus;
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger asChild>
        <button className="add-circle" data-added={added || undefined} style={{ "--d": `${size + 6}px` } as CSSProperties} aria-label={added ? "In a playlist. Change playlists" : "Add to a playlist"} title={added ? "In a playlist" : "Add to a playlist"}>
          <Mark size={size * 0.62} weight="bold" />
        </button>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content className="menu" side="top" align="center" sideOffset={8} collisionPadding={8}><PlaylistChoices song={song} of={DropdownMenu} /></DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}

function MenuItems({ song, remove, of: M }: MenuProps & { of: Parts }) {
  const a = useSongActions({ song, remove });
  const item = (icon: Icon, text: string, run: () => void, danger = false) => (
    <M.Item className={`menu-item ${danger ? "danger" : ""}`} onSelect={run}>{(() => { const I = icon; return <I size={16} />; })()}{text}</M.Item>
  );
  return (
    <M.Portal>
      <M.Content className="menu" collisionPadding={8} {...("sideOffset" in M.Content ? {} : {})}>
        {item(Queue, "Play next", () => playNext(song))}
        {item(ListPlus, "Add to queue", () => void attempt(api.addToQueue([song]), "Added to the queue"))}
        <M.Sub>
          <M.SubTrigger className="menu-item"><Plus size={16} />Add to playlist<CaretRight size={14} className="end" /></M.SubTrigger>
          <M.Portal>
            <M.SubContent className="menu" collisionPadding={8}>
              <PlaylistChoices song={song} of={M} />
            </M.SubContent>
          </M.Portal>
        </M.Sub>
        {item(Heart, a.liked ? "Remove from Liked songs" : "Like", () => void attempt(api.toggleLike(song)))}
        {!a.local && item(a.kept ? Check : DownloadSimple, a.kept ? "Remove download" : "Download", () => void (a.kept ? attempt(api.letGo(song.id), "Download removed") : keepSong(song)))}
        {!a.elsewhere && <>
          {song.artist && item(User, "Go to artist", () => void goToArtist(song.artist))}
          {item(Broadcast, "Start radio", () => void startRadio(song))}
        </>}
        <M.Separator className="menu-line" />
        {!a.elsewhere && item(Link, "Copy link", () => void attempt(navigator.clipboard.writeText(songLink(song.id)), "Link copied"))}
        {!a.elsewhere && item(ImageSquare, "Copy as picture", () => void attempt(copySongCard(song), "Picture copied. Paste it into a chat."))}
        {a.suggested && item(ThumbsDown, "Not interested", () => void attempt(api.notInterested(song), "Mero won't suggest this again"))}
        {a.remove && item(Trash, a.remove.label, a.remove.run, true)}
      </M.Content>
    </M.Portal>
  );
}

export function SongMenuButton(props: MenuProps) {
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger asChild><button className="icon-button" aria-label={`More for ${props.song.title}`} title="More"><DotsThree size={20} weight="bold" /></button></DropdownMenu.Trigger>
      <MenuItems {...props} of={DropdownMenu} />
    </DropdownMenu.Root>
  );
}

/** The heart: filled in the accent while the song is liked. */
export function LikeButton({ song, size = 20 }: { song: Song; size?: number }) {
  const liked = useLibrary((l) => l.liked.has(song.id));
  return <IconButton icon={Heart} label={liked ? "Remove from Liked songs" : "Like"} filled={liked} on={liked} size={size} onClick={() => void attempt(api.toggleLike(song))} />;
}

/** Right-click anywhere on a song for its menu. */
export function SongContext({ children, ...props }: MenuProps & { children: ReactNode }) {
  return (
    <ContextMenu.Root>
      <ContextMenu.Trigger asChild>{children}</ContextMenu.Trigger>
      <MenuItems {...props} of={ContextMenu} />
    </ContextMenu.Root>
  );
}

// --- rows and lists ---

interface SongRowProps {
  song: Song;
  onPlay: () => void;
  /** 1, 2, 3… in an album or a ranked list. */
  number?: number;
  remove?: MenuProps["remove"];
  /** Instead of the menu (the queue's own buttons). */
  actions?: ReactNode;
  current?: boolean;
  /** Said under the title in place of the artist (an episode's date). */
  note?: string;
}

export function SongRow({ song, onPlay, number, remove, actions, current, note }: SongRowProps) {
  const playing = usePlayer((p) => p.song?.id === song.id);
  const liked = useLibrary((l) => l.liked.has(song.id));
  const row = (
    <div className="song-row" data-current={current ?? playing ? true : undefined}>
      {number !== undefined && <span className="song-row-number">{number}</span>}
      <button className="song-row-main" onClick={onPlay} aria-label={`Play ${song.title} by ${song.artist}`}>
        {number === undefined && <Cover url={song.thumbnailUrl} size={44} />}
        <span className="song-row-words"><b>{song.title}</b><i>{note ?? (number === undefined ? songLine(song) : song.artist)}</i></span>
      </button>
      {liked && <Heart size={14} weight="fill" className="song-row-liked" aria-label="Liked" />}
      <span className="song-row-actions">{actions ?? <SongMenuButton song={song} remove={remove} />}</span>
      <span className="song-row-time">{song.durationSec > 0 && clock(song.durationSec * 1000)}</span>
    </div>
  );
  return actions ? row : <SongContext song={song} remove={remove}>{row}</SongContext>;
}

/** The page that scrolls, for lists that only draw the rows in view. */
export const ScrollRoot = createContext<HTMLElement | null>(null);

/** A list of songs. Long ones only draw the rows that can be seen, so a 2,000-song library scrolls smoothly. */
/** Under a list that keeps coming: loads the next page as it scrolls near, and says so while it does. */
export function More({ more, hasMore, busy }: { more: () => void; hasMore: boolean; busy: boolean }) {
  const mark = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!hasMore || busy || !mark.current) return;
    const watch = new IntersectionObserver((seen) => seen[0].isIntersecting && more(), { rootMargin: "0px 0px 700px 0px" });
    watch.observe(mark.current);
    return () => watch.disconnect();
  }, [hasMore, busy, more]);
  return hasMore ? <div className="more" ref={mark}>{busy && <><SpinnerGap size={18} className="spin" /> Loading more…</>}</div> : null;
}

export function SongList({ songs, numbered, remove, opened, notes, similar, from = "Mero" }: { songs: Song[]; numbered?: boolean; /** Each song plays with music like it, not with the rest of this list. */ similar?: boolean; from?: string; remove?: (s: Song) => MenuProps["remove"]; opened?: (s: Song) => void; notes?: Record<string, string> }) {
  const root = useContext(ScrollRoot);
  const list = useRef<HTMLDivElement>(null);
  const [offset, setOffset] = useState(0);
  useLayoutEffect(() => setOffset(list.current && root ? list.current.getBoundingClientRect().top - root.getBoundingClientRect().top + root.scrollTop : 0), [root, songs.length]);
  const rows = useVirtualizer({ count: songs.length, getScrollElement: () => root, estimateSize: () => 60, overscan: 8, scrollMargin: offset, enabled: songs.length > 80 && !!root });
  const row = (i: number) => <SongRow song={songs[i]} note={notes?.[songs[i].id]} number={numbered ? i + 1 : undefined} remove={remove?.(songs[i])} onPlay={() => { opened?.(songs[i]); void attempt(similar ? playSimilar(from, songs[i]) : playFrom(from, songs, i)); }} />;
  if (songs.length <= 80 || !root) return <div className="song-list" ref={list}>{songs.map((s, i) => <div key={`${s.id}-${i}`}>{row(i)}</div>)}</div>;
  return (
    <div className="song-list" ref={list} style={{ height: rows.getTotalSize(), position: "relative" }}>
      {rows.getVirtualItems().map((v) => (
        <div key={v.key} style={{ position: "absolute", top: 0, left: 0, right: 0, translate: `0 ${v.start - offset}px` }}>{row(v.index)}</div>
      ))}
    </div>
  );
}

// --- cards and shelves ---

interface CardProps {
  title: string;
  subtitle?: string;
  url?: string | null;
  mosaic?: string[];
  round?: boolean;
  open?: () => void;
  play?: () => void;
  size?: number;
}

/** A square cover with its name under it. Play shows on hover when there is something to play. */
export function Card({ title, subtitle, url, mosaic, round, open, play, size = 180 }: CardProps) {
  return (
    <div className="card" style={{ width: size }}>
      <button className="card-main" onClick={open ?? play} aria-label={title}>
        <Cover url={url} mosaic={mosaic} size={size} className={round ? "round" : ""} />
        <b>{title}</b>
        {subtitle && <i>{subtitle}</i>}
      </button>
      {play && <button className="card-play" aria-label={`Play ${title}`} title="Play" onClick={play}><Play size={20} weight="fill" /></button>}
    </div>
  );
}

/** A titled row of cards that scrolls sideways, with arrows while there is more to see. */
export function Shelf({ title, subtitle, children }: { title: string; subtitle?: string; children: ReactNode }) {
  const row = useRef<HTMLDivElement>(null);
  const [ends, setEnds] = useState({ start: true, end: false });
  const look = () => {
    const r = row.current;
    if (r) setEnds({ start: r.scrollLeft < 4, end: r.scrollLeft + r.clientWidth > r.scrollWidth - 4 });
  };
  useLayoutEffect(look, [children]);
  const by = (d: number) => row.current?.scrollBy({ left: d * row.current.clientWidth * 0.8, behavior: "smooth" });
  return (
    <section className="shelf">
      <header>
        <div><h2>{title}</h2>{subtitle && <p>{subtitle}</p>}</div>
        <IconButton icon={CaretLeft} label="Scroll left" onClick={() => by(-1)} disabled={ends.start} />
        <IconButton icon={CaretRight} label="Scroll right" onClick={() => by(1)} disabled={ends.end} />
      </header>
      <div className="shelf-row" ref={row} onScroll={look}>{children}</div>
    </section>
  );
}

/** A heading with a line under it, for a section of a page. */
export const Section = ({ title, subtitle, children }: { title: string; subtitle?: string; children?: ReactNode }) => (
  <header className="section"><div><h2>{title}</h2>{subtitle && <p>{subtitle}</p>}</div>{children}</header>
);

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

export const Loading = ({ what }: { what: string }) => <p className="note" aria-busy>{what}</p>;

export function Empty({ icon: Glyph = MusicNotes, title, children }: { icon?: Icon; title: string; children?: ReactNode }) {
  return <div className="empty"><Glyph size={36} /><b>{title}</b>{children}</div>;
}
