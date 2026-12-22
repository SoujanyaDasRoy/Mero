import { ArrowClockwise, MagnifyingGlass, Microphone, Play } from "@phosphor-icons/react";
import * as events from "@tauri-apps/api/event";
import { type KeyboardEvent, useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { type SearchItem, api } from "./api";
import { distance, plain } from "./Browse";
import { isLink, openPasted } from "./Library";
import { Cover, attempt } from "./parts";
import { StartPage, recentResults, remember } from "./StartPage";
import { openItem } from "./Home";
import { go, kept, playFrom, refreshLibrary, useUi } from "./state";

// what Windows' speech recognition reports, as advice (see voice.rs)
const VOICE_TROUBLE: Record<string, string> = {
  silence: "Didn't hear anything. Tap the microphone and say the song or artist.",
  mic: "Mero can't use the microphone. In Windows Settings, Privacy & security, Microphone, let desktop apps use it.",
};

/** An offer as the search engine finished it: what was typed stays quiet, what it adds is bold. */
function Completion({ typed, offer }: { typed: string; offer: string }) {
  const same = offer.toLowerCase().startsWith(typed.toLowerCase());
  return same ? <>{offer.slice(0, typed.length)}<b>{offer.slice(typed.length)}</b></> : <>{offer}</>;
}

type Entry = { kind: "words"; text: string } | { kind: "song"; item: SearchItem };

/**
 * The field in the middle of the top bar, as in Safari but plainly a search box: a magnifier, the words to say what it is for, and
 * Ctrl+K to reach it. Click anywhere on it and it is the search itself. As you type it offers what people search for and the best songs, live; Enter
 * shows every result, or opens a pasted YouTube address. Up and Down walk the offers.
 */
export function SearchBox() {
  const searching = useUi((u) => u.searching);
  const [words, setWords] = useState("");
  const [asks, setAsks] = useState<string[]>([]);
  const [songs, setSongs] = useState<SearchItem[]>([]);
  const [at, setAt] = useState(-1);
  const input = useRef<HTMLInputElement>(null);
  const [listening, setListening] = useState(false);
  const text = words.trim();

  // Ctrl+K and the page's own go() turn `searching` on and off; the field follows
  useEffect(() => {
    if (searching) { input.current?.focus(); input.current?.select(); }
    else if (document.activeElement === input.current) input.current?.blur();
  }, [searching]);

  useEffect(() => {
    setAt(-1);
    if (!text) { setAsks([]); setSongs([]); return; }
    let wanted = true;
    const quick = setTimeout(() => api.suggest(text).then((r) => wanted && setAsks(r.slice(0, 4)), () => {}), 120);
    const full = setTimeout(() => text.length > 1 && api.search(text, "song").then((r) => wanted && setSongs(r.slice(0, 4)), () => {}), 260);
    return () => { wanted = false; clearTimeout(quick); clearTimeout(full); };
  }, [text]);

  // with nothing typed, the arrows walk the recent searches
  const entries: Entry[] = text ? [...asks.map((t): Entry => ({ kind: "words", text: t })), ...songs.map((item): Entry => ({ kind: "song", item }))]
    : recentResults().map((item): Entry => ({ kind: "song", item }));
  const finish = () => { setWords(""); useUi.setState({ searching: false }); };
  const show = (what: string) => { finish(); go({ page: "search", query: what }); };
  const play = (item: SearchItem) => { finish(); remember(item); if (item.song) void attempt(playFrom("Search", [item.song], 0)); else openItem(item, [item], "Search"); };

  /** Speech recognition mishears names; if the words are a slip away from an artist, search for the artist. */
  const snap = async (said: string) => {
    try {
      const q = plain(said);
      const hit = (await api.search(said, "artist")).find((i) => i.kind === "artist" && distance(q, plain(i.title)) <= Math.floor(q.length / 4));
      return hit?.title ?? said;
    } catch { return said; }
  };

  /** Tap to speak, tap again (or stop talking) to search for what was heard. */
  const listen = async () => {
    if (listening) return void api.stopListening();
    setListening(true); setWords(""); useUi.setState({ searching: true });
    const heard = await events.listen<string>("voice-heard", (e) => setWords(e.payload));
    try {
      const said = await api.listen();
      setWords(said);
      show(await snap(said));
    } catch (e) {
      const why = String(e);
      finish();
      if (why === "privacy") toast.error("Turn on Online speech recognition in Windows to search by voice.", { action: { label: "Open settings", onClick: () => void api.openSpeechSettings() } });
      else toast.error(VOICE_TROUBLE[why] ?? why);
    } finally {
      heard(); setListening(false);
    }
  };

  const keys = (e: KeyboardEvent) => {
    if (e.key === "Escape") { e.stopPropagation(); if (listening) void api.stopListening(); return finish(); }
    if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      return setAt((a) => Math.min(entries.length - 1, Math.max(-1, a + (e.key === "ArrowDown" ? 1 : -1))));
    }
    if (e.key !== "Enter" || e.target !== input.current) return;
    const pick = entries[at];
    if (pick?.kind === "song") return play(pick.item);
    if (!text) return;
    if (pick) return show(pick.text);
    if (isLink(text)) { finish(); return void openPasted(text); }
    show(text);
  };

  const open = searching && !listening;
  return (
    <div className="search-field" data-open={open || undefined} data-on={searching || undefined} data-listening={listening || undefined} onKeyDown={keys}
      // focus may move to the offers (Tab) without closing them
      onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) useUi.setState({ searching: false }); }}>
      <MagnifyingGlass size={17} className="mag" />
      <input ref={input} aria-label="Search songs, artists, albums" placeholder={listening ? "Listening…" : searching ? "Search songs, artists, albums, or paste a YouTube link" : "Search songs, artists, albums"}
        value={words} onChange={(e) => setWords(e.currentTarget.value)} onFocus={() => useUi.setState({ searching: true })} spellCheck={false} autoComplete="off" />
      {!searching && <kbd className="hint-key" aria-hidden>Ctrl K</kbd>}
      <button className="mic" aria-label={listening ? "Stop listening" : "Search by voice"} title={listening ? "Stop listening" : "Search by voice"}
        onMouseDown={(e) => e.preventDefault()} onClick={() => void listen()}>
        <Microphone size={17} weight={listening ? "fill" : "regular"} />
      </button>
      {!searching && (
        <button className="reload" aria-label="Reload this page" title="Reload this page" onClick={() => { kept.clear(); void refreshLibrary(); useUi.setState((u) => ({ reload: u.reload + 1 })); }}>
          <ArrowClockwise size={17} />
        </button>
      )}
      {open && !text && (
        <div className="offers start" role="listbox" onMouseDown={(e) => e.preventDefault()}><StartPage at={at} hover={setAt} /></div>
      )}
      {open && text && (
        <div className="offers" role="listbox" onMouseDown={(e) => e.preventDefault()}>
          {asks.map((t, i) => (
            <button key={t} role="option" aria-selected={at === i} className="offer" onClick={() => show(t)} onMouseEnter={() => setAt(i)}>
              <MagnifyingGlass size={15} /><span><Completion typed={text} offer={t} /></span>
            </button>
          ))}
          {songs.length > 0 && <p className="offers-title">Songs</p>}
          {songs.map((s, i) => (
            <button key={s.id} role="option" aria-selected={at === asks.length + i} className="offer song" onClick={() => play(s)} onMouseEnter={() => setAt(asks.length + i)}>
              <Cover url={s.thumbnailUrl} size={36} /><span><b>{s.title}</b><i>{s.subtitle}</i></span><Play size={16} weight="fill" className="go" />
            </button>
          ))}
          <footer className="offers-foot">
            <button onClick={() => show(text)}>See all results for <b>{text}</b></button>
            <span aria-hidden>↑↓ to move · Enter to open</span>
          </footer>
        </div>
      )}
    </div>
  );
}
