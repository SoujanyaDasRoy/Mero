import { ArrowDown, CaretDown, DotsSixVertical, Heart, MusicNotes, ThumbsDown, X } from "@phosphor-icons/react";
import { AnimatePresence, motion, useIsPresent, useReducedMotion } from "motion/react";
import { toast } from "sonner";
import { type FormEvent, type UIEvent, memo, useEffect, useLayoutEffect, useRef, useState } from "react";
import { type Lyrics, type Song, api } from "./api";
import { Timeline, Transport } from "./Frame";
import { attempt, newPlaylistWith, goToArtist, AddButton, Cover, Failed, Guard, IconButton, LikeButton, Marquee, SongMenuButton, SongRow } from "./parts";
import { OutputButton } from "./OutputPicker";
import { SleepButton } from "./SleepButton";
import { art, currentLine, fromYouTube, playFrom, songLine, useLibrary, usePlaySource, usePlayer, usePosition, useQueue, useSettings, useUi } from "./state";

type Tab = "lyrics" | "queue" | "related";
const TABS: [Tab, string][] = [["lyrics", "Lyrics"], ["queue", "Up next"], ["related", "Related"]];

/**
 * The cover, blurred once onto 96 pixels and stretched over the window: a live blur that size costs the graphics process over 100 MB.
 * The new one fades in over the old, so the colour never dips.
 */
export function Backdrop({ url }: { url?: string }) {
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!url) return;
    const cover = new Image();
    let wanted = true;
    cover.onload = () => {
      if (!wanted || !box.current) return;
      const c = Object.assign(document.createElement("canvas"), { width: 96, height: 54 });
      const g = c.getContext("2d")!;
      g.filter = "blur(5px) saturate(1.2)";
      g.drawImage(cover, -12, -33, 120, 120); // past the edges, so the blur has something to take in there
      box.current.append(c);
      setTimeout(() => { while (c.previousSibling) c.previousSibling.remove(); }, 900);
    };
    cover.src = url;
    return () => { wanted = false; };
  }, [url]);
  return <div className="backdrop" ref={box} aria-hidden />;
}

/** How far the cover has to be pulled sideways before it changes track (the phone's 160). */
const SKIP_PX = 160;

/**
 * The cover as something to touch: pull it left for the next song, right for the previous; it follows the pointer and springs back.
 * Double-click likes the song, with a heart over it. Only ever likes: a double-click that quietly un-liked would be found out too late.
 */
function CoverGestures({ song }: { song: Song }) {
  const liked = useLibrary((l) => l.liked.has(song.id));
  const still = useReducedMotion();
  const [pops, setPops] = useState(0);
  return (
    <motion.div
      className="cover-touch" drag="x" dragSnapToOrigin dragElastic={0.35} dragMomentum={false} whileDrag={still ? undefined : { rotate: 0 }}
      style={{ touchAction: "pan-y" }}
      onDragEnd={(_, { offset }) => { if (Math.abs(offset.x) > SKIP_PX) void (offset.x < 0 ? api.next() : api.previous()); }}
      onDoubleClick={() => { if (!liked) void attempt(api.toggleLike(song)); setPops((n) => n + 1); }}
    >
      <Cover key={song.id} url={song.thumbnailUrl} size={460} under={120} />
      <AnimatePresence>
        {pops > 0 && <motion.span key={pops} className="cover-heart" aria-hidden initial={{ scale: 0.3, opacity: 0 }} animate={{ scale: 1, opacity: 1 }} exit={{ opacity: 0 }} transition={{ type: "spring", stiffness: 380, damping: 14 }} onAnimationComplete={() => setTimeout(() => setPops(0), 350)}><Heart size={96} weight="fill" /></motion.span>}
      </AnimatePresence>
    </motion.div>
  );
}

/** The lyric size, remembered. The phone's range: 70% to 180% of 34 pixels. */
function useLyricScale() {
  const [scale, setScale] = useState(() => Number(localStorage.getItem("lyrics_scale")) || 1);
  const zoom = (by: number) => setScale((s) => {
    const next = Math.round(Math.min(1.8, Math.max(0.7, s + by)) * 10) / 10;
    localStorage.setItem("lyrics_scale", String(next));
    return next;
  });
  return [scale, zoom] as const;
}

