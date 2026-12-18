import { MagnifyingGlass } from "@phosphor-icons/react";
import { type KeyboardEvent, useEffect, useRef, useState } from "react";
import { type SearchItem, api } from "./api";
import { Failed, SongRow } from "./parts";
import { openPasted } from "./Library";
import { go, useUi } from "./state";

/** Ctrl+K over everything: songs as you type; Enter for every result (albums, artists, playlists too), or to open a pasted YouTube address. */
export function QuickSearch() {
  const [words, setWords] = useState("");
  const [found, setFound] = useState<SearchItem[] | string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const box = useRef<HTMLDivElement>(null);
  const close = () => useUi.setState({ searching: false });

  useEffect(() => {
    if (words.trim().length < 2) return setFound(null);
    let wanted = true;
    const timer = setTimeout(() => api.search(words.trim(), "song").then((r) => wanted && setFound(r), (e) => wanted && setFound(String(e))), 250);
    return () => { wanted = false; clearTimeout(timer); };
  }, [words, attempt]);

  // Up and Down walk the results and the field; Escape closes.
  const keys = (e: KeyboardEvent) => {
    if (e.key === "Escape") { e.stopPropagation(); return close(); }
    if (e.key === "Enter" && e.target instanceof HTMLInputElement && words.trim()) {
      const text = words.trim();
      close();
      return void (/youtu\.?be/.test(text) ? openPasted(text) : go({ page: "search", query: text }));
    }
    if (e.key !== "ArrowDown" && e.key !== "ArrowUp") return;
    e.preventDefault();
    const stops = [...box.current!.querySelectorAll<HTMLElement>("input, .song-row-main")];
    const at = stops.indexOf(document.activeElement as HTMLElement);
    stops[Math.min(stops.length - 1, Math.max(0, at + (e.key === "ArrowDown" ? 1 : -1)))]?.focus();
  };

  return (
    <div className="scrim" onClick={close}>
      <div className="quick-search" role="dialog" aria-modal aria-label="Search" ref={box} onClick={(e) => e.stopPropagation()} onKeyDown={keys}>
        <label><MagnifyingGlass size={20} /><input aria-label="Search songs" placeholder="Search, or paste a YouTube link" value={words} onChange={(e) => setWords(e.currentTarget.value)} spellCheck={false} autoFocus /></label>
        {typeof found === "string" ? <Failed message={found} retry={() => setAttempt((a) => a + 1)} />
          : found?.length === 0 ? <p className="note">Nothing found for “{words.trim()}”</p>
          : found && <div className="list"><p className="hint">Enter for albums, artists and playlists</p>{found.slice(0, 20).map((r) => r.song && <SongRow key={r.id} song={r.song} onPlay={() => { void api.play([r.song!]); close(); }} />)}</div>}
      </div>
    </div>
  );
}
