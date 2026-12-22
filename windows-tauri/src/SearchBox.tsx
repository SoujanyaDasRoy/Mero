import { ArrowClockwise, MagnifyingGlass, Play } from "@phosphor-icons/react";
import { type KeyboardEvent, useEffect, useRef, useState } from "react";
import { type SearchItem, api } from "./api";
import { isLink, openPasted } from "./Library";
import { Cover, attempt } from "./parts";
import { StartPage, recentResults, remember } from "./StartPage";
import { openItem } from "./Home";
import { go, kept, playFrom, refreshLibrary, useUi } from "./state";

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
  const text = words.trim();

  // Ctrl+K and the page's own go() turn `searching` on and off; the field follows
  useEffect(() => {
    if (searching) { input.current?.focus(); input.current?.select(); }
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

  const keys = (e: KeyboardEvent) => {
    if (e.key === "Escape") { e.stopPropagation(); return finish(); }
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

  const open = searching;
  return (
    <div className="search-field" data-open={open || undefined} data-on={searching || undefined} onKeyDown={keys}
      // focus may move to the offers (Tab) without closing them
      onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) useUi.setState({ searching: false }); }}>
      <MagnifyingGlass size={17} className="mag" />
      <input ref={input} aria-label="Search songs, artists, albums" placeholder={searching ? "Search songs, artists, albums, or paste a YouTube link" : "Search songs, artists, albums"}
        value={words} onChange={(e) => setWords(e.currentTarget.value)} onFocus={() => useUi.setState({ searching: true })} spellCheck={false} autoComplete="off" />
      {!searching && <kbd className="hint-key" aria-hidden>Ctrl K</kbd>}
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
          <button className="offers-all" onClick={() => show(text)}><MagnifyingGlass size={15} /><span>See all results for <b>{text}</b></span></button>
        </div>
      )}
    </div>
  );
}
