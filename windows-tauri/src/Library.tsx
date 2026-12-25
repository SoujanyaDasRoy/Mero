// The Library (what the person has kept) and the Collection page (any list of songs: an album, a playlist, Liked songs).
import { motion } from "motion/react";
import { FileArrowUp, FloppyDisk, ImageSquare, ListBullets, MagnifyingGlass, SquaresFour,
  ArrowsClockwise, BookmarkSimple, DotsThree, SignOut, UsersThree, DownloadSimple, FolderOpen, Heart, Image, LinkSimple, ListPlus, MusicNotesPlus, PencilSimple, Play, Plus, Queue, Shuffle, Sparkle, Trash,
} from "@phosphor-icons/react";
import { DropdownMenu } from "radix-ui";
import { useEffect, useState } from "react";
import { type CollectionPage, type PlaylistCard, type Song, type Source, api, why } from "./api";
import { Button, Card, Cover, Empty, Failed, IconButton, SongList, ask, attempt, newPlaylistWith } from "./parts";
import { copyPlaylistCard } from "./share-card";
import { AddSongs, SmartPlaylistForm } from "./PlaylistDialogs";
import { importSpotify, isSpotify } from "./SpotifyImport";
import { type LibraryTab, failed, forget, fromYouTube, go, playFrom, playSimilar, songs as count, swap, useLibrary, useLoad } from "./state";
import { toast } from "sonner";

const TABS: [LibraryTab, string][] = [["playlists", "Playlists"], ["all", "Songs"], ["liked", "Liked"], ["recent", "Recent"], ["most", "Most played"], ["downloads", "Downloads"], ["local", "On this PC"]];
const COUNT_OF: Partial<Record<LibraryTab, number>> = { all: 0, liked: 1, recent: 2, most: 3, downloads: 4, local: 5 };

/** Opens whatever a pasted address leads to: a YouTube song or playlist, a friend's group playlist, or a friend link. */
/** Whether pasted words are something Mero can open, rather than ordinary words to search for. */
export const isLink = (text: string) => isSpotify(text) || /^mero:\/\/|youtu\.?be|meroapp\.pages\.dev\/|\/[fgp]\/[A-Za-z0-9]{8}|\.github\.io\/(playlist|song)\//.test(text);

export async function openPasted(text: string) {
  try {
    if (isSpotify(text)) return await importSpotify(text);
    const shared = /\/p\/[A-Za-z0-9]{8}|\.github\.io\/playlist\//.test(text) ? await api.sharedPreview(text.trim()) : null;
    if (shared) {
      if (!confirm(`Add "${shared.name}", ${count(shared.count)}, to your library?`)) return;
      const waiting = toast.loading(`Adding ${shared.name}…`);
      try {
        const id = await api.sharedImport(text.trim());
        go({ page: "collection", source: { kind: "playlist", id } });
        toast(`Added ${shared.name}`);
      } finally {
        toast.dismiss(waiting);
      }
      return;
    }
    if (/\/f\/[A-Za-z0-9]{8}/.test(text)) {
      // a web page can hand Mero a link, so nobody is asked to be a friend without a yes
      if (!confirm("Send a friend request to the person who gave you this link?")) return;
      const made = await api.friendAsk(text.trim());
      return void toast(made ? "You're friends now" : "Friend request sent");
    }
    const group = /\/g\/[A-Za-z0-9]{8}/.test(text) ? await api.groupPreview(text.trim()) : null;
    if (group) {
      if (!confirm(`Join "${group.name}", a group playlist with ${count(group.count)}? Everyone in it can add and remove songs.`)) return;
      const id = await api.groupJoin(group.code);
      toast(`Joined ${group.name}`);
      return go({ page: "collection", source: { kind: "playlist", id } });
    }
    const found = await api.openLink(text);
    if (!found) return toast.error("That isn't a YouTube or YouTube Music address.");
    if (found.kind === "song") return void (await playSimilar("Shared link", found.song));
    // A pasted playlist is kept, not just looked at: a new playlist of its own, named as it is on YouTube Music.
    const waiting = toast.loading("Reading the playlist…");
    try {
      const page = await api.playlist(found.id);
      if (!page.songs.length) return void toast.error("That playlist has no songs Mero can play.");
      const id = await api.createPlaylist(page.title || "YouTube playlist", page.songs);
      go({ page: "collection", source: { kind: "playlist", id } });
      toast(`Added ${page.title || "the playlist"}`, { description: count(page.songs.length) });
    } finally {
      toast.dismiss(waiting);
    }
  } catch (e) {
    toast.error(why(e));
  }
}