function WrongLyrics({ song, found, close }: { song: Song; found: (l: Lyrics) => void; close: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [words, setWords] = useState(`${song.title} ${song.artist}`);
  const [state, setState] = useState<"" | "busy" | string>("");
  useEffect(() => { dialog.current?.showModal(); }, []);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!words.trim()) return;
    setState("busy");
    api.searchLyrics(song, words.trim()).then((l) => { if (l.lines.length) { found(l); close(); } else setState("Nothing found for those words."); }, (x) => setState(String(x)));
  };
  return (
    <dialog ref={dialog} onClose={close} aria-labelledby="wrong-title">
      <form onSubmit={submit}>
        <h2 id="wrong-title">Search lyrics</h2>
        <label>Words from the song, or its title and artist<input value={words} onChange={(e) => setWords(e.currentTarget.value)} autoFocus /></label>
        {state && state !== "busy" && <p role="alert">{state}</p>}
        <footer><button type="button" className="text-button" onClick={close}>Cancel</button><button className="text-button primary" disabled={state === "busy"}>{state === "busy" ? "Searching…" : "Search"}</button></footer>
      </form>
    </dialog>
  );
}

/** The lines only change when the line being sung does, not four times a second like the clock that decides it. */
const LyricLines = memo(function LyricLines({ lines, synced, current }: { lines: Lyrics["lines"]; synced: boolean; current: number }) {
  return lines.map((l, i) => (
    <button
      key={i} data-line={i} disabled={!synced} lang={/[ऀ-ॿ]/.test(l.text) ? "hi" : undefined}
      className={i === current ? "now" : i < current ? "past" : ""} aria-current={i === current || undefined} onClick={() => void api.seek(l.atMs)}
    >
      {l.text}
    </button>
  ));
});

function LyricsTab({ song }: { song: Song }) {
  const [found, setFound] = useState<Lyrics | string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [wrong, setWrong] = useState(false);
  const [scale, zoom] = useLyricScale();
  const box = useRef<HTMLDivElement>(null);
  const position = usePosition(500); // a line of lyrics lasts seconds: twice a second is plenty
  const lyrics = typeof found === "object" ? found : null;
  const current = lyrics?.synced ? currentLine(lyrics.lines, position) : -1;
  // scrolling by hand stops the following; it comes back by the pill, or after a few quiet seconds (the phone's 4)
  const [following, setFollowing] = useState(true);
  const touched = useRef(0);
  const scrolledByHand = () => { touched.current = Date.now(); setFollowing(false); };
  useEffect(() => {
    if (following) return;
    const back = setInterval(() => { if (Date.now() - touched.current >= 4000) setFollowing(true); }, 500);
    return () => clearInterval(back);
  }, [following]);
  useEffect(() => { setFollowing(true); setWrong(false); }, [song.id]); // words typed for the last song are not for this one

  useEffect(() => {
    let wanted = true;
    setFound(null);
    api.lyrics(song).then((l) => wanted && setFound(l), (e) => wanted && setFound(String(e)));
    return () => { wanted = false; };
  }, [song.id, attempt]);

  const centre = (behavior: ScrollBehavior) => {
    const line = box.current?.querySelector<HTMLElement>(`[data-line="${current}"]`);
    if (line && box.current) box.current.scrollTo({ top: line.offsetTop + line.offsetHeight / 2 - box.current.clientHeight / 2, behavior });
  };
  useEffect(() => { if (following) centre("smooth"); }, [current, following]);
  useLayoutEffect(() => centre("instant"), [scale]);

  const body = found === null ? <p className="note">Loading lyrics…</p>
    : typeof found === "string" ? <Failed message={found} retry={() => setAttempt((a) => a + 1)} />
    : found.lines.length === 0 ? <p className="note"><MusicNotes size={32} />No lyrics for this song<small>Try “Wrong lyrics?” to search with your own words.</small></p>
    : (
      <div
        className="lyrics" ref={box} data-synced={found.synced} style={{ fontSize: Math.round(34 * scale) }}
        onWheel={(e) => { if (e.ctrlKey) zoom(e.deltaY < 0 ? 0.1 : -0.1); else scrolledByHand(); }}
        onTouchMove={scrolledByHand} onPointerDown={(e) => { if (e.target === e.currentTarget) scrolledByHand(); }}
      >
        <LyricLines lines={found.lines} synced={found.synced} current={current} />
      </div>
    );
  return (
    <>
      {body}
      {!following && lyrics?.synced && current >= 0 && <button className="lyrics-back" onClick={() => setFollowing(true)}><ArrowDown size={14} weight="bold" />Back to current line</button>}
      <footer className="lyric-tools">
        <button className="text-button" aria-label="Smaller text" title="Smaller text" onClick={() => zoom(-0.1)}>A−</button>
        <button className="text-button" aria-label="Larger text" title="Larger text" onClick={() => zoom(0.1)}>A+</button>
        <button className="text-button quiet" onClick={() => setWrong(true)}>Wrong lyrics?</button>
        {lyrics && lyrics.lines.length > 0 && <small>{lyrics.synced ? "Synced lyrics" : "Lyrics"} from {lyrics.source}</small>}
      </footer>
      {wrong && <WrongLyrics song={song} found={setFound} close={() => setWrong(false)} />}
    </>
  );
}

