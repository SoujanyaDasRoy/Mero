// The two side panels of the three-panel window (after NotebookLM's sources | work | studio): the left one is where to go and
// what is yours (pages, playlists, you); the right one is what is happening (the song, what comes next, friends playing now).
// Each folds to a narrow rail.
import {
  ArrowSquareOut, Books, Check, DownloadSimple, Headphones, Heart, House, Link, MagnifyingGlass, MusicNotes, Play, Plus, UsersThree, type Icon,
} from "@phosphor-icons/react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { useState } from "react";
import { type Song, api, songLink } from "./api";
import { listenAlong, live, useFriends, useWaiting } from "./Friends";
import { goToArtist, AddButton, Cover, IconButton, LikeButton, Marquee, SongMenuButton, attempt, keepSong, newPlaylistWith } from "./parts";
import { type Route, art, fromYouTube, go, playFrom, songLine, songs as count, useLibrary, usePlayer, useQueue, useUi } from "./state";

type Page = "home" | "library" | "friends" | "settings";
const PAGES: [Page, string, Icon][] = [["home", "Home", House], ["library", "Library", Books], ["friends", "Friends", UsersThree]];

export const toggleLeft = () => useUi.setState((u) => { localStorage.setItem("panel_left", String(!u.left)); return { left: !u.left }; });
export const toggleRight = () => useUi.setState((u) => { localStorage.setItem("panel_right", String(!u.right)); return { right: !u.right }; });

function NavRow({ page, label, icon: Glyph }: { page: Page; label: string; icon: Icon }) {
  // the latest sidebar page or Settings in the trail: a playlist opened from Library still lights Library, Settings lights nothing
  const active = useUi((u) => u.history.findLast((r) => r.page === "settings" || PAGES.some(([p]) => p === r.page))?.page === page);
  const waiting = useWaiting();
  const playing = useFriends((s) => (s.overview ? s.overview.friends.filter((f) => live(s.overview!, f)).map((f) => f.name).join(", ") : ""));
  const still = useReducedMotion();
  return (
    <button className="nav-row" aria-current={active ? "page" : undefined} title={label} onClick={() => go({ page } as Route)}>
      {active && <motion.span className="nav-pill" layoutId={still ? undefined : "nav-pill"} transition={{ type: "spring", stiffness: 500, damping: 38 }} />}
      <span className="nav-icon"><Glyph size={22} weight={active ? "fill" : "regular"} /></span>
      <span className="nav-label">{label}</span>
      {page === "friends" && waiting > 0 && <span className="badge" aria-label={`${waiting} waiting`}>{waiting}</span>}
      {page === "friends" && waiting === 0 && playing && <span className="nav-live" title={`Playing now: ${playing}`} aria-label={`Playing now: ${playing}`} />}
    </button>
  );
}

