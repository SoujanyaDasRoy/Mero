// The first run: what Mero is, then a Mero ID (a name friends can find, and a library that follows you), then where to start.
// Shown once, only while there is no Mero ID on this PC; every step can be left for later.
import { ArrowRight, Check, Copy, Eye, EyeSlash, MagnifyingGlass, Playlist } from "@phosphor-icons/react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { type FormEvent, type ReactNode, useEffect, useState } from "react";
import { type IdStatus } from "./Account";
import { api } from "./api";
import tile from "./assets/mero_tile.png";
import { importPlaylist } from "./Library";
import { attempt } from "./parts";
import { go, useUi } from "./state";

const DONE = "mero.onboarded";
/** The phone's rule, and the share site's: 3 to 20 lower-case letters, numbers, dots or underscores. */
const VALID = /^[a-z0-9._]{3,20}$/;

type Step = "welcome" | "id" | "code" | "start";

function Secret({ label, value, set, autoComplete }: { label: string; value: string; set: (v: string) => void; autoComplete: string }) {
  const [shown, setShown] = useState(false);
  return (
    <label>{label}
      <span className="secret">
        <input type={shown ? "text" : "password"} value={value} onChange={(e) => set(e.currentTarget.value)} autoComplete={autoComplete} />
        <button type="button" className="icon-button" aria-label={shown ? "Hide password" : "Show password"} onClick={() => setShown(!shown)}>{shown ? <EyeSlash size={18} /> : <Eye size={18} />}</button>
      </span>
    </label>
  );
}

function MakeId({ allowed, made, skip, haveOne }: { allowed: boolean; made: () => void; skip: () => void; haveOne: () => void }) {
  const [name, setName] = useState("");
  const [pin, setPin] = useState("");
  const [again, setAgain] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [working, setWorking] = useState(false);
  const shape = name === "" ? null : VALID.test(name);
  const ready = allowed && shape === true && pin.length >= 8 && pin === again && !working;
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setWorking(true);
    setError(null);
    try {
      await api.idTurnOn();
      await api.idSetCredentials(name, pin);
      made();
    } catch (x) { setError(typeof x === "string" ? x : "Couldn't make your Mero ID. Check your connection and try again."); }
    setWorking(false);
  };
  return (
    <form className="ob-form" onSubmit={(e) => void submit(e)}>
      <label>Username
        <span className="ob-name"><i>@</i><input value={name} onChange={(e) => setName(e.currentTarget.value.toLowerCase().replace(/\s/g, ""))} maxLength={20} spellCheck={false} autoFocus autoComplete="username" placeholder="yourname" /></span>
        <small data-bad={shape === false || undefined}>{shape === false ? "3 to 20 letters, numbers, dots or underscores." : "Friends find you by this. It has to be one nobody else has."}</small>
      </label>
      <Secret label="Password" value={pin} set={setPin} autoComplete="new-password" />
      <Secret label="Password again" value={again} set={setAgain} autoComplete="new-password" />
      <small data-bad={(again !== "" && pin !== again) || (pin !== "" && pin.length < 8) || undefined}>{again !== "" && pin !== again ? "The two passwords don't match." : "8 or more characters."}</small>
      {!allowed && <p className="ob-error">Sync is off in this test copy of Mero.</p>}
      {error && <p className="ob-error" role="alert">{error}</p>}
      <button className="ob-primary" disabled={!ready}>{working ? "Making it…" : "Make my Mero ID"}<ArrowRight size={18} weight="bold" /></button>
      <div className="ob-links">
        <button type="button" onClick={haveOne}>I already have one</button>
        <button type="button" onClick={skip}>Not now</button>
      </div>
    </form>
  );
}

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

export function Onboarding() {
  const [status, setStatus] = useState<IdStatus | null>(null);
  const [step, setStep] = useState<Step>("welcome");
  const [code, setCode] = useState<string | null>(null);
  const [shown, setShown] = useState(false);
  useEffect(() => {
    if (localStorage.getItem(DONE)) return;
    void api.idStatus().then((s) => {
      if (s.state === "never") { setStatus(s); setShown(true); } else localStorage.setItem(DONE, "1");
    }, () => undefined);
  }, []);
  const close = () => { localStorage.setItem(DONE, "1"); setShown(false); };
  const order: Step[] = ["welcome", "id", "code", "start"];
  if (!shown || !status) return null;
  return (
    <div className="onboarding" role="dialog" aria-modal="true" aria-label="Welcome to Mero">
      <div className="ob-drag" data-tauri-drag-region />
      <div className="ob-card">
        <img src={tile} alt="" className="ob-logo" draggable={false} />
        <AnimatePresence mode="wait">
          {step === "welcome" && (
            <Frame key="welcome" title="Welcome to Mero" lead="Free music with no ads. Search for anything, play it, and keep what you love.">
              <button className="ob-primary" autoFocus onClick={() => setStep("id")}>Get started<ArrowRight size={18} weight="bold" /></button>
            </Frame>
          )}
          {step === "id" && (
            <Frame key="id" title="Make your Mero ID" lead="It keeps your likes and playlists safe, the same on your phone and this PC, and lets friends find you and listen along.">
              <MakeId
                allowed={status.allowed}
                made={() => void api.idRecoveryCode().then((c) => { setCode(c); setStep(c ? "code" : "start"); }, () => setStep("start"))}
                skip={() => setStep("start")}
                haveOne={() => { close(); go({ page: "settings", tab: "meroid" }); }}
              />
            </Frame>
          )}
          {step === "code" && code && (
            <Frame key="code" title="Keep this code" lead="If you ever forget your password, this gets you back in. Anyone who has it can open your library, so keep it private.">
              <div className="ob-code"><span className="mono selectable">{code}</span><button type="button" className="icon-button" aria-label="Copy the recovery code" onClick={() => void attempt(navigator.clipboard.writeText(code), "Recovery code copied")}><Copy size={18} /></button></div>
              <button className="ob-primary" onClick={() => setStep("start")}>I've saved it<Check size={18} weight="bold" /></button>
            </Frame>
          )}
          {step === "start" && (
            <Frame key="start" title="Where to start" lead="Your music is on YouTube Music; nothing to download.">
              <div className="ob-starts">
                <button onClick={() => { close(); useUi.setState({ searching: true }); }}><MagnifyingGlass size={20} /><span><b>Search for a song</b><i>Or paste a YouTube link</i></span></button>
                <button onClick={() => { close(); void importPlaylist(); }}><Playlist size={20} /><span><b>Bring a playlist</b><i>From Spotify or YouTube</i></span></button>
              </div>
              <button className="ob-primary" onClick={close}>Start listening<ArrowRight size={18} weight="bold" /></button>
            </Frame>
          )}
        </AnimatePresence>
        <div className="ob-dots" aria-hidden>{order.map((s) => <span key={s} data-on={s === step || undefined} />)}</div>
      </div>
    </div>
  );
}