/** What Windows handed over: a mero:// link, or a file double-clicked in Explorer. */
export async function openGiven(given: string) {
  if (given.startsWith("mero://")) return openPasted(given);
  try {
    const id = await api.openFile(given);
    if (id) go({ page: "collection", source: { kind: "playlist", id } });
  } catch (e) {
    toast.error(why(e));
  }
}

export async function importPlaylist() {
  const link = await ask("Import a playlist", "A YouTube Music, Spotify or Mero playlist link", "", "Open");
  if (link) await openPasted(link);
}

export function Library({ tab = "playlists" }: { tab?: LibraryTab }) {
  const counts = useLibrary((l) => l.counts);
  return (
    <>
      <header className="page-head">
        <h1>Library</h1>
        <div className="page-actions">
          <Button icon={Plus} onClick={() => void newPlaylistWith([])}>New playlist</Button>
          <MoreAdd />
        </div>
      </header>
      <div className="segmented" role="tablist" aria-label="Library">
        {TABS.map(([id, label]) => (
          <button key={id} role="tab" aria-selected={tab === id} onClick={() => swap({ page: "library", tab: id })}>
            {tab === id && <motion.span layoutId="seg-library" className="seg-pill" transition={{ type: "spring", stiffness: 500, damping: 38 }} />}
            <span>{label}</span>{COUNT_OF[id] !== undefined && counts[COUNT_OF[id]] > 0 && <small>{counts[COUNT_OF[id]]}</small>}
          </button>
        ))}
      </div>
      {tab === "playlists" ? <Playlists /> : <LibrarySongs key={tab} tab={tab} />}
    </>
  );
}

/** The ways in that are not a blank playlist. */
function MoreAdd() {
  const [smart, setSmart] = useState(false);
  return (
    <>
    {smart && <SmartPlaylistForm close={() => setSmart(false)} />}
    <DropdownMenu.Root>
      <DropdownMenu.Trigger asChild><button className="button plain"><DotsThree size={18} weight="bold" />More</button></DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content className="menu" align="end" sideOffset={6}>
          <DropdownMenu.Item className="menu-item" onSelect={() => void importPlaylist()}><LinkSimple size={16} />Import a playlist from a link</DropdownMenu.Item>
          <DropdownMenu.Item className="menu-item" onSelect={() => void attempt(api.openPlaylistFile().then((id) => { if (id) go({ page: "collection", source: { kind: "playlist", id } }); }))}><FileArrowUp size={16} />Open a playlist file…</DropdownMenu.Item>
          <DropdownMenu.Item className="menu-item" onSelect={() => setSmart(true)}><Sparkle size={16} />New smart playlist</DropdownMenu.Item>
          <DropdownMenu.Separator className="menu-line" />
          <DropdownMenu.Item className="menu-item" onSelect={() => void attempt(api.importMusic(false).then((n) => n && toast(`Added ${count(n)} from this PC`)))}><MusicNotesPlus size={16} />Add music files…</DropdownMenu.Item>
          <DropdownMenu.Item className="menu-item" onSelect={() => void attempt(api.importMusic(true).then((n) => n && toast(`Added ${count(n)} from this PC`)))}><FolderOpen size={16} />Add a folder of music…</DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
    </>
  );
}

