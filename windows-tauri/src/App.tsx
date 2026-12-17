import { MagnifyingGlass, MusicNotes, Pause, Play, SlidersHorizontal, SpinnerGap } from "@phosphor-icons/react";
import { invoke } from "@tauri-apps/api/core";
import { type FormEvent, useEffect, useRef, useState } from "react";
import { type Lyrics, type SearchItem, type Song, art, clock, currentLine, usePlayer, usePosition } from "./player";

/**
 * The cover, blurred once onto 96 pixels and stretched over the window: a live blur that size costs the graphics process over 100 MB.
 * The new one fades in over the old, so the colour never dips.
 */
function Backdrop({ url }: { url?: string }) {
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

function SeekBar() {
  const { durationMs, status } = usePlayer();
  const position = usePosition();
  const [held, setHeld] = useState<number | null>(null);
  const at = held ?? position;
  return (
    <div className="seek">
      <input
        type="range" aria-label="Seek" min={0} max={durationMs || 1} value={at} disabled={status === "idle" || status === "loading"}
        style={{ "--done": `${(100 * at) / (durationMs || 1)}%` } as React.CSSProperties}
        onChange={(e) => setHeld(e.currentTarget.valueAsNumber)}
        onPointerUp={() => { if (held !== null) void invoke("seek", { ms: Math.round(held) }).then(() => setHeld(null)); }}
        onKeyUp={() => { if (held !== null) void invoke("seek", { ms: Math.round(held) }).then(() => setHeld(null)); }}
      />
      <div className="times"><span>{clock(at)}</span><span>{clock(durationMs)}</span></div>
    </div>
  );
}

function LyricsPanel({ song }: { song: Song }) {
  const [found, setFound] = useState<Lyrics | string | null>(null);
  const box = useRef<HTMLDivElement>(null);
  const position = usePosition();
  const lines = found && typeof found === "object" ? found.lines : [];
  const synced = typeof found === "object" && !!found?.synced;
  const current = synced ? currentLine(lines, position) : -1;

  useEffect(() => {
    let wanted = true;
    setFound(null);
    invoke<Lyrics>("lyrics", { song }).then((l) => wanted && setFound(l), (e) => wanted && setFound(String(e)));
    return () => { wanted = false; };
  }, [song.id]);

  useEffect(() => {
    const line = box.current?.querySelector<HTMLElement>(`[data-line="${current}"]`);
    if (line && box.current) box.current.scrollTo({ top: line.offsetTop + line.offsetHeight / 2 - box.current.clientHeight / 2, behavior: "smooth" });
  }, [current]);

  if (found === null) return <p className="note">Loading lyrics…</p>;
  if (typeof found === "string") return <p className="note">{found}</p>;
  if (lines.length === 0) return <p className="note"><MusicNotes size={32} />No lyrics for this song</p>;
  return (
    <div className="lyrics" ref={box} data-synced={synced}>
      {lines.map((l, i) => (
        <button
          key={i} data-line={i} disabled={!synced} lang={/[ऀ-ॿ]/.test(l.text) ? "hi" : undefined}
          className={i === current ? "now" : i < current ? "past" : ""} onClick={() => void invoke("seek", { ms: l.atMs })}
        >
          {l.text}
        </button>
      ))}
      <small>{synced ? "Synced lyrics" : "Lyrics"} · {found.source}</small>
    </div>
  );
}

function Search() {
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<SearchItem[] | string | null>(null);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (query.trim()) invoke<SearchItem[]>("search", { query }).then(setResults, (x) => setResults(String(x)));
  };
  return (
    <form className="search" onSubmit={submit} onKeyDown={(e) => e.key === "Escape" && setResults(null)}>
      <MagnifyingGlass size={18} />
      <input aria-label="Search songs" placeholder="Search songs" value={query} onChange={(e) => setQuery(e.currentTarget.value)} autoFocus />
      {results && (
        <div className="results">
          {typeof results === "string" ? <p>{results}</p> : results.slice(0, 8).map((r) => (
            <button key={r.id} type="button" onClick={() => { setResults(null); void invoke("play", { song: r.song }); }}>
              <img src={art(r.thumbnailUrl, 88)} alt="" /><span><b>{r.title}</b><i>{r.subtitle}</i></span>
            </button>
          ))}
        </div>
      )}
    </form>
  );
}

export function App() {
  const { song, status, error, eqOn } = usePlayer();
  return (
    <>
      <Backdrop url={art(song?.thumbnailUrl ?? null, 120)} />
      <Search />
      {song ? (
        <main>
          <section className="player">
            <img className="cover" src={art(song.thumbnailUrl, 800)} alt="" />
            <h1 title={song.title}>{song.title}</h1>
            <p title={song.artist}>{[song.artist, song.album].filter(Boolean).join(" · ")}</p>
            <SeekBar />
            <div className="controls">
              <button className="quiet" aria-label="Bass boost" title="Bass boost" aria-pressed={eqOn} onClick={() => void invoke("bass", { on: !eqOn })}><SlidersHorizontal size={22} /></button>
              <button className="main" aria-label={status === "playing" ? "Pause" : "Play"} onClick={() => void invoke(status === "failed" || status === "idle" ? "play" : "toggle", { song })}>
                {status === "loading" ? <SpinnerGap size={30} className="spin" /> : status === "playing" ? <Pause size={30} weight="fill" /> : <Play size={30} weight="fill" />}
              </button>
              <span className="quiet" />
            </div>
            {error && <p className="error" role="alert">{error}</p>}
          </section>
          <LyricsPanel song={song} />
        </main>
      ) : <p className="note welcome"><MusicNotes size={40} />Search for a song to start</p>}
    </>
  );
}
