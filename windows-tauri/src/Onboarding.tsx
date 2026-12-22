// The first run: bring the phone's library over by scanning a code, or skip it, then where to start.
// Shown once, only while there is no Mero ID on this PC. Mero never makes an ID by itself: this PC joins the phone's, or stays
// local until the person turns sync on in Settings.
import { ArrowRight, MagnifyingGlass, Playlist } from "@phosphor-icons/react";
import { listen } from "@tauri-apps/api/event";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { type ReactNode, useEffect, useState } from "react";
import { toast } from "sonner";
import { type IdStatus } from "./Account";
import { api, why } from "./api";
import tile from "./assets/mero_tile.png";
import { importPlaylist } from "./Library";
import { go, useUi } from "./state";

const DONE = "mero.onboarded";

type Step = "phone" | "start";

function Frame({ title, lead, children }: { title: string; lead: string; children: ReactNode }) {
  const still = useReducedMotion();
  return (
    <motion.div className="ob-step" initial={still ? false : { opacity: 0, y: 14 }} animate={{ opacity: 1, y: 0 }} exit={still ? undefined : { opacity: 0, y: -10 }} transition={{ duration: 0.22 }}>
      <h1>{title}</h1>
      <p className="ob-lead">{lead}</p>
      {children}
    </motion.div>
  );
}

/** The phone's QR and code; the phone approves, and this PC is in its Mero ID. */
function PhoneStep({ done, skip }: { done: () => void; skip: () => void }) {
  const [shown, setShown] = useState<Awaited<ReturnType<typeof api.idPhoneLogin>> | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    api.idPhoneLogin().then(setShown, (e) => setError(why(e)));
    const heard = listen<boolean | string>("phone-login", (e) => {
      if (e.payload === true) { toast("Logged in. Your library is coming over."); done(); }
      else setError(e.payload === false ? "The code ran out of time. Close this and try again from Settings." : String(e.payload));
    });
    return () => { void heard.then((stop) => stop()); void api.idPhoneLoginCancel(); };
  }, []);
  return (
    <Frame title="Bring your library from your phone" lead="Scan this with your phone's camera. Your likes and playlists come over, and stay the same on both.">
      {error ? <p className="ob-error" role="alert">{error}</p>
        : !shown ? <p className="hint">Getting a code…</p>
        : <div className="phone-login">
          <img src={`data:image/svg+xml;utf8,${encodeURIComponent(shown.qr)}`} alt="QR code to scan with your phone" width={200} height={200} />
          <ol>
            <li>Scan it. Mero opens on your phone and asks you to approve.</li>
            <li>Or in Mero on your phone: Settings, Mero ID, <b>Approve a login</b>, then type <b className="mono">{shown.code}</b>. Your phone shows <b className="mono">{shown.check}</b>.</li>
          </ol>
        </div>}
      <div className="ob-links"><button type="button" onClick={skip}>Not now</button></div>
    </Frame>
  );
}

export function Onboarding() {
  const [status, setStatus] = useState<IdStatus | null>(null);
  const [step, setStep] = useState<Step>("phone");
  const [shown, setShown] = useState(false);
  useEffect(() => {
    if (localStorage.getItem(DONE)) return;
    void api.idStatus().then((s) => {
      if (s.state === "never") { setStatus(s); setStep(s.allowed ? "phone" : "start"); setShown(true); } else localStorage.setItem(DONE, "1");
    }, () => undefined);
  }, []);
  const close = () => { localStorage.setItem(DONE, "1"); setShown(false); };
  if (!shown || !status) return null;
  return (
    <div className="onboarding" role="dialog" aria-modal="true" aria-label="Welcome to Mero">
      <div className="ob-drag" data-tauri-drag-region />
      <div className="ob-card">
        <img src={tile} alt="" className="ob-logo" draggable={false} />
        <AnimatePresence mode="wait">
          {step === "phone" && <PhoneStep key="phone" done={close} skip={() => setStep("start")} />}
          {step === "start" && (
            <Frame key="start" title="Where to start" lead="Your music is on YouTube Music; nothing to download.">
              <div className="ob-starts">
                <button onClick={() => { close(); useUi.setState({ searching: true }); }}><MagnifyingGlass size={20} /><span><b>Search for a song</b><i>Or paste a YouTube link</i></span></button>
                <button onClick={() => { close(); void importPlaylist(); }}><Playlist size={20} /><span><b>Bring a playlist</b><i>From Spotify or YouTube</i></span></button>
              </div>
              <button className="ob-primary" onClick={close}>Start listening<ArrowRight size={18} weight="bold" /></button>
              <div className="ob-links"><button type="button" onClick={() => { close(); go({ page: "settings", tab: "meroid" }); }}>Log in to a Mero ID later</button></div>
            </Frame>
          )}
        </AnimatePresence>
      </div>
    </div>
  );
}
