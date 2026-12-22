// What the empty search box offers: what was opened before, the artists this person plays, where they left off, and genres to
// browse (the phone's SearchScreen.kt, in the shape of Safari's start page).
import { X } from "@phosphor-icons/react";
import { useState } from "react";
import { type SearchItem, type Song, api } from "./api";
import { openItem } from "./Home";
import { Cover, attempt } from "./parts";
import { failed, go, playFrom, useLoad, useUi } from "./state";

const KEY = "mero.recent-results";
const MAX_RECENT = 15;

/** What was opened from search, most recent first. This PC only; a song is kept by its id, never an address. */
export function recentResults(): SearchItem[] {
  try { return JSON.parse(localStorage.getItem(KEY) ?? "[]") as SearchItem[]; } catch { return []; }
}

export function remember(item: SearchItem) {
  localStorage.setItem(KEY, JSON.stringify([item, ...recentResults().filter((r) => r.id !== item.id)].slice(0, MAX_RECENT)));
}

// the phone's discovery seeds (HomeRepository.kt), here as things to browse
const GENRES = [
  "top hits", "bollywood hits", "lo-fi beats", "indie rock", "hip hop", "punjabi hits", "classic rock", "electronic", "jazz", "r&b",
  "acoustic covers", "90s bollywood", "tamil hits", "pop anthems", "telugu hits", "arijit singh", "workout songs", "chill vibes",
  "road trip songs", "soft rock", "edm bangers", "rap classics", "romantic hits", "sufi songs", "malayalam hits", "kannada hits",
  "2000s pop", "80s classics", "reggaeton", "k-pop", "afrobeats", "instrumental focus", "monsoon songs", "party anthems", "ghazals",
  "indie pop", "metal classics", "blues", "house music", "trap", "old is gold", "late night drive", "study beats", "feel good",
];
// Apple's top-level podcast genres (SearchExtras.kt): its directory matches a show's genre as well as its name
const PODCAST_CATEGORIES = [
  "Comedy", "News", "True Crime", "Society & Culture", "Business", "Technology", "Health & Fitness", "History", "Science", "Sports",
  "Education", "Arts", "Music", "TV & Film", "Kids & Family", "Fiction", "Religion & Spirituality", "Leisure",
];
const titled = (s: string) => s.replace(/(^|\s)\w/g, (c) => c.toUpperCase());

export function StartPage({ at, hover }: { at: number; hover: (i: number) => void }) {
  const [recents, setRecents] = useState(recentResults);
  const [all, setAll] = useState(false);
  const [last] = useLoad(() => api.songs({ kind: "recent" }), [], "start recent");
  // a picture for each of the artists played most; with no history, for the artists behind the first few genres
  const [faces] = useLoad(async () => {
    const names = await api.topArtists();
    const found = await Promise.all((names.length ? names : GENRES.slice(0, 8)).map((n) => api.search(n, "artist").then((r) => r.find((a) => a.thumbnailUrl), () => undefined)));
    const faces = found.filter((a): a is SearchItem => !!a);
    return { played: names.length > 0, faces: faces.filter((a, i) => faces.findIndex((b) => b.id === a.id) === i) };
  }, [], "start artists");
  // a new order each day, so the same eight are not always the ones on show
  const from = Math.floor(Date.now() / 86_400_000) % GENRES.length;
  const genres = [...GENRES.slice(from), ...GENRES.slice(0, from)];

  const leave = () => useUi.setState({ searching: false });
  const open = (item: SearchItem) => { leave(); remember(item); openItem(item, [item]); };
  const songs: Song[] = last && !failed(last) ? last.slice(0, 10) : [];

  return (
    <>
      {recents.length > 0 && (
        <>
          <div className="offers-head"><p className="offers-title">Recent searches</p>
            <button onClick={() => { localStorage.removeItem(KEY); setRecents([]); }}><X size={12} />Clear</button></div>
          <div className="start-recents">
            {recents.map((r, i) => (
              <button key={r.id} role="option" aria-selected={at === i} className="offer song" onClick={() => open(r)} onMouseEnter={() => hover(i)}>
                <Cover url={r.thumbnailUrl} size={36} className={r.kind === "artist" ? "round" : ""} /><span><b>{r.title}</b><i>{r.subtitle}</i></span>
              </button>
            ))}
          </div>
        </>
      )}
      {faces && !failed(faces) && faces.faces.length > 0 && (
        <>
          <p className="offers-title">{faces.played ? "Artists you play" : "Artists"}</p>
          <div className="start-row">
            {faces.faces.map((a) => (
              <button key={a.id} className="start-face" onClick={() => open(a)}><Cover url={a.thumbnailUrl} size={72} className="round" /><b>{a.title}</b></button>
            ))}
          </div>
        </>
      )}
      {songs.length > 0 && (
        <>
          <p className="offers-title">Pick up where you left off</p>
          <div className="start-row">
            {songs.map((s, i) => (
              <button key={s.id} className="start-song" onClick={() => { leave(); void attempt(playFrom("Where you left off", songs, i)); }}>
                <Cover url={s.thumbnailUrl} size={92} /><b>{s.title}</b><i>{s.artist}</i>
              </button>
            ))}
          </div>
        </>
      )}
      <p className="offers-title">Browse</p>
      <div className="start-genres">
        {(all ? genres : genres.slice(0, 8)).map((g) => <button key={g} className="chip" onClick={() => { leave(); go({ page: "search", query: titled(g) }); }}>{titled(g)}</button>)}
        <button className="chip quiet" onClick={() => setAll(!all)}>{all ? "Show fewer" : `Show all ${genres.length}`}</button>
      </div>
      <p className="offers-title">Podcasts</p>
      <div className="start-genres">
        {PODCAST_CATEGORIES.map((c) => <button key={c} className="chip" onClick={() => { leave(); go({ page: "search", query: c, kind: "podcast" }); }}>{c}</button>)}
      </div>
    </>
  );
}
