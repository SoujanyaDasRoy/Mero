import { useEffect, useState } from "react";
import { Toaster, toast } from "sonner";
import { api } from "./api";
import { Artist, Podcast, Search } from "./Browse";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { listen } from "@tauri-apps/api/event";
import { PlayerBar, TopBar, WindowButtons } from "./Frame";
import { LeftPanel, RightPanel } from "./Panels";
import { Home } from "./Home";
import { Collection, Library, isLink, openGiven, openPasted } from "./Library";
import { Backdrop, NowPlaying, type Tab } from "./NowPlaying";
import { Onboarding } from "./Onboarding";
import { Guard, QuestionDialog, ScrollRoot } from "./parts";
import { Settings } from "./Settings";
import { Equalizer } from "./Equalizer";
import { Friends } from "./Friends";
import { Popups } from "./Popups";
import { SpotifyDialogs } from "./SpotifyImport";
import { type Route, art, back, forward, usePlayer, useSettings, useUi } from "./state";

/** Space plays and pauses (unless typing); Ctrl+arrows skip; Ctrl+K or Ctrl+F searches; Alt+Left goes back; Escape closes what is on top. */
function useShortcuts() {
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      const typing = (e.target as HTMLElement).matches("input:not([type=range]):not([type=checkbox]), textarea");
      const ui = useUi.getState();
      const act = e.ctrlKey
        ? { ArrowRight: api.next, ArrowLeft: api.previous, k: () => useUi.setState({ searching: !ui.searching }), f: () => useUi.setState({ searching: true }) }[e.key]
        : e.altKey && e.key === "ArrowLeft" ? back
        : e.altKey && e.key === "ArrowRight" ? forward
        : e.key === " " && !typing ? api.toggle
        : e.key === "Escape" && ui.nowPlaying && !document.querySelector("dialog[open], [role=menu]") ? () => useUi.setState({ nowPlaying: false })
        : undefined;
      if (!act || (typing && e.key.startsWith("Arrow"))) return;
      e.preventDefault();
      void act();
    };
    // a link pasted anywhere but a text field opens it
    const paste = (e: ClipboardEvent) => {
      const text = e.clipboardData?.getData("text") ?? "";
      if (!(e.target as HTMLElement).matches("input, textarea") && isLink(text)) void openPasted(text);
    };
    // the mouse's back button
    const mouse = (e: MouseEvent) => { if (e.button === 3) { e.preventDefault(); back(); } else if (e.button === 4) { e.preventDefault(); forward(); } };
    // a mero:// link, from the share site's "Open in Mero": now, or the one Mero was started with
    const opened = listen<string>("open-link", (e) => void openGiven(e.payload));
    void api.launchLink().then((link) => { if (link) void openGiven(link); });
    addEventListener("keydown", key, true); // capture: Space gets here before a focused button would take it
    addEventListener("paste", paste);
    addEventListener("mouseup", mouse);
    return () => { removeEventListener("keydown", key, true); removeEventListener("paste", paste); removeEventListener("mouseup", mouse); void opened.then((stop) => stop()); };
  }, []);
}

/** The theme and accent chosen in Settings (the phone's defaults until one is chosen); System follows Windows. */
function useTheme() {
  const { theme_mode: mode = "Dark", accent = "violet" } = useSettings();
  useEffect(() => {
    const dark = matchMedia("(prefers-color-scheme: dark)");
    const apply = () => Object.assign(document.documentElement.dataset, { theme: mode === "System" ? (dark.matches ? "dark" : "light") : mode.toLowerCase(), accent });
    apply();
    dark.addEventListener("change", apply);
    return () => dark.removeEventListener("change", apply);
  }, [mode, accent]);
}

/**
 * Below 1200 px the Now panel floats over the page, so it starts folded there instead of covering what was asked for, and comes
 * back to what the person chose when the window widens. Opening it by hand in a narrow window still works.
 */
/** Where each page was scrolled to, so coming back to a search (or any page) puts you where you left it. */
const scrolled = new Map<string, number>();
function useRememberScroll(el: HTMLElement | null, key: string) {
  useEffect(() => {
    if (!el) return;
    const want = scrolled.get(key) ?? 0;
    let tries = 0;
    // the page may still be filling in, so try for a moment until it is tall enough
    const restore = () => { el.scrollTop = want; if (want && Math.abs(el.scrollTop - want) > 2 && tries++ < 90) requestAnimationFrame(restore); };
    if (want) requestAnimationFrame(restore);
    const save = () => scrolled.set(key, el.scrollTop);
    el.addEventListener("scroll", save, { passive: true });
    return () => el.removeEventListener("scroll", save);
  }, [el, key]);
}

