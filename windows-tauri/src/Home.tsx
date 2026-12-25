// Home: the music made for this person first, from their own library at once; then what YouTube Music suggests.
import { ArrowRight, Play } from "@phosphor-icons/react";
import { toast } from "sonner";
import { useEffect, useState } from "react";
import { type SearchItem, type Shelf as ShelfData, type Song, api } from "./api";
import { importPlaylist } from "./Library";
import { Card, Cover, Failed, Shelf, attempt } from "./parts";
import { failed, go, kept, playFrom, playSimilar, songs as count, useLibrary, useLoad, useUi } from "./state";

const MOODS = ["Chill", "Focus", "Workout", "Party", "Romance", "Sad", "Sleep", "Commute"];

const greeting = () => {
  const h = new Date().getHours();
  return h < 5 ? "Good night" : h < 12 ? "Good morning" : h < 17 ? "Good afternoon" : "Good evening";
};

/** Opens an item from a YouTube shelf: a song plays with its shelf after it (alone, with music like it), anything else opens its page. */
export function openItem(item: SearchItem, shelf: SearchItem[], from = "Home") {
  if (item.kind === "song" && item.song) {
    const songs = shelf.flatMap((i) => (i.song ? [i.song] : []));
    if (songs.length === 1) return void attempt(playSimilar(from, songs[0]));
    return void attempt(playFrom(from, songs, songs.findIndex((s) => s.id === item.id)));
  }
  go(item.kind === "artist" ? { page: "artist", id: item.id } : { page: "collection", source: { kind: item.kind === "album" ? "album" : "youtube", id: item.id } });
}

const songCard = (list: Song[]) => (s: Song, i: number) => (
  <Card key={s.id} title={s.title} subtitle={s.artist} url={s.thumbnailUrl} play={() => void attempt(playFrom("Home", list, i))} size={168} />
);

/** A new library has nothing to show yet, so Home says where to begin: three plain ways in, each one click. */
function GettingStarted() {
  const ways: [string, string, () => void][] = [
    ["Search for a song or an artist", "Type in the box above, or press Ctrl K", () => useUi.setState({ searching: true })],
    ["Bring a playlist you already have", "From Spotify or YouTube, as a link", () => void importPlaylist()],
    ["Add music from this PC", "Files or a folder, played without the internet", () => void attempt(api.importMusic(false).then((n) => n && toast(`Added ${count(n)} from this PC`)))],
  ];
  return (
    <section className="getting-started" aria-label="Getting started">
      <h2>Begin with your own music</h2>
      {ways.map(([title, detail, run]) => (
        <button key={title} onClick={run}><span><b>{title}</b><i>{detail}</i></span><ArrowRight size={18} /></button>
      ))}
    </section>
  );
}

export function Home() {
  const version = useLibrary((l) => l.counts.join());
  const [taste, againTaste] = useLoad(() => api.taste(), [version], "taste");
  return (
    <div className="home">
      <header className="page-head"><h1>{greeting()}{taste && !failed(taste) && taste.name ? `, ${taste.name}` : ""}</h1></header>
      {taste === undefined ? <div className="hero skeleton" />
        : failed(taste) ? <Failed message={taste.failed} retry={againTaste} />
        : <>
          <section className="hero">
            <Cover mosaic={taste.mixCovers} url={taste.mixCovers[0]} size={220} />
            <div>
              <h2>Your Mix</h2>
              <p>{taste.mixArtists.length ? `${taste.mixArtists.join(", ")} and more like them. New every day.` : "Play or like a few songs and Mero makes a mix that is yours, new every day."}</p>
              <button className="button primary large" onClick={() => void attempt(api.playYourMix())} disabled={!taste.mixArtists.length}><Play size={20} weight="fill" />Play your mix</button>
            </div>
          </section>
          {taste.recent.length > 0 && (
            <section className="quick-grid" aria-label="Played lately">
              {taste.recent.slice(0, 8).map((s, i) => (
                <button key={s.id} className="quick-tile" onClick={() => void attempt(playFrom("Where you left off", taste.recent, i))}>
                  <Cover url={s.thumbnailUrl} size={56} /><span><b>{s.title}</b><i>{s.artist}</i></span><Play size={18} weight="fill" className="quick-play" />
                </button>
              ))}
            </section>
          )}
          <MadeForYou version={version} mixes={taste.mixes} />
          {taste.heavy.length > 3 && <Shelf title="On repeat">{taste.heavy.map(songCard(taste.heavy))}</Shelf>}
          <MoreLike version={version} />
          <TopPicks version={version} />
          {taste.rediscover.length > 3 && <Shelf title="Rediscover" subtitle="Songs you loved and haven't played in a while">{taste.rediscover.map(songCard(taste.rediscover))}</Shelf>}
          {!taste.recent.length && !taste.mixes.length && <GettingStarted />}
        </>}
      <section className="moods" aria-label="Moods">
        <h2>Moods</h2>
        <div>{MOODS.map((m) => <button key={m} className="chip" onClick={() => void attempt(api.playMood(`${m} songs`))}>{m}</button>)}</div>
      </section>
      <YouTubeShelves />
    </div>
  );
}

