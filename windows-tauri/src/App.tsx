import { useEffect, useState } from "react";
import { api } from "./api";
import { PlayerBar, Sidebar, TopBar, WindowButtons } from "./Frame";
import { NowPlaying, type Tab } from "./NowPlaying";
import { Guard } from "./parts";
import { QuickSearch } from "./QuickSearch";
import { type Page, usePlayer, useUi } from "./state";

/** Space plays and pauses (unless typing); Ctrl+arrows skip; Ctrl+K or Ctrl+F searches; Escape closes what is on top. */
function useShortcuts() {
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      const typing = (e.target as HTMLElement).matches("input:not([type=range]), textarea");
      const ui = useUi.getState();
      const act = e.ctrlKey
        ? { ArrowRight: api.next, ArrowLeft: api.previous, k: () => useUi.setState({ searching: !ui.searching }), f: () => useUi.setState({ searching: true }) }[e.key]
        : e.key === " " && !typing ? api.toggle
        : e.key === "Escape" && ui.nowPlaying && !document.querySelector("dialog[open]") ? () => useUi.setState({ nowPlaying: false })
        : undefined;
      if (!act || (typing && e.key.startsWith("Arrow"))) return;
      e.preventDefault();
      void act();
    };
    // Capture: Space gets here before a focused button would take it.
    addEventListener("keydown", key, true);
    return () => removeEventListener("keydown", key, true);
  }, []);
}

/** Follows Windows until Settings moves over. */
function useTheme() {
  useEffect(() => {
    const dark = matchMedia("(prefers-color-scheme: dark)");
    const apply = () => Object.assign(document.documentElement.dataset, { theme: dark.matches ? "dark" : "light", accent: "violet" });
    apply();
    dark.addEventListener("change", apply);
    return () => dark.removeEventListener("change", apply);
  }, []);
}

const TITLES: Record<Page, string> = { home: "Home", library: "Library", friends: "Friends", settings: "Settings" };

export function App() {
  const { page, nowPlaying, searching } = useUi();
  const [tab, setTab] = useState<Tab>("lyrics");
  const hasSong = usePlayer((p) => p.song !== null);
  useShortcuts();
  useTheme();
  const covered = nowPlaying && hasSong;
  return (
    <>
      <div className="frame" inert={covered || searching}>
        <TopBar />
        <Sidebar />
        <main className="page" key={page}>
          <h1>{TITLES[page]}</h1>
          <p className="unbuilt">This screen hasn't moved to the new app yet. Search for a song with Ctrl K to try the player.</p>
        </main>
        <PlayerBar showQueue={() => { setTab("queue"); useUi.setState({ nowPlaying: true }); }} />
      </div>
      {covered && <Guard><NowPlaying tab={tab} setTab={setTab} /></Guard>}
      {searching && <Guard><QuickSearch /></Guard>}
      <WindowButtons />
    </>
  );
}