/** The phone's orders (LibraryOverview.kt). */
const SORTS = [["recent", "Recently added"], ["name", "Name (A–Z)"], ["size", "Most songs"]] as const;

/** A choice about how the Library looks, remembered on this PC. */
function useKept<T extends string>(key: string, first: T) {
  const [value, set] = useState<T>(() => (localStorage.getItem(key) as T | null) ?? first);
  useEffect(() => { localStorage.setItem(key, value); }, [key, value]);
  return [value, set] as const;
}

function FindBox({ value, set, label }: { value: string; set: (v: string) => void; label: string }) {
  return (
    <label className="find-box">
      <MagnifyingGlass size={16} />
      <input type="search" value={value} onChange={(e) => set(e.currentTarget.value)} placeholder={label} aria-label={label} />
    </label>
  );
}

const has = (query: string, ...words: string[]) => words.join(" ").toLowerCase().includes(query.trim().toLowerCase());

function Playlists() {
  const { playlists, counts } = useLibrary();
  const [query, setQuery] = useState("");
  const [sort, setSort] = useKept<(typeof SORTS)[number][0]>("librarySort", "recent");
  const [view, setView] = useKept<"covers" | "list">("libraryView", "covers");
  const found = playlists.filter((p) => has(query, p.name));
  // the library sends them oldest first, smart playlists after the rest
  if (sort === "recent") found.sort((a, b) => Number(a.kind === "smart") - Number(b.kind === "smart") || playlists.indexOf(b) - playlists.indexOf(a));
  else if (sort === "name") found.sort((a, b) => a.name.localeCompare(b.name));
  else found.sort((a, b) => b.count - a.count);

  const about = (p: PlaylistCard) => p.kind === "smart" ? "Smart playlist" : p.group ? `Group · ${count(p.count)}` : count(p.count);
  const open = (p: PlaylistCard) => go({ page: "collection", source: { kind: p.kind, id: p.id } });
  const card = (p: PlaylistCard) => (
    <Card key={p.id} title={p.name} subtitle={about(p)} url={p.cover} mosaic={p.cover ? undefined : p.art} open={() => open(p)}
      play={p.count ? () => void attempt(api.songs({ kind: p.kind, id: p.id }).then((s) => playFrom(p.name, s))) : undefined} size={176} />
  );
  const row = (p: PlaylistCard) => (
    <button key={p.id} className="find-row" onClick={() => open(p)}>
      <Cover url={p.cover} mosaic={p.cover ? undefined : p.art} size={44} />
      <span className="song-row-words"><b>{p.name}</b><i>{about(p)}</i></span>
    </button>
  );
  const none = playlists.length === 0;
  return (
    <>
      <div className="library-tools">
        <FindBox value={query} set={setQuery} label="Find a playlist" />
        <select value={sort} onChange={(e) => setSort(e.currentTarget.value as typeof sort)} aria-label="Sort playlists">
          {SORTS.map(([v, t]) => <option key={v} value={v}>{t}</option>)}
        </select>
        <IconButton icon={view === "covers" ? ListBullets : SquaresFour} label={view === "covers" ? "Show as a list" : "Show as covers"} onClick={() => setView(view === "covers" ? "list" : "covers")} />
      </div>
      <div className={view === "covers" ? "card-grid" : "find-list"}>
        {!query.trim() && (view === "covers"
          ? <button className="liked-tile" onClick={() => go({ page: "collection", source: { kind: "liked" } })}>
              <Heart size={30} weight="fill" /><b>Liked songs</b><i>{count(counts[1])}</i>
            </button>
          : <button className="find-row" onClick={() => go({ page: "collection", source: { kind: "liked" } })}>
              <span className="cover liked-mini"><Heart size={20} weight="fill" /></span>
              <span className="song-row-words"><b>Liked songs</b><i>{count(counts[1])}</i></span>
            </button>)}
        {found.map(view === "covers" ? card : row)}
        {none && (
          <Empty icon={BookmarkSimple} title="No playlists yet">
            <p>Make one here, save an album from its page, or import a playlist from YouTube.</p>
          </Empty>
        )}
        {!none && found.length === 0 && <p className="hint">No playlist has that name.</p>}
      </div>
    </>
  );
}