/** Nobody is looking (the window is hidden, or a game has the screen): the page stops animating, see the "quiet" rules in app.css. */
/** Mero downloads a newer version by itself; this only says it is ready, and installs when the person says so. */
function useUpdateNotice() {
  useEffect(() => {
    const say = (v: string) => toast(`Mero ${v} is ready`, {
      duration: 20000,
      description: "Mero closes, updates and opens again.",
      action: { label: "Install", onClick: () => void api.installUpdate().catch(() => toast.error("The update didn't install. Try again in Settings, About.")) },
    });
    const heard = listen<string>("update-ready", (e) => say(e.payload));
    void api.pendingUpdate().then((v) => { if (v) say(v); }, () => {});
    return () => { void heard.then((off) => off()); };
  }, []);
}

function useQuiet() {
  useEffect(() => {
    let away = false;
    const apply = () => document.documentElement.toggleAttribute("data-quiet", away || document.visibilityState === "hidden");
    const told = listen<boolean>("quiet", (e) => { away = e.payload; apply(); });
    document.addEventListener("visibilitychange", apply);
    return () => { void told.then((off) => off()); document.removeEventListener("visibilitychange", apply); };
  }, []);
}

function useFloatingPanel() {
  useEffect(() => {
    const narrow = matchMedia("(width < 1200px)");
    const apply = () => useUi.setState({ right: narrow.matches ? false : localStorage.getItem("panel_right") !== "false" });
    apply();
    narrow.addEventListener("change", apply);
    return () => narrow.removeEventListener("change", apply);
  }, []);
}

function Page({ route }: { route: Route }) {
  switch (route.page) {
    case "home": return <Home />;
    case "library": return <Library tab={route.tab} />;
    case "collection": return <Collection source={route.source} />;
    case "artist": return <Artist id={route.id} />;
    case "podcast": return <Podcast feed={route.feed} title={route.title} cover={route.cover} />;
    case "search": return <Search key={route.kind} query={route.query} kind={route.kind} />;
    case "settings": return <Settings tab={route.tab} />;
    case "equalizer": return <Equalizer />;
    case "friends": return <Friends />;
  }
}

/** The colours of the song playing, blurred behind the whole window; a veil over them keeps the panels readable. */
function Ambient() {
  const thumb = usePlayer((p) => p.song?.thumbnailUrl);
  return <div className="ambient" aria-hidden><Backdrop url={art(thumb, 120)} /></div>;
}

export function App() {
  const { history, nowPlaying, left, right, reload } = useUi();
  const still = useReducedMotion();
  const route = history.at(-1)!;
  const [tab, setTab] = useState<Tab>("lyrics");
  const [scroller, setScroller] = useState<HTMLElement | null>(null);
  const hasSong = usePlayer((p) => p.song !== null);
  const elsewhere = usePlayer((p) => p.elsewhere);
  useEffect(() => { if (elsewhere) toast("Your chosen speakers aren't connected. Playing through the default ones."); }, [elsewhere]);
  const dark = useSettings((s) => s.theme_mode !== "Light");
  useShortcuts();
  useTheme();
  useFloatingPanel();
  useQuiet();
  useUpdateNotice();
  const pageKey = `${JSON.stringify({ ...route, tab: undefined, kind: undefined })}-${reload}`;
  useRememberScroll(scroller, pageKey);
  const covered = nowPlaying && hasSong;
  return (
    <>
      <Ambient />
      <div className="frame" data-left={left ? "open" : "rail"} data-right={right ? "open" : "closed"} inert={covered}>
        <TopBar />
        <LeftPanel />
        <AnimatePresence mode="wait" initial={false}>
          <motion.main
            className="page panel"
            // a tab inside a page is not another page: what is on screen stays
            key={pageKey}
            ref={setScroller}
            initial={still ? false : { opacity: 0, y: 10, filter: "blur(4px)" }}
            animate={{ opacity: 1, y: 0, filter: "blur(0px)" }}
            exit={still ? undefined : { opacity: 0, transition: { duration: 0.08 } }}
            transition={{ duration: 0.28, ease: [0.22, 1, 0.36, 1] }}
          >
            <ScrollRoot value={scroller}><Guard><Page route={route} /></Guard></ScrollRoot>
          </motion.main>
        </AnimatePresence>
        {right && !covered && <RightPanel />}
        <PlayerBar showQueue={() => { setTab("queue"); useUi.setState({ nowPlaying: true }); }} />
      </div>
      {covered && <Guard><NowPlaying tab={tab} setTab={setTab} /></Guard>}
      <WindowButtons />
      <Popups />
      <QuestionDialog />
      <Onboarding />
      <SpotifyDialogs />
      <Toaster position="bottom-center" offset={126} theme={dark ? "dark" : "light"} toastOptions={{ className: "toast" }} />
    </>
  );
}
