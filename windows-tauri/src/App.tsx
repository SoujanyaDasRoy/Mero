import { UsersThree } from "@phosphor-icons/react";
import { useEffect, useState } from "react";
import { Toaster } from "sonner";
import { api } from "./api";
import { Artist, Search } from "./Browse";
import { PlayerBar, Sidebar, TopBar, WindowButtons } from "./Frame";
import { Home } from "./Home";
import { Collection, Library, openPasted } from "./Library";
import { NowPlaying, type Tab } from "./NowPlaying";
import { Empty, Guard, QuestionDialog, ScrollRoot } from "./parts";
import { QuickSearch } from "./QuickSearch";
import { Equalizer, Settings } from "./Settings";
import { type Route, back, usePlayer, useSettings, useUi } from "./state";

/** Space plays and pauses (unless typing); Ctrl+arrows skip; Ctrl+K or Ctrl+F searches; Alt+Left goes back; Escape closes what is on top. */
function useShortcuts() {
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      const typing = (e.target as HTMLElement).matches("input:not([type=range]):not([type=checkbox]), textarea");
      const ui = useUi.getState();
      const act = e.ctrlKey
        ? { ArrowRight: api.next, ArrowLeft: api.previous, k: () => useUi.setState({ searching: !ui.searching }), f: () => useUi.setState({ searching: true }) }[e.key]
        : e.altKey && e.key === "ArrowLeft" ? back
        : e.key === " " && !typing ? api.toggle
        : e.key === "Escape" && ui.nowPlaying && !document.querySelector("dialog[open], [role=menu]") ? () => useUi.setState({ nowPlaying: false })
        : undefined;
      if (!act || (typing && e.key.startsWith("Arrow"))) return;
      e.preventDefault();
      void act();
    };
    // a YouTube address pasted anywhere but a text field opens it
    const paste = (e: ClipboardEvent) => {
      const text = e.clipboardData?.getData("text") ?? "";
      if (!(e.target as HTMLElement).matches("input, textarea") && /youtu\.?be/.test(text)) void openPasted(text);
    };
    // the mouse's back button
    const mouse = (e: MouseEvent) => { if (e.button === 3) { e.preventDefault(); back(); } };
    addEventListener("keydown", key, true); // capture: Space gets here before a focused button would take it
    addEventListener("paste", paste);
    addEventListener("mouseup", mouse);
    return () => { removeEventListener("keydown", key, true); removeEventListener("paste", paste); removeEventListener("mouseup", mouse); };
  }, []);
}

/** The theme and accent chosen in Settings (the phone's defaults until one is chosen); System follows Windows. */
function useTheme() {
  const { theme_mode: mode = "Dark", accent = "cherry" } = useSettings();
  useEffect(() => {
    const dark = matchMedia("(prefers-color-scheme: dark)");
    const apply = () => Object.assign(document.documentElement.dataset, { theme: mode === "System" ? (dark.matches ? "dark" : "light") : mode.toLowerCase(), accent });
    apply();
    dark.addEventListener("change", apply);
    return () => dark.removeEventListener("change", apply);
  }, [mode, accent]);
}

function Page({ route }: { route: Route }) {
  switch (route.page) {
    case "home": return <Home />;
    case "library": return <Library tab={route.tab} />;
    case "collection": return <Collection source={route.source} />;
    case "artist": return <Artist id={route.id} />;
    case "search": return <Search query={route.query} kind={route.kind} />;
    case "settings": return <Settings />;
    case "equalizer": return <Equalizer />;
    case "friends": return <><header className="page-head"><h1>Friends</h1></header><Empty icon={UsersThree} title="Friends are on their way to Windows"><p>Sign in with your Mero ID to listen along with friends. This page arrives with sync.</p></Empty></>;
  }
}

export function App() {
  const { history, nowPlaying, searching } = useUi();
  const route = history.at(-1)!;
  const [tab, setTab] = useState<Tab>("lyrics");
  const [scroller, setScroller] = useState<HTMLElement | null>(null);
  const hasSong = usePlayer((p) => p.song !== null);
  const dark = useSettings((s) => s.theme_mode !== "Light");
  useShortcuts();
  useTheme();
  const covered = nowPlaying && hasSong;
  return (
    <>
      <div className="frame" inert={covered || searching}>
        <TopBar />
        <Sidebar />
        <main className="page" key={`${history.length}-${JSON.stringify(route)}`} ref={setScroller}>
          <ScrollRoot value={scroller}><Guard><Page route={route} /></Guard></ScrollRoot>
        </main>
        <PlayerBar showQueue={() => { setTab("queue"); useUi.setState({ nowPlaying: true }); }} />
      </div>
      {covered && <Guard><NowPlaying tab={tab} setTab={setTab} /></Guard>}
      {searching && <Guard><QuickSearch /></Guard>}
      <WindowButtons />
      <QuestionDialog />
      <Toaster position="bottom-center" offset={128} theme={dark ? "dark" : "light"} toastOptions={{ className: "toast" }} />
    </>
  );
}