const EMPTY: Record<Exclude<LibraryTab, "playlists">, [string, string]> = {
  all: ["Nothing here yet", "Songs you play, like or save show up here."],
  liked: ["No liked songs", "Press the heart on any song to keep it here."],
  recent: ["Nothing played yet", "Songs you listen to show up here."],
  most: ["Nothing played yet", "Your most played songs show up here."],
  downloads: ["No downloads", "Download songs from their menu to play them without a connection."],
  local: ["No music from this PC", "Add music files or a folder from More, above."],
};

const TAB_NAMES: Record<Exclude<LibraryTab, "playlists">, string> = { all: "Your songs", liked: "Liked songs", recent: "Recently played", most: "Most played", downloads: "Downloads", local: "On this PC" };

function LibrarySongs({ tab }: { tab: Exclude<LibraryTab, "playlists"> }) {
  const version = useLibrary((l) => l.counts.join());
  const [list, again] = useLoad(() => api.songs({ kind: tab }), [tab, version], `songs ${tab}`);
  const [query, setQuery] = useState("");
  if (list === undefined) return null; // the library on this PC: there in a blink, a note would only flash
  if (failed(list)) return <Failed message={list.failed} retry={again} />;
  if (list.length === 0) return <Empty title={EMPTY[tab][0]}><p>{EMPTY[tab][1]}</p></Empty>;
  const found = query.trim() ? list.filter((s) => has(query, s.title, s.artist, s.album)) : list;
  return (
    <>
      <div className="list-actions">
        <Button icon={Play} kind="primary" disabled={!found.length} onClick={() => void attempt(playFrom(TAB_NAMES[tab], found, 0, false))}>Play</Button>
        <Button icon={Shuffle} disabled={!found.length} onClick={() => void attempt(playFrom(TAB_NAMES[tab], found, Math.floor(Math.random() * found.length), true))}>Shuffle</Button>
        <FindBox value={query} set={setQuery} label="Find a song" />
      </div>
      {found.length === 0 && <p className="hint">Nothing here matches.</p>}
      <SongList songs={found} from={TAB_NAMES[tab]} remove={tab === "local" ? (s) => ({ label: "Remove from Mero", run: () => void attempt(api.removeLocal(s.id)) }) : undefined} />
    </>
  );
}

// --- the Collection page ---

type CollectionSource = Source | { kind: "album" | "youtube"; id: string };

const NAMES: Partial<Record<CollectionSource["kind"], string>> = { all: "Songs", liked: "Liked songs", recent: "Recently played", most: "Most played", downloads: "Downloads", local: "On this PC" };

/** What a source is, as a header: from the library at once, from YouTube after a fetch. */
async function load(source: CollectionSource, cards: PlaylistCard[]): Promise<CollectionPage & { own?: PlaylistCard; mosaic?: string[] }> {
  if (source.kind === "album") return api.album(source.id);
  if (source.kind === "youtube") return api.playlist(source.id);
  const songs = await api.songs(source as Source);
  const own = "id" in source ? cards.find((c) => c.id === source.id) : undefined;
  return { id: own?.id ?? source.kind, title: own?.name ?? NAMES[source.kind] ?? "", subtitle: own?.description ?? "", thumbnailUrl: own?.cover ?? null, songs, own, mosaic: own?.art ?? songs.slice(0, 4).map((s) => s.thumbnailUrl!).filter(Boolean) };
}

const minutes = (list: Song[]) => {
  const m = Math.round(list.reduce((t, s) => t + s.durationSec, 0) / 60);
  return m >= 60 ? `${Math.floor(m / 60)} h ${m % 60} min` : `${m} min`;
};