/** Daily Mixes (your favourites grouped by mood, from YouTube radios, so they arrive a moment later), then one per artist. */
function MadeForYou({ version, mixes }: { version: string; mixes: { artist: string; seed: Song }[] }) {
  const [daily] = useLoad(() => api.dailyMixes(), [version.split(",")[1]], "daily");
  const days = daily && !failed(daily) ? daily : [];
  if (!days.length && !mixes.length) return null;
  return (
    <Shelf title="Made for you" subtitle="Your favourites grouped the way you listen, new every day">
      {days.map((d) => <Card key={d.name} title={d.name} subtitle={d.artists.join(", ")} mosaic={d.covers} url={d.covers[0]} play={() => void attempt(api.playDailyMix(d.seeds))} size={168} />)}
      {mixes.map((m) => <Card key={m.artist} title={`${m.artist} Mix`} subtitle={`Starts with ${m.seed.title}`} url={m.seed.thumbnailUrl} play={() => void attempt(api.playArtistMix(m.seed))} size={168} />)}
    </Shelf>
  );
}

function MoreLike({ version }: { version: string }) {
  const [more] = useLoad(() => api.moreLike(), [version.split(",")[2]], "more");
  if (!more || failed(more) || more.songs.length < 4) return null;
  return <Shelf title={`More like ${more.seed.title}`}>{more.songs.map(songCard(more.songs))}</Shelf>;
}

function TopPicks({ version }: { version: string }) {
  const [picks] = useLoad(() => api.topPicks(), [version.split(",")[1]], "picks");
  if (!picks || failed(picks) || picks.length < 4) return null;
  return <Shelf title="Top picks for you" subtitle="New to you, close to what you play">{picks.map(songCard(picks))}</Shelf>;
}

/** YouTube Music's Home: the last one at once, then a fresh one behind it. */
function YouTubeShelves() {
  const [shelves, setShelves] = useState<ShelfData[] | string | undefined>(() => kept.get("youtube") as ShelfData[] | undefined);
  const [attemptNo, setAttempt] = useState(0);
  useEffect(() => {
    let wanted = true;
    api.youtubeHome(false).then((s) => wanted && s.length && setShelves(s), () => {});
    api.youtubeHome(true).then((s) => { kept.set("youtube", s); if (wanted) setShelves(s); }, (e) => wanted && setShelves((old) => (Array.isArray(old) ? old : String(e))));
    return () => { wanted = false; };
  }, [attemptNo]);
  if (typeof shelves === "string") return <Failed message={shelves} retry={() => setAttempt((a) => a + 1)} />;
  return (
    <>
      {shelves?.map((shelf) => (
        <Shelf key={shelf.title} title={shelf.title}>
          {shelf.items.map((item) => (
            <Card key={item.id} title={item.title} subtitle={item.subtitle} url={item.thumbnailUrl} round={item.kind === "artist"} size={168}
              open={item.kind === "song" ? undefined : () => openItem(item, shelf.items)}
              play={item.kind === "song" ? () => openItem(item, shelf.items) : undefined} />
          ))}
        </Shelf>
      ))}
    </>
  );
}
