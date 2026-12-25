import { ArrowClockwise, LinkSimple, MagnifyingGlass } from "@phosphor-icons/react";
import { type KeyboardEvent, useEffect, useRef, useState } from "react";
import { type SearchItem, api } from "./api";
import { isLink, openPasted } from "./Library";
import { Cover, attempt } from "./parts";
import { forgetRecents, recentResults, remember } from "./recents";
import { openItem } from "./Home";
import { go, playSimilar, reloadPage, useUi } from "./state";

/** An offer as the search engine finished it: what was typed stays quiet, what it adds is bold. */
function Completion({ typed, offer }: { typed: string; offer: string }) {
  const same = offer.toLowerCase().startsWith(typed.toLowerCase());
  return same ? <>{offer.slice(0, typed.length)}<b>{offer.slice(typed.length)}</b></> : <>{offer}</>;
}

type Entry = { kind: "words"; text: string } | { kind: "song"; item: SearchItem };

/**
 * The field in the middle of the top bar, as in Safari but plainly a search box: a magnifier, the words to say what it is for, and
 * Ctrl+K to reach it. Click anywhere on it and it is the search itself. Under it is one plain list: what was opened lately, or as you
 * type, those words, what people search for and the best songs. Enter shows every result, or opens a pasted address. Up and Down walk the list.
 */
export function SearchBox() {
  const searching = useUi((u) => u.searching);
  const [words, setWords] = useState("");
  const [asks, setAsks] = useState<string[]>([]);
  const [songs, setSongs] = useState<SearchItem[]>([]);
  const [at, setAt] = useState(-1);
  const [recents, setRecents] = useState<SearchItem[]>([]);
  const input = useRef<HTMLInputElement>(null);
  const text = words.trim();
  const link = isLink(text);

  // Ctrl+K and the page's own go() turn `searching` on and off; the field follows
  useEffect(() => {
    setAt(-1);
    if (searching) { setRecents(recentResults()); input.current?.focus(); input.current?.select(); }
    else if (document.activeElement === input.current) input.current?.blur();
  }, [searching]);

  // a press anywhere outside the field closes the offers, whatever it lands on (a blur alone misses clicks on parts that do not take focus)
  useEffect(() => {
    if (!searching) return;
    const away = (e: PointerEvent) => { if (!(e.target as Element).closest?.(".search-field")) useUi.setState({ searching: false }); };
    document.addEventListener("pointerdown", away, true);
    return () => document.removeEventListener("pointerdown", away, true);
  }, [searching]);

  useEffect(() => {
    setAt(-1);
    if (!text || link) { setAsks([]); setSongs([]); return; }
    let wanted = true;
    const quick = setTimeout(() => api.suggest(text).then((r) => wanted && setAsks(r.filter((a) => a.toLowerCase() !== text.toLowerCase()).slice(0, 3)), () => {}), 120);
    const full = setTimeout(() => text.length > 1 && api.search(text, "song").then((r) => wanted && setSongs(r.slice(0, 4)), () => wanted && setSongs([])), 260);
    return () => { wanted = false; clearTimeout(quick); clearTimeout(full); };
  }, [text, link]);

  const entries: Entry[] = text ? [...[text, ...asks].map((t): Entry => ({ kind: "words", text: t })), ...songs.map((item): Entry => ({ kind: "song", item }))]
    : recents.map((item): Entry => ({ kind: "song", item }));
  const finish = () => { setWords(""); useUi.setState({ searching: false }); };
  const show = (what: string) => { finish(); if (isLink(what)) void openPasted(what); else go({ page: "search", query: what }); };
  const play = (item: SearchItem) => { finish(); remember(item); if (item.song) void attempt(playSimilar("Search", item.song)); else openItem(item, [item], "Search"); };

  const keys = (e: KeyboardEvent) => {
    if (e.key === "Escape") { e.stopPropagation(); return finish(); }
    if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      return setAt((a) => Math.min(entries.length - 1, Math.max(-1, a + (e.key === "ArrowDown" ? 1 : -1))));
    }
    if (e.key !== "Enter" || e.target !== input.current) return;
    const pick = entries[at];
    if (pick?.kind === "song") play(pick.item);
    else if (text) show(pick?.text ?? text);
  };

  return (
    <div className="search-field" data-open={searching || undefined} data-on={searching || undefined} onKeyDown={keys}
      // focus may move to the offers (Tab) without closing them
      onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) useUi.setState({ searching: false }); }}>
      <MagnifyingGlass size={17} className="mag" />
      <input ref={input} aria-label="Search songs, artists, albums" placeholder={searching ? "Search songs, artists, albums, or paste a YouTube link" : "Search songs, artists, albums"}
        value={words} onChange={(e) => setWords(e.currentTarget.value)} onFocus={() => useUi.setState({ searching: true })} spellCheck={false} autoComplete="off" />
      {!searching && <kbd className="hint-key" aria-hidden>Ctrl K</kbd>}
      {!searching && (
        <button className="reload" aria-label="Reload this page" title="Reload this page" onClick={reloadPage}>
          <ArrowClockwise size={17} />
        </button>
      )}
      {searching && entries.length > 0 && (
        <div className="offers" role="listbox" aria-label={text ? "Suggestions" : "Recent"} onMouseDown={(e) => e.preventDefault()}>
          {!text && <div className="offers-head"><span>Recent</span><button onClick={() => { forgetRecents(); setRecents([]); }}>Clear</button></div>}
          {entries.map((e, i) => {
            const row = { role: "option", "aria-selected": at === i, onMouseEnter: () => setAt(i) };
            return e.kind === "song"
              ? <button key={e.item.id} {...row} className="offer song" onClick={() => play(e.item)}>
                  <Cover url={e.item.thumbnailUrl} size={32} className={e.item.kind === "artist" ? "round" : ""} /><b>{e.item.title}</b><i>{e.item.subtitle}</i>
                </button>
              : <button key={`w${i}`} {...row} className="offer" onClick={() => show(e.text)}>
                  {link ? <LinkSimple size={16} /> : <MagnifyingGlass size={16} />}<span>{link ? "Open this link" : i === 0 ? e.text : <Completion typed={text} offer={e.text} />}</span>
                </button>;
          })}
        </div>
      )}
    </div>
  );
}