/** Your playlists: Liked songs first, then yours, then smart ones; a filter once there are many. */
function Playlists() {
  const { playlists, counts } = useLibrary();
  const [filter, setFilter] = useState("");
  const open = useUi((u) => { const r = u.history.at(-1)!; return r.page === "collection" && "id" in r.source ? r.source.id : r.page === "collection" ? r.source.kind : null; });
  const shown = playlists.filter((p) => p.name.toLowerCase().includes(filter.trim().toLowerCase()));
  const play = (source: Parameters<typeof api.songs>[0], name: string) => void attempt(api.songs(source).then(async (s) => { if (s.length) await playFrom(name, s); }));
  return (
    <section className="playlists" aria-label="Playlists">
      <header>
        <span>Your music</span>
        <IconButton icon={Plus} label="New playlist" size={16} onClick={() => void newPlaylistWith([])} />
      </header>
      {playlists.length > 6 && (
        <label className="filter"><MagnifyingGlass size={14} /><input placeholder="Find a playlist" value={filter} onChange={(e) => setFilter(e.currentTarget.value)} aria-label="Find a playlist" /></label>
      )}
      <div className="playlist-list">
        <button className="playlist-row" aria-current={open === "liked" ? "page" : undefined} title="Liked songs" onClick={() => go({ page: "collection", source: { kind: "liked" } })}>
          <span className="playlist-art liked"><Heart size={18} weight="fill" /></span>
          <span className="playlist-words"><b>Liked songs</b><i>{count(counts[1])}</i></span>
          <span className="playlist-play" role="button" aria-label="Play Liked songs" onClick={(e) => { e.stopPropagation(); play({ kind: "liked" }, "Liked songs"); }}><Play size={14} weight="fill" /></span>
        </button>
        {shown.map((p) => (
          <button key={p.id} className="playlist-row" aria-current={open === p.id ? "page" : undefined} title={p.name} onClick={() => go({ page: "collection", source: { kind: p.kind, id: p.id } })}>
            <span className="playlist-art"><Cover url={p.cover ?? p.art[0]} mosaic={p.cover ? undefined : p.art} size={40} /></span>
            <span className="playlist-words"><b>{p.name}</b><i>{p.kind === "smart" ? "Smart playlist" : p.group ? `Group · ${count(p.count)}` : count(p.count)}</i></span>
            {p.count > 0 && <span className="playlist-play" role="button" aria-label={`Play ${p.name}`} onClick={(e) => { e.stopPropagation(); play({ kind: p.kind, id: p.id }, p.name); }}><Play size={14} weight="fill" /></span>}
          </button>
        ))}
        {playlists.length === 0 && <p className="playlist-empty">Make a playlist, or save an album from its page.</p>}
      </div>
    </section>
  );
}

/** You, at the bottom: your username once you have one. Settings is in the top bar. */
function You() {
  const me = useFriends((s) => s.overview?.me);
  const signedIn = useFriends((s) => s.signedIn);
  const name = me?.username ? `@${me.username}` : signedIn ? "Choose a username" : "Set up your Mero ID";
  return (
    <footer className="you">
      <button className="you-chip" onClick={() => go({ page: "settings", tab: "meroid" })} title="Mero ID and settings">
        <span className="avatar">{(me?.username || me?.name || "M")[0].toUpperCase()}</span>
        <span className="you-words"><b>{name}</b><i>{me?.username ? "Mero ID" : signedIn ? "So friends can find you" : "Sync, friends and listening along"}</i></span>
      </button>
    </footer>
  );
}

export function LeftPanel({ inert }: { inert: boolean }) {
  return (
    <nav className="panel left-panel" aria-label="Main" inert={inert}>
      <div className="nav">{PAGES.map(([page, label, icon]) => <NavRow key={page} page={page} label={label} icon={icon} />)}</div>
      <Playlists />
      <You />
    </nav>
  );
}

/** The song now, glowing in its own colours; what comes next; friends playing right now. */
/** Download (or remove the download of) the song, ticked once it is kept. */
function KeepButton({ song }: { song: Song }) {
  const kept = useLibrary((l) => l.kept.has(song.id));
  return <IconButton icon={kept ? Check : DownloadSimple} label={kept ? "Downloaded. Remove the download" : "Download"} on={kept} size={20} onClick={() => void (kept ? attempt(api.letGo(song.id), "Download removed") : keepSong(song))} />;
}

