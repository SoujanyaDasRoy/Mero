// Search results and artist pages: YouTube Music's catalogue, one fetch each.
import { Play, Shuffle } from "@phosphor-icons/react";
import { type ItemKind, api } from "./api";
import { openItem } from "./Home";
import { Button, Card, Cover, Empty, Failed, Loading, More, Section, Shelf, SongList, attempt } from "./parts";
import { remember } from "./StartPage";
import { failed, swap, useInfinite, useLoad } from "./state";

const KINDS: [ItemKind, string][] = [["song", "Songs"], ["album", "Albums"], ["artist", "Artists"], ["playlist", "Playlists"]];

export function Search({ query, kind = "song" }: { query: string; kind?: ItemKind }) {
  const feed = useInfinite((token) => api.searchPage(query, kind, token), [query, kind], (i) => i.id, `search ${kind} ${query}`);
  const [found, again] = [feed.items, feed.retry] as const;
  return (
    <>
      <header className="page-head"><h1>“{query}”</h1></header>
      <div className="segmented" role="tablist" aria-label="Show">
        {KINDS.map(([k, label]) => <button key={k} role="tab" aria-selected={kind === k} onClick={() => swap({ page: "search", query, kind: k })}>{label}</button>)}
      </div>
      {found === undefined ? <Loading what="Searching…" />
        : failed(found) ? <Failed message={found.failed} retry={again} />
        : found.length === 0 ? <Empty title={`Nothing found for “${query}”`}><p>Check the spelling, or try fewer words.</p></Empty>
        : kind === "song" ? <SongList songs={found.flatMap((i) => (i.song ? [i.song] : []))} opened={(s) => { const item = found.find((i) => i.id === s.id); if (item) remember(item); }} />
        : <div className="card-grid">{found.map((i) => <Card key={i.id} title={i.title} subtitle={i.subtitle} url={i.thumbnailUrl} round={i.kind === "artist"} open={() => { remember(i); openItem(i, found); }} size={176} />)}</div>}
      <More more={feed.more} hasMore={feed.hasMore} busy={feed.busy} />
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
            <Button icon={Play} kind="primary" disabled={!top.length} onClick={() => void attempt(api.play(top, 0, false))}>Play</Button>
            <Button icon={Shuffle} disabled={!top.length} onClick={() => void attempt(api.play(top, Math.floor(Math.random() * top.length), true))}>Shuffle</Button>
            {top[0] && <Button onClick={() => void attempt(api.playArtistMix(top[0]))}>Play {artist.name} mix</Button>}
          </div>
        </div>
      </header>
      {top.length > 0 && <><Section title="Top songs" /><SongList songs={top.slice(0, 10)} numbered /></>}
      {artist.shelves.map((shelf) => (
        <Shelf key={shelf.title} title={shelf.title}>
          {shelf.items.map((i) => <Card key={i.id} title={i.title} subtitle={i.subtitle} url={i.thumbnailUrl} round={i.kind === "artist"} size={168} open={i.kind === "song" ? undefined : () => openItem(i, shelf.items)} play={i.kind === "song" ? () => openItem(i, shelf.items) : undefined} />)}
        </Shelf>
      ))}
      {artist.description && <section className="about"><Section title="About" /><p>{artist.description}</p></section>}
    </>
  );
}
