// The parts that are always there: the top bar (which is also the window's title bar) and the player bar. The side panels are in Panels.tsx.
import {
  ArrowClockwise, CaretDown, Headphones, Plus, CaretLeft, CaretRight, CaretUp, Minus, Pause, Play, Queue, Repeat, RepeatOnce, Shuffle, ShareNetwork, SkipBack, SkipForward, SpeakerHigh, SpeakerSlash,
  SpinnerGap, Square, X,
} from "@phosphor-icons/react";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { useId, useRef, useState } from "react";
import { type Song, api, songLink } from "./api";
import tile from "./assets/mero_tile.png";
import { DropdownMenu } from "radix-ui";
import { toast } from "sonner";
import { AddButton, Cover, IconButton, LikeButton, Marquee, Slider, SongMenuButton, attempt, goToArtist, newPlaylistWith } from "./parts";
import { OutputButton } from "./OutputPicker";
import { SleepButton } from "./SleepButton";
import { SearchBox } from "./SearchBox";
import { useFriends } from "./Friends";
import { toggleLeft, toggleRight } from "./Panels";
import { back, clock, forward, fromYouTube, go, usePlayer, usePosition, useUi } from "./state";

/** Apple's sidebar symbol: a deeply rounded window with a divider; the pane it controls fills in while it is open. */
function SidebarGlyph({ on, className }: { on: boolean; className?: string }) {
  const clip = useId();
  return (
    <svg className={className} width="26" height="26" viewBox="0 0 26 26" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" aria-hidden>
      <clipPath id={clip}><rect x="3" y="4.5" width="20" height="17" rx="6" /></clipPath>
      {on && <rect x="3" y="4.5" width="7.5" height="17" fill="currentColor" fillOpacity="0.35" stroke="none" clipPath={`url(#${clip})`} />}
      <rect x="3" y="4.5" width="20" height="17" rx="6" />
      <path d="M10.5 4.5v17" />
    </svg>
  );
}

export function WindowButtons() {
  const w = getCurrentWindow();
  return (
    <div className="window-buttons">
      <button aria-label="Minimise" onClick={() => void w.minimize()}><Minus size={14} /></button>
      <button aria-label="Maximise" onClick={() => void w.toggleMaximize()}><Square size={12} /></button>
      <button aria-label="Close" className="close" onClick={() => void w.close()}><X size={14} /></button>
    </div>
  );
}

async function shareSong(song: Song | null) {
  if (!song) return toast("Play a song to share it");
  if (!fromYouTube(song)) return toast("Only songs from YouTube have a link to share");
  await attempt(navigator.clipboard.writeText(songLink(song.id)), `Copied the link to ${song.title}`);
}

/**
 * The top bar, copied from Safari's toolbar: the sidebar button with its menu and the Back / Forward pair on the left, one
 * rounded field in the middle (which is also the search), and on the right Share, New playlist and the Now panel. Plain
 * icons in soft pills. The panel buttons never move or vanish, folded or open.
 */
