// The Library's own dialogs: adding songs from inside a playlist (the phone's AddSongsScreen), and a smart playlist's rule.

import { Check, FolderOpen, MagnifyingGlass, MusicNotesPlus, Plus, X } from "@phosphor-icons/react";
import { type FormEvent, type ReactNode, useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { type SearchItem, type Song, api, why } from "./api";
import { Button, Cover, IconButton, attempt } from "./parts";
import { songs as count, useLibrary } from "./state";

function Modal({ label, close, className, children }: { label: string; close: () => void; className: string; children: ReactNode }) {
  const box = useRef<HTMLDialogElement>(null);
  useEffect(() => { box.current?.showModal(); }, []);
  return <dialog ref={box} onClose={close} aria-label={label} className={className}>{children}</dialog>;
}

export function AddSongs({ id, name, close }: { id: string; name: string; close: () => void }) {
  const [query, setQuery] = useState("");
  const [found, setFound] = useState<Song[] | string | null>(null);
  const [recent, setRecent] = useState<Song[]>([]);
  const [local, setLocal] = useState<Song[]>([]);
  const inside = useLibrary((l) => l.inPlaylists);
  const imported = useLibrary((l) => l.counts[5]);
  useEffect(() => { void api.songs({ kind: "recent" }).then((s) => setRecent(s.slice(0, 30))); }, []);
  useEffect(() => { void api.songs({ kind: "local" }).then(setLocal); }, [imported]);
  useEffect(() => {
    setFound(null);
    if (!query.trim()) return;
    let wanted = true;
    const soon = setTimeout(() => {
      api.search(query.trim(), "song").then(
        (items: SearchItem[]) => wanted && setFound(items.flatMap((i) => (i.song ? [i.song] : []))),
        (e) => wanted && setFound(why(e)),
      );
    }, 300);
    return () => { wanted = false; clearTimeout(soon); };
  }, [query]);

  const row = (s: Song) => {
    const added = inside[s.id]?.includes(id);
    return (
      <div className="add-row" key={s.id}>
        <Cover url={s.thumbnailUrl} size={40} />
        <span className="song-row-words"><b>{s.title}</b><i>{s.artist}</i></span>
        <IconButton
          icon={added ? Check : Plus} label={added ? `Remove ${s.title}` : `Add ${s.title}`} className={added ? "added" : ""}
          onClick={() => void attempt(added ? api.removeFromPlaylist(id, s.id) : api.addToPlaylist(id, [s]))}
        />
      </div>
    );
  };
  const section = (title: string, list: Song[]) => list.length > 0 && <section><h3>{title}</h3>{list.map(row)}</section>;
  const files = (folder: boolean) => void attempt(api.importMusic(folder).then((n) => { if (n) toast(`Added ${count(n)} to Mero`); }));

  return (
    <Modal label={`Add songs to ${name}`} close={close} className="add-songs">
      <header>
        <div><h2>Add songs</h2><i>to {name}</i></div>
        <IconButton icon={X} label="Done" onClick={close} />
      </header>
      <label className="add-search">
        <MagnifyingGlass size={18} />
        <input autoFocus value={query} onChange={(e) => setQuery(e.currentTarget.value)} placeholder="Search for a song" aria-label="Search for a song" />
      </label>
      <div className="add-list">
        {query.trim() ? (
          found === null ? <p className="hint">Searching…</p>
            : typeof found === "string" ? <p className="hint" role="alert">{found}</p>
              : found.length === 0 ? <p className="hint">Nothing matched.</p> : found.map(row)
        ) : (
          <>
            {section("Recently played", recent)}
            {section("On this PC", local)}
            <div className="list-actions">
              <Button icon={MusicNotesPlus} onClick={() => files(false)}>Add music files…</Button>
              <Button icon={FolderOpen} onClick={() => files(true)}>Add a folder…</Button>
            </div>
          </>
        )}
      </div>
    </Modal>
  );
}

const RULES = [["custom", "Songs you choose by plays and artist"], ["liked", "Liked songs"], ["recent", "Recently played"], ["most", "Most played"], ["downloads", "Downloads"]] as const;

export function SmartPlaylistForm({ close }: { close: () => void }) {
  const [rule, setRule] = useState<string>("custom");
  const [plays, setPlays] = useState(2);
  const [artist, setArtist] = useState("");
  const [name, setName] = useState("");
  const custom = rule === "custom";
  const suggested = custom ? (artist.trim() ? `More ${artist.trim()}` : "On repeat") : RULES.find((r) => r[0] === rule)![1];
  const create = (e: FormEvent) => {
    e.preventDefault();
    const called = name.trim() || suggested;
    void attempt(api.createSmartPlaylist(called, rule, custom ? plays : 0, custom ? artist : ""), `Made ${called}`);
    close();
  };
  return (
    <Modal label="New smart playlist" close={close} className="smart-form">
      <form onSubmit={create}>
        <h2>New smart playlist</h2>
        <label>Fills itself with<select value={rule} onChange={(e) => setRule(e.currentTarget.value)}>{RULES.map(([v, t]) => <option key={v} value={v}>{t}</option>)}</select></label>
        {custom && <>
          <label>Played at least<input type="number" min={0} max={999} value={plays} onChange={(e) => setPlays(Math.max(0, Math.min(999, Math.round(Number(e.currentTarget.value) || 0))))} /></label>
          <label>Artist contains<input value={artist} onChange={(e) => setArtist(e.currentTarget.value)} placeholder="Any artist" /></label>
        </>}
        <label>Name<input value={name} onChange={(e) => setName(e.currentTarget.value)} placeholder={suggested} maxLength={80} /></label>
        <footer>
          <button type="button" className="button quiet" onClick={close}>Cancel</button>
          <button type="submit" className="button primary">Create</button>
        </footer>
      </form>
    </Modal>
  );
}
