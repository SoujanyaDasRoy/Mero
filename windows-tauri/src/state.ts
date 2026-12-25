import { listen } from "@tauri-apps/api/event";
import { useCallback, useEffect, useRef, useState } from "react";
import { create } from "zustand";
import { type ItemKind, type Lyrics, type Overview, type PlayerState, type QueueState, type Settings, type Song, type Source, api } from "./api";

export const usePlayer = create<PlayerState>(() => ({
  status: "idle", song: null, positionMs: 0, atMs: 0, durationMs: 0, error: null, shuffle: false, repeat: "off", volume: 1, speed: 1, elsewhere: false, sleepUntilMs: null, sleepAfterTrack: false,
}));

/** Whether YouTube knows this song: not a file on this PC, not a podcast episode. */
export const fromYouTube = (song: { id: string }) => !song.id.startsWith("local-") && !song.id.startsWith("pod:");

/** Where what is playing was picked from ("Playing from …"). Kept across restarts, like the queue it belongs to. */
const SOURCE_KEY = "mero.play-source";
export const usePlaySource = create<{ source: string }>(() => ({ source: localStorage.getItem(SOURCE_KEY) ?? "Mero" }));
const playingFrom = (source: string) => {
  localStorage.setItem(SOURCE_KEY, source);
  usePlaySource.setState({ source });
};
/** Plays songs and remembers the name of where they came from. */
export const playFrom = (source: string, songs: Song[], start = 0, shuffle?: boolean) => {
  playingFrom(source);
  return api.play(songs, start, shuffle);
};
/** A song picked on its own (a search result, a link), then music like it: the rest of a search is only more songs with that name. */
export const playSimilar = (source: string, song: Song) => {
  playingFrom(source);
  return api.playSimilar(song);
};

/** "Artist · Album", the album left out when it only repeats the artist (a podcast episode's show). */
export const songLine = (song: { artist: string; album: string }) => [song.artist, song.album !== song.artist && song.album].filter(Boolean).join(" · ");

export const useQueue = create<QueueState>(() => ({ songs: [], index: null, suggested: [] }));

export const useLibrary = create<Overview & { liked: Set<string>; kept: Set<string> }>(() => ({
  likedIds: [], keptIds: [], playlists: [], inPlaylists: {}, counts: [0, 0, 0, 0, 0, 0], liked: new Set(), kept: new Set(),
}));

export const useSettings = create<Settings>(() => ({}));

/** Where the page is. Now Playing is not a place: it covers whatever page is open, so going back never leaves the music (CLAUDE.md 7). */
export type Route =
  | { page: "home" | "friends" | "equalizer" }
  | { page: "settings"; tab?: SettingsTab }
  | { page: "library"; tab?: LibraryTab }
  | { page: "collection"; source: Source | { kind: "album" | "youtube"; id: string } }
  | { page: "artist"; id: string }
  | { page: "search"; query: string; kind?: ItemKind | "podcast" }
  | { page: "podcast"; feed: string; title: string; cover: string | null };

export type SettingsTab = "look" | "playback" | "library" | "meroid" | "about";
export type LibraryTab = "playlists" | "all" | "liked" | "recent" | "most" | "downloads" | "local";

interface Ui {
  history: Route[];
  /** Bumped by the reload button, to read the page again. */
  reload: number;
  /** Pages stepped back from, so Forward can return to them; a new page clears it. */
  ahead: Route[];
  nowPlaying: boolean;
  /** What Now Playing shows beside the song. */
  nowTab: "lyrics" | "queue" | "related";
  searching: boolean;
  /** The side panels open (true) or folded to a rail; remembered between runs. */
  left: boolean;
  right: boolean;
}

export const useUi = create<Ui>(() => ({
  history: [{ page: "home" }], reload: 0, ahead: [], nowPlaying: false, nowTab: "lyrics", searching: false,
  left: localStorage.getItem("panel_left") !== "false", right: localStorage.getItem("panel_right") !== "false",
}));

export const route = () => useUi.getState().history.at(-1)!;

/** Every navigation is a step Back can return to, sidebar pages included, as in Safari. Opening the page already showing adds nothing. */
export function go(to: Route) {
  useUi.setState((u) => JSON.stringify(u.history.at(-1)) === JSON.stringify(to)
    ? { nowPlaying: false, searching: false }
    : { history: [...u.history, to].slice(-30), ahead: [], nowPlaying: false, searching: false });
}

/** Replaces the page without adding a step, for a page changing its own view (a Library tab). */
export const swap = (to: Route) => useUi.setState((u) => ({ history: [...u.history.slice(0, -1), to] }));

/** Now Playing covers the page, so the first step back only takes it away. */
export const back = () => useUi.setState((u) => u.nowPlaying ? { nowPlaying: false } : u.history.length > 1
  ? { history: u.history.slice(0, -1), ahead: [...u.ahead, u.history.at(-1)!] } : {});

/** A playlist that is gone: Back and Forward no longer lead to it. */
export const forget = (id: string) => useUi.setState((u) => {
  const there = (r: Route) => !(r.page === "collection" && "id" in r.source && r.source.id === id);
  const history = u.history.filter(there);
  return { history: history.length ? history : [{ page: "home" }], ahead: u.ahead.filter(there) };
});

/** Reads the page and the library again. */
export function reloadPage() {
  kept.clear();
  void refreshLibrary();
  useUi.setState((u) => ({ reload: u.reload + 1, nowPlaying: false }));
}

export const forward = () => useUi.setState((u) => u.ahead.length
  ? { history: [...u.history, u.ahead.at(-1)!], ahead: u.ahead.slice(0, -1), nowPlaying: false } : {});