export function TopBar() {
  const { left, right, history, ahead } = useUi();
  const song = usePlayer((p) => p.song);
  return (
    <header className="top-bar" data-tauri-drag-region>
      <div className="tb-side" data-tauri-drag-region>
        <img className="brand-tile" src={tile} alt="Mero" draggable={false} data-tauri-drag-region />
        <div className="tb-pill">
          <button className="tb-icon" aria-pressed={left} aria-label={left ? "Fold the left panel" : "Open the left panel"} title={left ? "Fold the left panel" : "Open the left panel"} onClick={toggleLeft}>
            <SidebarGlyph on={left} />
          </button>
          <DropdownMenu.Root>
            <DropdownMenu.Trigger className="tb-chevron" aria-label="Panels"><CaretDown size={12} weight="bold" /></DropdownMenu.Trigger>
            <DropdownMenu.Portal>
              <DropdownMenu.Content className="menu" align="start" sideOffset={8}>
                <DropdownMenu.Item className="menu-item" onSelect={toggleLeft}>{left ? "Fold the left panel" : "Open the left panel"}</DropdownMenu.Item>
                <DropdownMenu.Item className="menu-item" onSelect={toggleRight}>{right ? "Hide the Now panel" : "Show the Now panel"}</DropdownMenu.Item>
              </DropdownMenu.Content>
            </DropdownMenu.Portal>
          </DropdownMenu.Root>
        </div>
        <div className="tb-pill">
          <button className="tb-icon" aria-label="Back (Alt Left)" title="Back (Alt Left)" onClick={back} disabled={history.length < 2}><CaretLeft size={19} weight="bold" /></button>
          <button className="tb-icon" aria-label="Forward (Alt Right)" title="Forward (Alt Right)" onClick={forward} disabled={!ahead.length}><CaretRight size={19} weight="bold" /></button>
        </div>
      </div>
      <SearchBox />
      <div className="tb-side end" data-tauri-drag-region>
        <div className="tb-pill">
          <button className="tb-icon tb-extra" aria-label="Share the playing song" title="Copy a link to the playing song" onClick={() => void shareSong(song)}><ShareNetwork size={21} /></button>
          <button className="tb-icon tb-extra" aria-label="New playlist" title="New playlist" onClick={() => void newPlaylistWith([])}><Plus size={22} /></button>
          <button className="tb-icon" aria-pressed={right} aria-label={right ? "Hide the Now panel" : "Show the Now panel"} title={right ? "Hide the Now panel" : "Show the Now panel"} onClick={toggleRight}>
            <SidebarGlyph on={right} className="mirror" />
          </button>
        </div>
      </div>
    </header>
  );
}

/** Previous, play and next, with shuffle and repeat around them. The same on the bar and in Now Playing. */
export function Transport({ large }: { large?: boolean }) {
  const { status, shuffle, repeat } = usePlayer();
  const playing = status === "playing";
  const still = useReducedMotion();
  const after = { off: "all", all: "one", one: "off" } as const;
  const repeatLabel = { off: "Repeat is off", all: "Repeating everything", one: "Repeating this song" }[repeat];
  const Main = status === "loading" ? SpinnerGap : playing ? Pause : Play;
  return (
    <div className={`transport ${large ? "large" : ""}`}>
      <IconButton icon={Shuffle} size={large ? 20 : 18} label={shuffle ? "Shuffle is on" : "Shuffle is off"} on={shuffle} onClick={() => void api.setShuffle(!shuffle)} />
      <IconButton icon={SkipBack} label="Previous (Ctrl+←)" filled size={24} className="strong" onClick={() => void api.previous()} />
      <button className="play" aria-label={playing ? "Pause" : "Play"} title={`${playing ? "Pause" : "Play"} (Space)`} onClick={() => void api.toggle()}>
        {/* the glyph turns into the next one instead of being swapped */}
        <AnimatePresence mode="popLayout" initial={false}>
          <motion.span key={Main === Pause ? "pause" : Main === Play ? "play" : "wait"} className="play-glyph"
            initial={still ? false : { scale: 0.5, opacity: 0, rotate: -40 }} animate={{ scale: 1, opacity: 1, rotate: 0 }} exit={still ? undefined : { scale: 0.5, opacity: 0, rotate: 40 }} transition={{ type: "spring", stiffness: 520, damping: 30 }}>
            <Main size={large ? 32 : 26} weight={status === "loading" ? "regular" : "fill"} className={status === "loading" ? "spin" : ""} />
          </motion.span>
        </AnimatePresence>
      </button>
      <IconButton icon={SkipForward} label="Next (Ctrl+→)" filled size={24} className="strong" onClick={() => void api.next()} />
      <IconButton icon={repeat === "one" ? RepeatOnce : Repeat} size={large ? 20 : 18} label={repeatLabel} on={repeat !== "off"} onClick={() => void api.setRepeat(after[repeat])} />
    </div>
  );
}