function QueueTab() {
  const { songs, index, suggested } = useQueue();
  const list = useRef<HTMLDivElement>(null);
  const [dragged, setDragged] = useState<number | null>(null);
  const [over, setOver] = useState<number | null>(null);
  const still = useReducedMotion();
  const seen = new Map<string, number>(); // a song queued twice still gets a key of its own, and keeps it when it moves
  // the song playing is at the top when the list opens, and again when the music moves on
  const playing = index === null ? undefined : songs[index]?.id;
  const opened = useRef(false);
  useLayoutEffect(() => { list.current?.querySelector("[data-current]")?.scrollIntoView({ block: "start", behavior: opened.current && !still ? "smooth" : "instant" }); opened.current = true; }, [playing]); // braces: it returns a promise, which React would take for a clean-up
  const letGo = () => { setDragged(null); setOver(null); }; // dropped outside the list, or Escape: nothing moves
  const drop = () => {
    if (dragged !== null && over !== null && dragged !== over) void api.moveInQueue(dragged, over);
    letGo();
  };
  return (
    <div className="list" ref={list}>
      {songs.length > 0 && (
        <div className="queue-tools">
          <button className="text-button" onClick={() => void newPlaylistWith(songs, "")}>Save as playlist</button>
          <button className="text-button" disabled={index === null || index >= songs.length - 1} onClick={() => void attempt(api.clearUpcoming(), "Cleared what was up next")}>Clear</button>
        </div>
      )}
      {songs.map((song, i) => { const nth = seen.get(song.id) ?? 0; seen.set(song.id, nth + 1); return (
        // the rows slide to their new places; the wrapper is the motion element because the row's own drag events are the browser's
        <motion.div key={`${song.id}-${nth}`} layout={still ? false : "position"} transition={{ type: "spring", stiffness: 520, damping: 42 }}>
        <div
          className="queue-row" draggable data-dragged={dragged === i || undefined}
          data-over={over === i && dragged !== i ? (dragged! < i ? "below" : "above") : undefined}
          onDragStart={(e) => { e.dataTransfer.effectAllowed = "move"; setDragged(i); }}
          onDragOver={(e) => { e.preventDefault(); if (over !== i) setOver(i); }} onDrop={drop} onDragEnd={letGo}
          onKeyDown={(e) => {
            const to = e.key === "ArrowUp" ? i - 1 : e.key === "ArrowDown" ? i + 1 : -1;
            if (e.altKey && to >= 0 && to < songs.length) { e.preventDefault(); void api.moveInQueue(i, to); }
          }}
        >
          <DotsSixVertical size={18} className="grip" aria-hidden />
          <SongRow song={song} current={i === index} onPlay={() => void api.jumpTo(i)} actions={<>
            {suggested.includes(song.id) && <IconButton icon={ThumbsDown} label="Not interested" size={16} onClick={() => void api.notInterested(song).then(() => toast("Mero won't suggest this again"))} />}
            <IconButton icon={X} label="Remove from Up next" size={16} onClick={() => void api.removeFromQueue(i)} />
          </>} />
        </div>
        </motion.div>
      ); })}
    </div>
  );
}