export function Collection({ source }: { source: CollectionSource }) {
  const { playlists, counts } = useLibrary();
  const [adding, setAdding] = useState(false);
  const remote = source.kind === "album" || source.kind === "youtube";
  // the library's own lists follow its changes; YouTube's stay as fetched
  const [page, again] = useLoad(() => load(source, playlists), [JSON.stringify(source), remote ? 0 : playlists.length + counts.join() + JSON.stringify(playlists.find((p) => "id" in source && p.id === source.id))], `page ${JSON.stringify(source)}`);
  if (page === undefined) return <div className="collection-skeleton"><span /><div><b /><i /></div></div>;
  if (failed(page)) return <Failed message={page.failed} retry={again} />;
  const own = page.own?.kind === "playlist" ? page.own : undefined;
  const list = page.songs;
  return (
    <>
      <header className="collection-head">
        <Cover url={page.thumbnailUrl} mosaic={page.thumbnailUrl ? undefined : page.mosaic} size={208} under={64} />
        <div>
          <span className="kind">{{ album: "Album", youtube: "Playlist", playlist: "Your playlist", smart: "Smart playlist" }[source.kind as string] ?? "Library"}</span>
          <h1>{page.title}</h1>
          {page.subtitle && <p className="subtitle">{page.subtitle}</p>}
          <p className="facts">{count(list.length)}{list.length > 0 && `, ${minutes(list)}`}</p>
          <div className="list-actions">
            <Button icon={Play} kind="primary" disabled={!list.length} onClick={() => void attempt(playFrom(page.title, list, 0, false))}>Play</Button>
            <Button icon={Shuffle} disabled={!list.length} onClick={() => void attempt(playFrom(page.title, list, Math.floor(Math.random() * list.length), true))}>Shuffle</Button>
            {own && <Button icon={Plus} onClick={() => setAdding(true)}>Add songs</Button>}
            {remote && <Button icon={BookmarkSimple} disabled={!list.length} onClick={() => void attempt(api.createPlaylist(page.title, list), `Saved ${page.title} to your library`)}>Save to library</Button>}
            <CollectionMenu songs={list} own={own} smart={page.own?.kind === "smart" ? page.own : undefined} title={page.title} />
          </div>
        </div>
      </header>
      {list.length === 0
        ? <Empty title="No songs here yet"><p>{own ? "Press Add songs, or use any song's menu: Add to playlist." : "Nothing to show."}</p></Empty>
        : <SongList songs={list} from={page.title} numbered={source.kind === "album"} remove={own ? (s) => ({ label: "Remove from this playlist", run: () => void attempt(api.removeFromPlaylist(own.id, s.id)) }) : undefined} />}
      {own && adding && <AddSongs id={own.id} name={own.name} close={() => setAdding(false)} />}
    </>
  );
}