export function RightPanel({ inert }: { inert: boolean }) {
  const song = usePlayer((p) => p.song);
  const status = usePlayer((p) => p.status);
  const { songs, index } = useQueue();
  const { overview, signedIn } = useFriends();
  const still = useReducedMotion();
  const next = index === null ? [] : songs.slice(index + 1, index + 7);
  const friends = overview ? overview.friends.filter((f) => live(overview, f)) : [];
  const following = overview?.following?.state === "on" ? overview.following : null;
  return (
    // it fades while the column widens or narrows (the frame's own transition); the contents keep their width, so they are clipped, not squashed
    <motion.aside className="panel right-panel" aria-label="Now" inert={inert} initial={still ? false : { opacity: 0 }} animate={{ opacity: 1 }} exit={still ? undefined : { opacity: 0, transition: { duration: 0.14 } }} transition={{ duration: 0.28, delay: still ? 0 : 0.06 }}>
      <header className="panel-head"><b>Now playing</b>{status === "playing" && <span className="live-dot" aria-hidden />}</header>
      <div className="right-scroll">
        <AnimatePresence mode="wait" initial={false}>
          {song ? (
            <motion.section
              key={song.id}
              className="now-card"
              initial={still ? false : { opacity: 0, y: 8 }}
              animate={{ opacity: 1, y: 0 }}
              exit={still ? undefined : { opacity: 0, transition: { duration: 0.1 } }}
              transition={{ duration: 0.3, ease: [0.22, 1, 0.36, 1] }}
            >
              <button className="now-art" onClick={() => useUi.setState({ nowPlaying: true })} aria-label="Open Now Playing">
                <span className="glow" style={{ backgroundImage: song.thumbnailUrl ? `url("${art(song.thumbnailUrl, 120)}")` : undefined }} aria-hidden />
                <Cover url={song.thumbnailUrl} size={260} under={120} />
                {status === "playing" && <span className="eq-bars" aria-hidden><i /><i /><i /></span>}
              </button>
              <div className="now-words">
                <div><Marquee text={song.title} className="now-card-title" /><button className="artist-link" title={`Go to ${song.artist}`} disabled={!song.artist || !fromYouTube(song)} onClick={() => void goToArtist(song.artist)}><Marquee text={songLine(song)} className="now-card-artist" /></button></div>
              </div>
              <div className="now-actions">
                <LikeButton song={song} />
                <AddButton song={song} />
                {!song.id.startsWith("local-") && <KeepButton song={song} />}
                {fromYouTube(song) && <IconButton icon={Link} label="Copy link" size={20} onClick={() => void attempt(navigator.clipboard.writeText(songLink(song.id)), "Link copied")} />}
                <SongMenuButton song={song} />
              </div>
              {following && <p className="along"><Headphones size={14} weight="fill" /> Listening along with {following.name}</p>}
            </motion.section>
          ) : (
            <section className="now-empty">
              <MusicNotes size={28} />
              <b>Nothing playing</b>
              <button className="button primary" onClick={() => void attempt(api.playYourMix())}><Play size={16} weight="fill" />Play your mix</button>
            </section>
          )}
        </AnimatePresence>

        {friends.length > 0 && (
          <section className="side-section">
            <header><span>Friends listening</span><button className="text-link small" onClick={() => go({ page: "friends" })}>Friends</button></header>
            {friends.map((f) => (
              <div key={f.id} className="friend-live">
                <Cover url={f.presence!.thumb} size={44} />
                <span className="friend-words"><i>{f.name}</i><b>{f.presence!.title}</b><i>{f.presence!.artist}</i></span>
                {overview?.following?.id === f.id
                  ? <span className="pill">{following ? "Together" : "Asked"}</span>
                  : <IconButton icon={Headphones} label={`Listen along with ${f.name}`} size={20} onClick={() => void listenAlong(f)} />}
              </div>
            ))}
          </section>
        )}

        {next.length > 0 && (
          <section className="side-section">
            <header><span>Up next{songs.length - (index ?? 0) - 1 > 6 ? ` · ${songs.length - (index ?? 0) - 1}` : ""}</span><button className="text-link small" onClick={() => useUi.setState({ nowPlaying: true, nowTab: "queue" })}>All <ArrowSquareOut size={12} /></button></header>
            {next.map((s, i) => (
              <button key={`${s.id}-${i}`} className="mini-row" onClick={() => void api.jumpTo(index! + 1 + i)} title={`Play ${s.title}`}>
                <Cover url={s.thumbnailUrl} size={36} /><span><b>{s.title}</b><i>{s.artist}</i></span>
              </button>
            ))}
          </section>
        )}

        {!signedIn && <button className="side-invite" onClick={() => go({ page: "friends" })}><UsersThree size={20} /><span>Listen together with friends. Set up takes a minute.</span></button>}
      </div>
    </motion.aside>
  );
}