function RelatedTab({ song }: { song: Song }) {
  const [found, setFound] = useState<Song[] | string | null>(null);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let wanted = true;
    setFound(fromYouTube(song) ? null : []); // a file or an episode: nothing to ask YouTube about
    if (!fromYouTube(song)) return;
    api.radio(song.id).then((s) => wanted && setFound(s.slice(0, 30)), (e) => wanted && setFound(String(e)));
    return () => { wanted = false; };
  }, [song.id, attempt]);
  if (found === null) return <p className="note">Loading similar songs…</p>;
  if (typeof found === "string") return <Failed message={found} retry={() => setAttempt((a) => a + 1)} />;
  if (found.length === 0) return <p className="note">No similar songs found.</p>;
  return <div className="list">{found.map((s, i) => <SongRow key={s.id} song={s} onPlay={() => void playFrom("Radio", found, i)} />)}</div>;
}

/** The Up Next layout: the next few songs under the controls; "All" opens the whole queue beside. */
function UpNextPeek({ all }: { all: () => void }) {
  const { songs, index } = useQueue();
  const next = index === null ? [] : songs.slice(index + 1, index + 4);
  if (next.length === 0) return null;
  return (
    <div className="peek">
      <header><b>Up next</b><button className="text-button" onClick={all}>All {songs.length - (index ?? 0) - 1}</button></header>
      {next.map((s, i) => <SongRow key={`${s.id}-${i}`} song={s} onPlay={() => void api.jumpTo(index! + 1 + i)} />)}
    </div>
  );
}

/** Where this music was picked from. */
function PlayingFrom() {
  const source = usePlaySource((s) => s.source);
  return <p className="playing-from"><small>Playing from</small><b>{source}</b></p>;
}

export function NowPlaying() {
  const tab = useUi((u) => u.nowTab);
  const setTab = (nowTab: Tab) => useUi.setState({ nowTab });
  const { song, status, error } = usePlayer();
  const variant = useSettings((s) => s.player_variant) ?? "classic";
  const tabs = useRef<HTMLDivElement>(null);
  const [line, setLine] = useState(0);
  const still = useReducedMotion();
  const open = useIsPresent(); // false while it slides away: what is under it already answers
  useLayoutEffect(() => {
    const on = tabs.current?.querySelector<HTMLElement>("[aria-selected=true]");
    if (on) setLine(on.offsetLeft + on.offsetWidth / 2 - 11);
  }, [tab]);
  if (!song) return null;
  // a list of songs fades at its edge only while there is more to scroll to
  const edge = (e: UIEvent<HTMLElement>) => { e.currentTarget.dataset.scrolled = String((e.target as HTMLElement).scrollTop > 4); };
  return (
    <motion.section
      className="now-playing" aria-label="Now Playing" data-variant={variant} inert={!open}
      initial={still ? false : { y: "100%" }} animate={{ y: 0 }} exit={still ? undefined : { y: "100%", transition: { duration: 0.3, ease: [0.4, 0, 0.7, 0.2] } }}
      transition={{ duration: 0.46, ease: [0.22, 1, 0.36, 1] }}
    >
      <Backdrop url={art(song.thumbnailUrl, 120)} />
      <div className="now-drag" data-tauri-drag-region />
      <IconButton icon={CaretDown} label="Close Now Playing (Esc)" className="now-close glass" onClick={() => useUi.setState({ nowPlaying: false })} />
      <PlayingFrom />
      <div className="now-song">
        <CoverGestures song={song} />
        <div className="now-heading">
          <div><Marquee text={song.title} className="now-title" /><button className="artist-link" title={`Go to ${song.artist}`} disabled={!song.artist || !fromYouTube(song)} onClick={() => void goToArtist(song.artist)}><Marquee text={songLine(song)} className="now-artist" /></button></div>
          <LikeButton song={song} size={24} />
          <AddButton song={song} size={22} />
          <SongMenuButton song={song} />
        </div>
        <Timeline stacked />
        <Transport large />
        <div className="now-extras"><SleepButton /><OutputButton /></div>
        {variant === "upnext" && <UpNextPeek all={() => setTab("queue")} />}
        {status === "failed" && <Failed message={error ?? "This song couldn't be played."} retry={() => void api.retry()} />}
      </div>
      <div className="now-side">
        <div className="tabs" role="tablist" ref={tabs}>
          {TABS.map(([id, label]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>{label}</button>)}
          <span className="tab-line" style={{ translate: `${line}px` }} />
        </div>
        <div className="tab-page" role="tabpanel" key={tab} onScrollCapture={edge}>
          <Guard>{tab === "lyrics" ? <LyricsTab song={song} /> : tab === "queue" ? <QueueTab /> : <RelatedTab song={song} />}</Guard>
        </div>
      </div>
    </motion.section>
  );
}