export function Timeline({ stacked }: { stacked?: boolean }) {
  const { durationMs, status } = usePlayer();
  // once a second is plenty for a thin bar and its clock; Now Playing, which follows lyrics, wants it quicker
  const position = usePosition(useUi((u) => u.nowPlaying) ? 500 : 1000);
  const [held, setHeld] = useState<number | null>(null);
  const still = status !== "playing" && status !== "paused";
  return (
    <div className={`timeline ${stacked ? "stacked" : ""}`}>
      <span>{clock(held ?? position)}</span>
      <Slider label="Position in the song" value={position} max={durationMs} disabled={still} onMove={setHeld} onCommit={(v) => void api.seek(v)} valueText={`${clock(held ?? position)} of ${clock(durationMs)}`} />
      <span>{durationMs > 0 ? clock(durationMs) : ""}</span>
    </div>
  );
}

function Volume() {
  const volume = usePlayer((p) => p.volume);
  const before = useRef(1); // what to come back to from mute
  const toggle = () => {
    if (volume > 0) before.current = volume;
    void api.setVolume(volume > 0 ? 0 : before.current);
  };
  return (
    <div className="volume">
      <IconButton icon={volume === 0 ? SpeakerSlash : SpeakerHigh} label={volume === 0 ? "Unmute" : "Mute"} onClick={toggle} />
      <Slider label="Volume" value={volume * 100} max={100} onMove={(v) => v !== null && void api.setVolume(v / 100)} onCommit={(v) => void api.setVolume(v / 100)} valueText={`${Math.round(volume * 100)}%`} />
    </div>
  );
}

/** While listening along, a small reminder of with whom, which opens Friends. */
function AlongPill() {
  const f = useFriends((s) => s.overview?.following);
  if (f?.state !== "on") return null;
  return <button className="along-pill" onClick={() => go({ page: "friends" })} title="Listening along"><Headphones size={14} weight="fill" />{f.name}</button>;
}

export function PlayerBar({ showQueue }: { showQueue: () => void }) {
  const { song, status, error } = usePlayer();
  const expand = () => useUi.setState({ nowPlaying: true });
  const line = status === "failed" ? error : status === "loading" ? "Loading…" : song?.artist;
  return (
    <section className="player-bar" aria-label="Player">
      <div className="bar-song">
        <button onClick={expand} disabled={!song} title={song ? "Open Now Playing" : undefined} aria-label="Open Now Playing">
          <Cover url={song?.thumbnailUrl} size={64} />
        </button>
        <span className="bar-words">
          <button className="bar-name" onClick={expand} disabled={!song}><Marquee text={song?.title ?? "Nothing playing"} className="bar-title" /></button>
          {song && line === song.artist && fromYouTube(song)
            ? <button className="artist-link" title={`Go to ${song.artist}`} onClick={() => void goToArtist(song.artist)}><Marquee text={song.artist} /></button>
            : <Marquee text={line ?? "Pick a song to start"} className={status === "failed" ? "failed" : ""} />}
        </span>
        {status === "failed" && <IconButton icon={ArrowClockwise} label="Try again" onClick={() => void api.retry()} />}
        {status === "failed" && <OutputButton />}
        <AlongPill />
      </div>
      <div className="bar-center">
        {/* two song actions each side of the transport; the slots keep play in the middle with or without a song */}
        <div className="bar-controls">
          <span className="bar-slot">{song && <IconButton icon={ShareNetwork} label="Copy a link to this song" onClick={() => void shareSong(song)} />}</span>
          <span className="bar-slot">{song && <LikeButton song={song} />}</span>
          <Transport />
          <span className="bar-slot">{song && <AddButton song={song} />}</span>
          <span className="bar-slot">{song && <SongMenuButton song={song} />}</span>
        </div>
        <Timeline />
      </div>
      <div className="bar-right">
        <IconButton icon={Queue} label="Up next" onClick={showQueue} disabled={!song} />
        <SleepButton />
        <OutputButton />
        <Volume />
        <IconButton icon={CaretUp} label="Now Playing" className="bar-expand" onClick={expand} disabled={!song} />
      </div>
    </section>
  );
}
