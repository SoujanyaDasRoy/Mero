// Search results and artist pages: YouTube Music's catalogue, one fetch each.
import { Play, Shuffle } from "@phosphor-icons/react";
import { type ItemKind, api } from "./api";
import { openItem } from "./Home";
import { Button, Card, Cover, Empty, Failed, Loading, More, Section, Shelf, SongList, attempt } from "./parts";
import { remember } from "./recents";
import { failed, go, playFrom, swap, useInfinite, useLoad } from "./state";

const KINDS: [ItemKind | "podcast", string][] = [["song", "Songs"], ["album", "Albums"], ["artist", "Artists"], ["playlist", "Playlists"], ["podcast", "Podcasts"]];

function SearchHead({ query, kind }: { query: string; kind: ItemKind | "podcast" }) {
  return (
    <>
      <header className="page-head"><h1>“{query}”</h1></header>
      <div className="segmented" role="tablist" aria-label="Show">
        {KINDS.map(([k, label]) => <button key={k} role="tab" aria-selected={kind === k} onClick={() => swap({ page: "search", query, kind: k })}>{label}</button>)}
      </div>
    </>
  );
}

export function Search({ query, kind = "song" }: { query: string; kind?: ItemKind | "podcast" }) {
  return kind === "podcast" ? <ShowResults query={query} /> : <CatalogueResults query={query} kind={kind} />;
}

/** Shows from Apple's podcast directory. */
function ShowResults({ query }: { query: string }) {
  const [shows, again] = useLoad(() => api.podcastSearch(query), [query], `shows ${query}`);
  return (
    <>
      <SearchHead query={query} kind="podcast" />
      {shows === undefined ? <Loading what="Searching…" />
        : failed(shows) ? <Failed message={shows.failed} retry={again} />
        : shows.length === 0 ? <Empty title={`No podcasts found for “${query}”`}><p>Check the spelling, or try fewer words.</p></Empty>
        : <div className="card-grid">{shows.map((s) => <Card key={s.feed} title={s.title} subtitle={s.author} url={s.thumbnailUrl} open={() => go({ page: "podcast", feed: s.feed, title: s.title, cover: s.thumbnailUrl })} size={176} />)}</div>}
    </>
  );
}

export const plain = (t: string) => t.toLowerCase().replace(/[^\p{L}\p{N} ]/gu, "").replace(/\s+/g, " ").trim();

/** Edit distance, for telling "dafft punk" from "daft punk". */
export function distance(a: string, b: string) {
  let row = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const next = [i];
    for (let j = 1; j <= b.length; j++) next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
    row = next;
  }
  return row[b.length];
}

/** What was typed names this artist, give or take a slip of the finger. */
export const names = (query: string, artist: string) => {
  const [q, a] = [plain(query), plain(artist)];
  return q.length > 1 && (a === q || a.startsWith(`${q} `) || distance(q, a) <= Math.floor(a.length / 5));
};

/** Above the songs: the artist the search is most likely after, if it is clear which, with a way to play them. */
function TopArtist({ query }: { query: string }) {
  const [found] = useLoad(() => api.search(query, "artist"), [query], `top ${query}`);
  const artist = Array.isArray(found) ? found.find((i) => i.kind === "artist" && names(query, i.title)) : undefined;
  if (!artist) return null;
  return (
    <button className="top-artist" onClick={() => { remember(artist); go({ page: "artist", id: artist.id }); }}>
      <Cover url={artist.thumbnailUrl} size={64} className="round" />
      <span><b>{artist.title}</b><i>Artist · open their page</i></span>
    </button>
  );
}

