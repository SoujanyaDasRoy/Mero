// The parts that are always there: the top bar (which is also the window's title bar), the sidebar and the player bar.
import {
  ArrowClockwise, ArrowLeft, Books, Headphones, Plus, CaretUp, GearSix, House, MagnifyingGlass, Minus, Pause, Play, Queue, Repeat, RepeatOnce, Shuffle, SkipBack, SkipForward, SpeakerHigh, SpeakerSlash,
  SpinnerGap, Square, UsersThree, X, type Icon,
} from "@phosphor-icons/react";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { useRef, useState } from "react";
import { api } from "./api";
import markDark from "./assets/mero_mark_dark.png";
import { Cover, IconButton, LikeButton, Marquee, Slider, newPlaylistWith } from "./parts";
import { useFriends, useWaiting } from "./Friends";
import { type Route, back, clock, go, useLibrary, usePlayer, usePosition, useUi } from "./state";

type Page = "home" | "library" | "friends" | "settings";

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

export function TopBar() {
  return (
    <header className="top-bar" data-tauri-drag-region>
      <div className="brand" data-tauri-drag-region>
        <span className="brand-tile"><img src={markDark} alt="" draggable={false} /></span>
        <span>Mero</span>
      </div>
      <BackButton />
      <button className="search-field" onClick={() => useUi.setState({ searching: true })}>
        <MagnifyingGlass size={16} /><span>Search songs, artists, albums</span><kbd>Ctrl K</kbd>
      </button>
    </header>
  );
}

function BackButton() {
  const can = useUi((u) => u.history.length > 1);
  return <IconButton icon={ArrowLeft} label="Back (Alt Left)" onClick={back} disabled={!can} className="back" />;
}

const PAGES: [Page, string, Icon][] = [["home", "Home", House], ["library", "Library", Books], ["friends", "Friends", UsersThree]];

function NavRow({ page, label, icon: Glyph }: { page: Page; label: string; icon: Icon }) {
  const active = useUi((u) => u.history[0].page === page);
  const waiting = useWaiting();
  const badge = page === "friends" && waiting > 0;
  return (
    <button className="nav-row" aria-current={active ? "page" : undefined} title={label} onClick={() => go({ page } as Route)}>
      <span className="nav-icon"><Glyph size={24} /><Glyph size={24} weight="fill" /></span><span className="nav-label">{label}</span>{badge && <span className="badge" aria-label={`${waiting} waiting`}>{waiting}</span>}
    </button>
  );
}

/** The person's own playlists, one click away from anywhere. */
function SidebarPlaylists() {
  const playlists = useLibrary((l) => l.playlists);
  const open = useUi((u) => { const r = u.history.at(-1)!; return r.page === "collection" && "id" in r.source ? r.source.id : null; });
  return (
    <section className="side-playlists" aria-label="Playlists">
      <header><span>Playlists</span><IconButton icon={Plus} label="New playlist" size={16} onClick={() => void newPlaylistWith([])} /></header>
      <div>
        {playlists.map((p) => (
          <button key={p.id} className="side-playlist" aria-current={open === p.id ? "page" : undefined} title={p.name} onClick={() => go({ page: "collection", source: { kind: p.kind, id: p.id } })}>
            <Cover url={p.cover ?? p.art[0]} size={32} /><span>{p.name}</span>
          </button>
        ))}
      </div>
    </section>
  );
}

export function Sidebar() {
  return (
    <nav className="sidebar" aria-label="Main">
      {PAGES.map(([page, label, icon]) => <NavRow key={page} page={page} label={label} icon={icon} />)}
      <SidebarPlaylists />
      <span className="grow" />
      <NavRow page="settings" label="Settings" icon={GearSix} />
    </nav>
  );
}

/** Previous, play and next, with shuffle and repeat around them. The same on the bar and in Now Playing. */
export function Transport({ large }: { large?: boolean }) {
  const { status, shuffle, repeat } = usePlayer();
  const playing = status === "playing";
  const after = { off: "all", all: "one", one: "off" } as const;
  const repeatLabel = { off: "Repeat is off", all: "Repeating everything", one: "Repeating this song" }[repeat];
  const Main = status === "loading" ? SpinnerGap : playing ? Pause : Play;
  return (
    <div className={`transport ${large ? "large" : ""}`}>
      <IconButton icon={Shuffle} label={shuffle ? "Shuffle is on" : "Shuffle is off"} on={shuffle} onClick={() => void api.setShuffle(!shuffle)} />
      <IconButton icon={SkipBack} label="Previous (Ctrl+←)" filled size={24} className="strong" onClick={() => void api.previous()} />
      <button className="play" aria-label={playing ? "Pause" : "Play"} title={`${playing ? "Pause" : "Play"} (Space)`} onClick={() => void api.toggle()}>
        <Main size={large ? 32 : 26} weight={status === "loading" ? "regular" : "fill"} className={status === "loading" ? "spin" : ""} />
      </button>
      <IconButton icon={SkipForward} label="Next (Ctrl+→)" filled size={24} className="strong" onClick={() => void api.next()} />
      <IconButton icon={repeat === "one" ? RepeatOnce : Repeat} label={repeatLabel} on={repeat !== "off"} onClick={() => void api.setRepeat(after[repeat])} />
    </div>
  );
}

export function Timeline({ stacked }: { stacked?: boolean }) {
  const { durationMs, status } = usePlayer();
  const position = usePosition();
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
        <button onClick={expand} disabled={!song} title={song ? "Open Now Playing" : undefined}>
          <Cover url={song?.thumbnailUrl} size={64} />
          <span className="bar-words">
            <Marquee text={song?.title ?? "Nothing playing"} className="bar-title" />
            <Marquee text={line ?? "Pick a song to start"} className={status === "failed" ? "failed" : ""} />
          </span>
        </button>
        {status === "failed" && <IconButton icon={ArrowClockwise} label="Try again" onClick={() => void api.retry()} />}
        {song && status !== "failed" && <LikeButton song={song} />}
        <AlongPill />
      </div>
      <Transport />
      <Timeline />
      <div className="bar-right">
        <IconButton icon={Queue} label="Up next" onClick={showQueue} disabled={!song} />
        <Volume />
        <IconButton icon={CaretUp} label="Now Playing" onClick={expand} disabled={!song} />
      </div>
    </section>
  );
}
