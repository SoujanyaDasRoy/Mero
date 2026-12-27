import { useEffect, useState } from "react";
import { Toaster, toast } from "sonner";
import { api } from "./api";
import { Artist, Podcast, Search } from "./Browse";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { listen } from "@tauri-apps/api/event";
import { DeviceBar, useOtherDevice } from "./DeviceBar";
import { PlayerBar, TopBar, WindowButtons } from "./Frame";
import { LeftPanel, RightPanel } from "./Panels";
import { Home } from "./Home";
import { Collection, Library, isLink, openGiven, openPasted } from "./Library";
import { Backdrop, NowPlaying } from "./NowPlaying";
import { UpdateBar } from "./UpdateBar";
import { Onboarding } from "./Onboarding";
import { Guard, QuestionDialog, ScrollRoot } from "./parts";
import { Settings, accentKey } from "./Settings";
import { Equalizer } from "./Equalizer";
import { Friends } from "./Friends";
import { Popups } from "./Popups";
import { SpotifyDialogs } from "./SpotifyImport";
import { type Route, art, back, forward, reloadPage, usePlayer, useSettings, useUi } from "./state";

/** Space plays and pauses (unless typing); Ctrl+arrows skip; Ctrl+K or Ctrl+F searches; Alt+Left goes back; Escape closes what is on top. */
function useShortcuts() {
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      const at = e.target as HTMLElement;
      const typing = at.matches("input:not([type=range]):not([type=checkbox]), textarea");
      const ui = useUi.getState();
      const letter = e.key.toLowerCase(); // Caps Lock makes it a capital
      // the browser underneath has keys of its own (print, find, save, reload the window): none of them belong in an app
      if (e.key === "F5" || (e.ctrlKey && letter === "r")) { e.preventDefault(); return reloadPage(); }
      if (["F3", "F7"].includes(e.key) || (e.ctrlKey && "pgjsu".includes(letter))) return e.preventDefault();
      if (document.querySelector("dialog[open], [role=menu]")) return; // the keys are the dialog's or the menu's
      if (e.key === " " && at.matches("select, input[type=checkbox]")) return;
      const act = e.ctrlKey
        ? { arrowright: api.next, arrowleft: api.previous, k: () => useUi.setState({ searching: !ui.searching }), f: () => useUi.setState({ searching: true }) }[letter]
        : e.altKey && e.key === "ArrowLeft" ? back
        : e.altKey && e.key === "ArrowRight" ? forward
        : e.key === " " && !typing ? api.toggle
        : e.key === "Escape" && ui.nowPlaying && !ui.searching ? () => useUi.setState({ nowPlaying: false })
        : undefined;
      if (!act || (typing && e.key.startsWith("Arrow"))) return;
      e.preventDefault();
      if (!e.repeat) void act(); // held down is still one press
    };
    // right-click is Mero's own menus; the browser's (Back, Print, Save as) only makes sense in a text field
    const menu = (e: MouseEvent) => { if (!(e.target as HTMLElement).closest("input, textarea")) e.preventDefault(); };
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
    addEventListener("contextmenu", menu);
    addEventListener("paste", paste);
    addEventListener("mouseup", mouse);
    return () => { removeEventListener("keydown", key, true); removeEventListener("contextmenu", menu); removeEventListener("paste", paste); removeEventListener("mouseup", mouse); void opened.then((stop) => stop()); };
  }, []);
}

/** The theme and accent chosen in Settings (the phone's defaults until one is chosen); System follows Windows. */
function useTheme() {
  const { theme_mode: mode = "Dark", accent: stored } = useSettings();
  const accent = accentKey(stored);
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
    if (!el || el.dataset.page !== key) return; // the page on its way out is not the one to scroll, or to remember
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
  const [scroller, setScroller] = useState<HTMLElement | null>(null);
  const hasSong = usePlayer((p) => p.song !== null);
  const elsewhere = usePlayer((p) => p.elsewhere);
  useEffect(() => { if (elsewhere) toast("Your chosen speakers aren't connected. Playing through the default ones."); }, [elsewhere]);
  const dark = useSettings((s) => s.theme_mode !== "Light");
  useShortcuts();
  useTheme();
  useFloatingPanel();
  useQuiet();
  const pageKey = `${JSON.stringify({ ...route, tab: undefined, kind: undefined })}-${reload}`;
  useRememberScroll(scroller, pageKey);
  const covered = nowPlaying && hasSong;
  const elsewhereToo = useOtherDevice() !== undefined;
  return (
    <>
      <UpdateBar />
      <Ambient />
      <div className="frame" data-left={left ? "open" : "rail"} data-right={right ? "open" : "closed"} data-device={elsewhereToo || undefined}>
        {/* the top bar stays in reach over Now Playing; what is covered does not */}
        <TopBar />
        <LeftPanel inert={covered} />
        <AnimatePresence mode="wait" initial={false}>
          <motion.main
            className="page panel"
            // a tab inside a page is not another page: what is on screen stays
            key={pageKey}
            data-page={pageKey}
            inert={covered}
            ref={setScroller}
            // only a fade here: the page's own parts do the moving (app.css, "rise"), and two movements at once look unsteady
            initial={still ? false : { opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={still ? undefined : { opacity: 0, transition: { duration: 0.07 } }}
            transition={{ duration: 0.16 }}
          >
            <ScrollRoot value={scroller}><Guard><Page route={route} /></Guard></ScrollRoot>
          </motion.main>
        </AnimatePresence>
        <AnimatePresence initial={false}>{right && <RightPanel key="right" inert={covered} />}</AnimatePresence>
        <DeviceBar inert={covered} />
        <PlayerBar inert={covered} />
      </div>
      <AnimatePresence initial={false}>{covered && <Guard key="now"><NowPlaying /></Guard>}</AnimatePresence>
      <WindowButtons />
      <Popups />
      <QuestionDialog />
      <Onboarding />
      <SpotifyDialogs />
      <Toaster position="bottom-center" offset={elsewhereToo ? 182 : 126} theme={dark ? "dark" : "light"} toastOptions={{ className: "toast" }} />
    </>
  );
}