export async function refreshLibrary() {
  const o = await api.library();
  useLibrary.setState({ ...o, liked: new Set(o.likedIds), kept: new Set(o.keptIds) });
}

/** A change anywhere: the library, and the settings that ride on it (theme, accent), read again. */
const refreshSettings = async () => useSettings.setState(await api.settings(), true);

export async function connect() {
  await listen<PlayerState>("player", (e) => usePlayer.setState(e.payload));
  await listen<QueueState>("queue", (e) => useQueue.setState(e.payload));
  await listen("library", () => { void refreshLibrary(); void refreshSettings(); });
  usePlayer.setState(await api.player());
  useQueue.setState(await api.queue());
  await Promise.all([refreshLibrary(), refreshSettings()]);
}

/** Rust says where the song was and when; while it plays, the rest is arithmetic. */
export function positionAt(s: Pick<PlayerState, "status" | "positionMs" | "atMs" | "durationMs" | "speed">, now: number): number {
  const at = s.status === "playing" ? s.positionMs + Math.max(0, now - s.atMs) * s.speed : s.positionMs;
  return s.durationMs > 0 ? Math.min(at, s.durationMs) : at;
}

/** The last line that has begun, or -1 before the first. */
export function currentLine(lines: Lyrics["lines"], ms: number): number {
  return lines.findLastIndex((l) => l.atMs <= ms);
}

/** The position, every `every` ms (four times a second by default), and only while there is a window to see it in. */
export function usePosition(every = 250): number {
  const state = usePlayer();
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    setNow(Date.now());
    if (state.status !== "playing") return;
    const timer = setInterval(() => document.visibilityState === "visible" && setNow(Date.now()), every);
    return () => clearInterval(timer);
  }, [state, every]);
  return positionAt(state, Math.max(now, state.atMs));
}

/** What was last loaded, by name, so a page comes back as it was instead of loading again. The reload button forgets it all. */
export const kept = new Map<string, unknown>();

/**
 * Something to load: undefined while loading, the value, or the words for why it failed. `again` tries once more.
 * A change of `deps` reads it again behind what is on screen, which is never blanked. With `as` it is kept by that name.
 */
export function useLoad<T>(load: () => Promise<T>, deps: unknown[], as?: string): [T | undefined | { failed: string }, () => void] {
  const had = () => (as ? (kept.get(as) as T | undefined) : undefined);
  const [value, setValue] = useState<T | undefined | { failed: string }>(had);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let wanted = true;
    setValue((old) => (failed(old) ? undefined : old)); // only a retry after a failure shows loading again
    load().then(
      (v) => {
        if (as && v !== null && !(Array.isArray(v) && !v.length)) kept.set(as, v); // nothing yet: ask again next time
        if (wanted) setValue(v);
      },
      (e) => wanted && setValue((old) => (old !== undefined && !failed(old) ? old : { failed: typeof e === "string" ? e : "Something went wrong." })),
    );
    return () => { wanted = false; };
  }, [...deps, attempt]);
  return [value, () => setAttempt((a) => a + 1)];
}

/**
 * A list that keeps coming: the first page, then more each time `more` is called (the end of the list scrolling into view).
 * `items` is undefined while the first page loads, or `{ failed }` if it did not.
 */
export function useInfinite<T>(load: (token: string | null) => Promise<{ items: T[]; continuation: string | null }>, deps: unknown[], keyOf: (item: T) => string, as: string) {
  const [items, setItems] = useState<T[] | undefined | { failed: string }>(undefined);
  const [next, setNext] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const generation = useRef(0); // a newer search ignores what an older one still brings
  useEffect(() => {
    const mine = ++generation.current;
    setBusy(false);
    const had = kept.get(as) as { items: T[]; next: string | null } | undefined;
    if (had) { setItems(had.items); setNext(had.next); return; }
    setItems(undefined); setNext(null);
    load(null).then(
      (p) => { if (mine === generation.current) { setItems(p.items); setNext(p.continuation); } },
      (e) => { if (mine === generation.current) setItems({ failed: typeof e === "string" ? e : "Something went wrong." }); },
    );
  }, [...deps, attempt]);
  useEffect(() => { if (Array.isArray(items)) kept.set(as, { items, next }); }, [items, next]);
  const more = useCallback(() => {
    if (!next || busy || !Array.isArray(items)) return;
    const mine = generation.current;
    setBusy(true);
    load(next).then(
      (p) => {
        if (mine !== generation.current) return;
        const seen = new Set(items.map(keyOf));
        const fresh = p.items.filter((i) => !seen.has(keyOf(i)));
        setItems([...items, ...fresh]);
        setNext(fresh.length ? p.continuation : null); // a page with nothing new is the end
        setBusy(false);
      },
      () => { if (mine === generation.current) { setNext(null); setBusy(false); } }, // the list so far stays
    );
  }, [next, busy, items]);
  return { items, more, hasMore: next !== null, busy, retry: () => setAttempt((a) => a + 1) };
}

export const failed = (v: unknown): v is { failed: string } => typeof v === "object" && v !== null && "failed" in v;

/** Cover art at the size it is drawn. */
export const art = (url: string | null | undefined, px: number) => url?.replace(/=w\d+-h\d+[^/]*$/, `=w${px}-h${px}-l90-rj`);

export const clock = (ms: number) => {
  const s = Math.floor(ms / 1000);
  const [h, m, sec] = [Math.floor(s / 3600), Math.floor(s / 60) % 60, String(s % 60).padStart(2, "0")];
  return h ? `${h}:${String(m).padStart(2, "0")}:${sec}` : `${m}:${sec}`;
};

export const songs = (n: number) => (n === 1 ? "1 song" : `${n} songs`);