function CatalogueResults({ query, kind }: { query: string; kind: ItemKind }) {
  const feed = useInfinite((token) => api.searchPage(query, kind, token), [query, kind], (i) => i.id, `search ${kind} ${query}`);
  const [found, again] = [feed.items, feed.retry] as const;
  return (
    <>
      <SearchHead query={query} kind={kind} />
      {kind === "song" && <TopArtist query={query} />}
      {found === undefined ? <Loading what="Searching…" />
        : failed(found) ? <Failed message={found.failed} retry={again} />
        : found.length === 0 ? <Empty title={`Nothing found for “${query}”`}><p>Check the spelling, or try fewer words.</p></Empty>
        : kind === "song" ? <SongList songs={found.flatMap((i) => (i.song ? [i.song] : []))} from="Search" similar opened={(s) => { const item = found.find((i) => i.id === s.id); if (item) remember(item); }} />
        : <div className="card-grid">{found.map((i) => <Card key={i.id} title={i.title} subtitle={i.subtitle} url={i.thumbnailUrl} round={i.kind === "artist"} open={() => { remember(i); openItem(i, found, "Search"); }} size={176} />)}</div>}
      <More more={feed.more} hasMore={feed.hasMore} busy={feed.busy} />
    </>
  );
}

const day = (ms: number | null) => (ms === null ? undefined : new Date(ms).toLocaleDateString(undefined, { year: "numeric", month: "short", day: "numeric" }));

/** A show: its episodes from its own feed, newest first. */
export function Podcast({ feed, title, cover }: { feed: string; title: string; cover: string | null }) {
  const [episodes, again] = useLoad(() => api.podcastEpisodes(feed), [feed], `podcast ${feed}`);
  const songs = episodes && !failed(episodes) ? episodes.map((e) => e.song) : [];
  const notes = episodes && !failed(episodes) ? Object.fromEntries(episodes.flatMap((e) => { const d = day(e.publishedAt); return d ? [[e.song.id, d]] : []; })) : {};
  return (
    <>
      <header className="collection-head">
        <Cover url={cover} size={208} />
        <div>
          <span className="kind">Podcast</span>
          <h1>{title}</h1>
          {songs.length > 0 && <p className="facts">{songs[0].artist === title ? `${songs.length} episodes` : `${songs[0].artist} · ${songs.length} episodes`}</p>}
          <div className="list-actions">
            <Button icon={Play} kind="primary" disabled={!songs.length} onClick={() => void attempt(playFrom(title, songs, 0, false))}>Play latest</Button>
          </div>
        </div>
      </header>
      {episodes === undefined ? <Loading what="Reading the show's feed…" />
        : failed(episodes) ? <Failed message={episodes.failed} retry={again} />
        : songs.length === 0 ? <Empty title="No episodes"><p>This show lists no audio episodes.</p></Empty>
        : <SongList songs={songs} notes={notes} from={title} />}
    </>
  );
}

export function Artist({ id }: { id: string }) {
  const [artist, again] = useLoad(() => api.artist(id), [id], `artist ${id}`);
  if (artist === undefined) return <div className="collection-skeleton round"><span /><div><b /><i /></div></div>;
  if (failed(artist)) return <Failed message={artist.failed} retry={again} />;
  const top = artist.topSongs;
  return (
    <>
      <header className="collection-head">
        <Cover url={artist.thumbnailUrl} size={208} className="round" />
        <div>
          <span className="kind">Artist</span>
          <h1>{artist.name}</h1>
          {artist.subscribers && <p className="facts">{artist.subscribers}</p>}
          <div className="list-actions">
            <Button icon={Play} kind="primary" disabled={!top.length} onClick={() => void attempt(playFrom(artist.name, top, 0, false))}>Play</Button>
            <Button icon={Shuffle} disabled={!top.length} onClick={() => void attempt(playFrom(artist.name, top, Math.floor(Math.random() * top.length), true))}>Shuffle</Button>
            {top[0] && <Button onClick={() => void attempt(api.playArtistMix(top[0]))}>Play {artist.name} mix</Button>}
          </div>
        </div>
      </header>
      {top.length > 0 && <><Section title="Top songs" /><SongList songs={top.slice(0, 10)} numbered from={artist.name} /></>}
      {artist.shelves.map((shelf) => (
        <Shelf key={shelf.title} title={shelf.title}>
          {shelf.items.map((i) => <Card key={i.id} title={i.title} subtitle={i.subtitle} url={i.thumbnailUrl} round={i.kind === "artist"} size={168} open={i.kind === "song" ? undefined : () => openItem(i, shelf.items)} play={i.kind === "song" ? () => openItem(i, shelf.items) : undefined} />)}
        </Shelf>
      ))}
      {artist.description && <section className="about"><Section title="About" /><p>{artist.description}</p></section>}
    </>
  );
}