function CollectionMenu({ songs, own, smart, title }: { songs: Song[]; own?: PlaylistCard; smart?: PlaylistCard; title: string }) {
  const others = useLibrary((l) => l.playlists).filter((p) => p.kind === "playlist" && p.id !== own?.id && !p.group);
  const [busy, setBusy] = useState(false);
  const downloadAll = async () => {
    if (busy) return;
    setBusy(true);
    const waiting = toast.loading(`Downloading ${count(songs.filter(fromYouTube).length)}…`);
    let done = 0, failure = "";
    for (const s of songs.filter(fromYouTube)) {
      try { await api.keep(s); done++; } catch (e) { failure = why(e); } // the rest still try
    }
    setBusy(false);
    toast.dismiss(waiting);
    if (!done && failure) toast.error(failure);
    else toast(`Downloaded ${count(done)}`);
  };
  const share = async (saying: string, done: string, copy: (link: string) => Promise<void>) => {
    const waiting = toast.loading(saying);
    await attempt(api.shareLink(title, songs.map((s) => s.id), own?.id ?? null).then(copy), done);
    toast.dismiss(waiting);
  };
  const many = songs.length > 500 ? " It holds the first 500 songs." : "";
  const copyLink = () => share("Making a link…", `Link copied. It works for 30 days.${many}`, (link) => navigator.clipboard.writeText(link));
  const copyPicture = () => share("Making the picture…", "Picture copied. Paste it into a chat.", (link) => copyPlaylistCard(title, songs.filter(fromYouTube), own?.cover, link));
  const item = (Icon: typeof Play, text: string, run: () => void, danger = false) => (
    <DropdownMenu.Item className={`menu-item ${danger ? "danger" : ""}`} onSelect={run}><Icon size={16} />{text}</DropdownMenu.Item>
  );
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger asChild><button className="icon-button" aria-label="More"><DotsThree size={22} weight="bold" /></button></DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content className="menu" align="start" sideOffset={6}>
          {item(Queue, "Add to queue", () => void attempt(api.addToQueue(songs), "Added to the queue"))}
          <DropdownMenu.Sub>
            <DropdownMenu.SubTrigger className="menu-item"><ListPlus size={16} />Add all to playlist</DropdownMenu.SubTrigger>
            <DropdownMenu.Portal>
              <DropdownMenu.SubContent className="menu">
                {item(Plus, "New playlist…", () => void newPlaylistWith(songs, own ? "" : title))}
                {others.map((p) => <DropdownMenu.Item key={p.id} className="menu-item" onSelect={() => void attempt(api.addToPlaylist(p.id, songs).then((n) => toast(`Added ${count(n)} to ${p.name}`)))}>{p.name}</DropdownMenu.Item>)}
              </DropdownMenu.SubContent>
            </DropdownMenu.Portal>
          </DropdownMenu.Sub>
          {item(DownloadSimple, busy ? "Downloading…" : "Download all", () => void downloadAll())}
          {songs.length > 0 && <>
            {item(LinkSimple, "Copy link", () => void copyLink())}
            {item(ImageSquare, "Copy as picture", () => void copyPicture())}
            {item(FloppyDisk, "Save as a file…", () => void attempt(api.savePlaylistFile(title, own?.description ?? null, songs).then((saved) => { if (saved) toast("Saved"); })))}
          </>}
          {own && <>
            <DropdownMenu.Separator className="menu-line" />
            {own.group
              ? <>
                {item(UsersThree, "Copy group link", () => void attempt(api.groupLink(own.id).then(async (l) => { if (l) await navigator.clipboard.writeText(l); }), "Group link copied"))}
                {item(ArrowsClockwise, "Get friends' changes", () => void attempt(api.groupSync(own.id).then((n) => toast(n ? `${count(n)} arrived` : "Up to date"))))}
                {item(SignOut, "Leave group", () => { if (confirm(`Leave the group? ${own.name} stays here as your own playlist.`)) void attempt(api.groupLeave(own.id), "Left the group"); })}
              </>
              : item(UsersThree, "Share as a group playlist", () => void attempt(api.groupMake(own.id).then((l) => navigator.clipboard.writeText(l)), "Group link copied. Friends who open it can add songs too."))}
            {item(PencilSimple, "Rename", () => void ask("Rename playlist", "Name", own.name).then((n) => { if (n) void attempt(api.renamePlaylist(own.id, n)); }))}
            {item(PencilSimple, "Edit description", () => void ask("Description", "Description", own.description ?? "", "Save", true).then((d) => { if (d !== null) void attempt(api.describePlaylist(own.id, d)); }))}
            {item(Image, "Choose a cover…", () => void attempt(api.chooseCover(own.id)))}
            {own.cover && item(Image, "Use the first song's cover", () => void attempt(api.clearCover(own.id)))}
            {item(Trash, "Delete playlist", () => { if (confirm(`Delete ${own.name}? Its songs stay in your library.`)) void attempt(api.deletePlaylist(own.id).then(() => { forget(own.id); go({ page: "library" }); })); }, true)}
          </>}
          {smart && item(Trash, "Delete smart playlist", () => void attempt(api.deleteSmartPlaylist(smart.id).then(() => { forget(smart.id); go({ page: "library" }); })), true)}
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
