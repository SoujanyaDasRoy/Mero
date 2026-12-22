// Mero ID in Settings: bring the phone's library here, keep this PC in step, and see the devices signed in.
import { ArrowsClockwise, CaretRight, Copy, DeviceMobile, Devices as DevicesIcon, Eye, EyeSlash, Key, Password, SignOut } from "@phosphor-icons/react";
import { listen } from "@tauri-apps/api/event";
import { type FormEvent, type ReactNode, useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { api, why } from "./api";
import { Button, Section, attempt } from "./parts";
import { useLoad, failed } from "./state";
import { create } from "zustand";

export interface IdStatus { state: "never" | "on" | "off"; username: string | null; lastSynced: number; lastError: string | null; syncing: boolean; allowed: boolean }

const useId = create<IdStatus | null>(() => null);
const refresh = async () => useId.setState(await api.idStatus(), true);
void listen("sync", () => void refresh());

const ago = (ms: number) => {
  const m = Math.round((Date.now() - ms) / 60000);
  return m < 1 ? "just now" : m < 60 ? `${m} min ago` : m < 1440 ? `${Math.round(m / 60)} h ago` : new Date(ms).toLocaleDateString();
};

/** A dialog of the page's own, opened and closed by being there. */
function Dialog({ title, children, close }: { title: string; children: ReactNode; close: () => void }) {
  const box = useRef<HTMLDialogElement>(null);
  useEffect(() => { box.current?.showModal(); }, []);
  return <dialog ref={box} onClose={close} aria-labelledby="id-dialog-title" className="id-dialog"><h2 id="id-dialog-title">{title}</h2>{children}</dialog>;
}

function Form({ submit, children, confirm, busy }: { submit: () => Promise<unknown>; children: ReactNode; confirm: string; busy?: boolean }) {
  const [error, setError] = useState<string | null>(null);
  const [working, setWorking] = useState(false);
  const go = async (e: FormEvent) => {
    e.preventDefault();
    setWorking(true);
    setError(null);
    try { await submit(); } catch (err) { setError(why(err)); }
    setWorking(false);
  };
  return (
    <form onSubmit={(e) => void go(e)}>
      {children}
      {error && <p role="alert">{error}</p>}
      <footer><button type="button" className="text-button" onClick={(e) => e.currentTarget.closest("dialog")?.close()}>Cancel</button><button className="text-button primary" disabled={working || busy}>{working ? "Working…" : confirm}</button></footer>
    </form>
  );
}

/** A password field with a show/hide eye. */
function Secret({ label, value, set, autoComplete, autoFocus }: { label: string; value: string; set: (v: string) => void; autoComplete: string; autoFocus?: boolean }) {
  const [shown, setShown] = useState(false);
  return (
    <label>{label}
      <span className="secret">
        <input type={shown ? "text" : "password"} value={value} onChange={(e) => set(e.currentTarget.value)} autoComplete={autoComplete} autoFocus={autoFocus} />
        <button type="button" className="icon-button" aria-label={shown ? "Hide password" : "Show password"} onClick={() => setShown(!shown)}>{shown ? <EyeSlash size={18} /> : <Eye size={18} />}</button>
      </span>
    </label>
  );
}

function PinLogin({ close, forgot }: { close: () => void; forgot: () => void }) {
  const [user, setUser] = useState("");
  const [pin, setPin] = useState("");
  return (
    <Dialog title="Log in with username and password" close={close}>
      <Form confirm="Log in" busy={!user.trim() || pin.length < 6} submit={async () => { await api.idLogIn(user, pin); toast("Logged in. Your library is coming over."); close(); }}>
        <label>Username<input value={user} onChange={(e) => setUser(e.currentTarget.value)} autoFocus autoComplete="username" spellCheck={false} /></label>
        <Secret label="Password" value={pin} set={setPin} autoComplete="current-password" />
        <p className="hint">What you chose in Mero on your phone or another PC, under Mero ID. <button type="button" className="text-link" onClick={forgot}>Forgot password?</button></p>
      </Form>
    </Dialog>
  );
}

/** "Forgot password": still signed in somewhere, change it there; or prove it is you with the recovery code. */
function Forgot({ close }: { close: () => void }) {
  const [user, setUser] = useState("");
  const [code, setCode] = useState("");
  const [pass, setPass] = useState("");
  const [again, setAgain] = useState("");
  return (
    <Dialog title="Forgot your password?" close={close}>
      <p className="hint">Mero never stores your password, so nobody can look it up, Mero included. Two ways back in:</p>
      <ol className="hint ways">
        <li><b>A phone or PC that's still signed in:</b> open Mero ID there and choose Change username or password. No old password needed.</li>
        <li><b>Your recovery code:</b> type it below with a new password.</li>
      </ol>
      <Form confirm="Set new password and log in" busy={code.trim().length !== 24 || !user.trim() || pass.length < 8 || pass !== again} submit={async () => { await api.idResetPassword(code, user, pass); toast("New password set. You're logged in."); close(); }}>
        <label>Username<input value={user} onChange={(e) => setUser(e.currentTarget.value.toLowerCase())} spellCheck={false} maxLength={20} autoComplete="username" /></label>
        <label>Recovery code<input value={code} onChange={(e) => setCode(e.currentTarget.value)} spellCheck={false} maxLength={24} className="mono" /></label>
        <Secret label="New password" value={pass} set={setPass} autoComplete="new-password" />
        <Secret label="New password again" value={again} set={setAgain} autoComplete="new-password" />
        {again && pass !== again && <p role="alert">The two passwords don't match.</p>}
      </Form>
    </Dialog>
  );
}

function CodeLogin({ close }: { close: () => void }) {
  const [code, setCode] = useState("");
  return (
    <Dialog title="Log in with your recovery code" close={close}>
      <Form confirm="Log in" busy={code.trim().length !== 24} submit={async () => { await api.idLogInCode(code); toast("Logged in. Your library is coming over."); close(); }}>
        <label>Recovery code<input value={code} onChange={(e) => setCode(e.currentTarget.value)} autoFocus spellCheck={false} maxLength={24} className="mono" /></label>
        <p className="hint">The 24 characters Mero showed when you saved your recovery code.</p>
      </Form>
    </Dialog>
  );
}

function PhoneLogin({ close }: { close: () => void }) {
  const [shown] = useLoad(() => api.idPhoneLogin(), []);
  useEffect(() => {
    const done = listen<boolean | string>("phone-login", (e) => {
      if (e.payload === true) { toast("Logged in. Your library is coming over."); close(); }
      else toast.error(e.payload === false ? "The code ran out of time. Try again." : e.payload);
    });
    return () => { void done.then((stop) => stop()); void api.idPhoneLoginCancel(); };
  }, []);
  return (
    <Dialog title="Log in with your phone" close={close}>
      {shown === undefined ? <p className="hint">Getting a code…</p>
        : failed(shown) ? <p role="alert">{shown.failed}</p>
        : <div className="phone-login">
          <img src={`data:image/svg+xml;utf8,${encodeURIComponent(shown.qr)}`} alt="QR code to scan with your phone" width={220} height={220} />
          <ol>
            <li>Scan this with your phone's camera. Mero opens and asks you to approve.</li>
            <li>Or in Mero on your phone, go to Settings, Mero ID, <b>Approve a login</b>, and type <b className="mono">{shown.code}</b>. Your phone should show <b className="mono">{shown.check}</b>.</li>
          </ol>
        </div>}
      <footer><button type="button" className="text-button" onClick={(e) => e.currentTarget.closest("dialog")?.close()}>Cancel</button></footer>
    </Dialog>
  );
}

export function SetPin({ close, username }: { close: () => void; username: string | null }) {
  const [user, setUser] = useState(username ?? "");
  const [pin, setPin] = useState("");
  const [again, setAgain] = useState("");
  return (
    <Dialog title={username ? "Change username or password" : "Choose a username and password"} close={close}>
      <Form confirm="Save" busy={user.trim().length < 3 || pin.length < 8 || pin !== again} submit={async () => { await api.idSetCredentials(user, pin); toast("Saved. Friends can find you, and you can log in anywhere with these."); void refresh(); close(); }}>
        <label>Username<input value={user} onChange={(e) => setUser(e.currentTarget.value.toLowerCase())} autoFocus spellCheck={false} maxLength={20} autoComplete="username" /></label>
        <Secret label="Password" value={pin} set={setPin} autoComplete="new-password" />
        <Secret label="Password again" value={again} set={setAgain} autoComplete="new-password" />
        {again && pin !== again && <p role="alert">The two passwords don't match.</p>}
        <p className="hint">Your username is how friends find you: 3 to 20 letters, numbers, dots or underscores. Your password needs 8 or more characters. Mero keeps only a scrambled form of it, so if you forget it, your recovery code or a signed-in device gets you back in.</p>
      </Form>
    </Dialog>
  );
}

function Devices({ close }: { close: () => void }) {
  const [me, again] = useLoad(() => api.idDevices(), []);
  return (
    <Dialog title="Devices" close={close}>
      {me === undefined ? <p className="hint">Loading…</p>
        : failed(me) ? <p role="alert">{me.failed}</p>
        : <ul className="devices">
          {me.sessions.map((s) => (
            <li key={s.id}>
              <span><b>{s.name}{s.current && " (this PC)"}</b><i>Seen {ago(s.seen)}</i></span>
              {!s.current && <button className="text-button quiet" onClick={() => void attempt(api.idLogOutDevice(s.id).then(again), `Logged out ${s.name}`)}>Log out</button>}
            </li>
          ))}
        </ul>}
      <footer>
        {!failed(me) && me && me.sessions.length > 1 && <button className="text-button" onClick={() => void attempt(api.idLogOutOthers().then(again), "Logged out every other device")}>Log out all others</button>}
        <button type="button" className="text-button primary" onClick={(e) => e.currentTarget.closest("dialog")?.close()}>Done</button>
      </footer>
    </Dialog>
  );
}

type Open = null | "phone" | "pin" | "code" | "setpin" | "devices" | "forgot";

export function MeroIdSection() {
  const s = useId();
  const [open, setOpen] = useState<Open>(null);
  const [code, setCode] = useState<string | null>(null);
  useEffect(() => { void refresh(); }, []);
  if (!s) return null;
  const close = () => { setOpen(null); void refresh(); };
  const status = !s.allowed ? "Sync is off in this test copy of Mero."
    : s.syncing ? "Syncing…"
    : s.state === "off" ? "Sync is off. Your library stays on this PC only."
    : s.state === "never" ? "Not set up yet."
    : s.lastError ? s.lastError
    : s.lastSynced ? `Synced ${ago(s.lastSynced)}` : "Not synced yet";
  return (
    <>
      <p className="id-note">Likes, playlists, history and your theme, the same on your phone and this PC.</p>
      <div className="id-hero">
        <span className="avatar xl">{(s.username ?? "M")[0].toUpperCase()}</span>
        <div className="id-who">
          <b>{s.state === "on" ? (s.username ? `@${s.username}` : "Your Mero ID") : "Mero ID"}</b>
          <span className="id-status" data-state={s.syncing ? "busy" : s.lastError || s.state !== "on" ? "off" : "ok"}><span className="dot" />{status}</span>
        </div>
        {s.state === "on" && <Button icon={ArrowsClockwise} onClick={() => void attempt(api.idSyncNow(), "Synced")} disabled={s.syncing || !s.allowed}>Sync now</Button>}
        {s.state !== "on" && <Button kind="primary" onClick={() => void attempt(api.idTurnOn(), s.state === "off" ? "Sync is on" : "Your Mero ID is made")} disabled={!s.allowed}>{s.state === "off" ? "Turn on sync" : "Make a new Mero ID"}</Button>}
      </div>

      <Section title={s.state === "on" ? "Log in as a different Mero ID" : "Bring your library over"} />
      <div className="setting-list">
        <button className="setting-row link" onClick={() => setOpen("phone")} disabled={!s.allowed}><span className="row-icon"><DeviceMobile size={18} /></span><div><b>With your phone</b><i>Approve this PC from Mero on your phone</i></div><CaretRight size={16} className="chev" /></button>
        <button className="setting-row link" onClick={() => setOpen("pin")} disabled={!s.allowed}><span className="row-icon"><Password size={18} /></span><div><b>Username and password</b><i>The ones you chose in Mero</i></div><CaretRight size={16} className="chev" /></button>
        <button className="setting-row link" onClick={() => setOpen("code")} disabled={!s.allowed}><span className="row-icon"><Key size={18} /></span><div><b>Recovery code</b><i>If you forgot your password</i></div><CaretRight size={16} className="chev" /></button>
      </div>
      <p className="id-note">Your libraries are put together, so nothing on this PC is lost.</p>

      {s.state === "on" && (<>
        <Section title="Your account" />
        <div className="setting-list">
          <button className="setting-row link" onClick={() => setOpen("setpin")}><span className="row-icon"><Password size={18} /></span><div><b>{s.username ? "Change username or password" : "Choose a username and password"}</b><i>{s.username ? `You are @${s.username}` : "So friends can find you, and you can log in anywhere without your phone"}</i></div><CaretRight size={16} className="chev" /></button>
          <button className="setting-row link" onClick={() => setOpen("devices")}><span className="row-icon"><DevicesIcon size={18} /></span><div><b>Devices</b><i>Where this Mero ID is signed in</i></div><CaretRight size={16} className="chev" /></button>
          <button className="setting-row link" onClick={() => (code ? setCode(null) : void api.idRecoveryCode().then(setCode))}><span className="row-icon"><Key size={18} /></span>
            <div><b>Recovery code</b><i>{code ? "Anyone with it can open your library, so keep it private." : "Show it, to get back in if you forget your password."}</i></div>
            <span className="chev id-reveal">{code ? "Hide" : "Show"}</span>
          </button>
          {code && (
            <div className="id-code">
              <span className="mono selectable">{code}</span>
              <Button icon={Copy} onClick={() => void attempt(navigator.clipboard.writeText(code), "Recovery code copied")}>Copy</Button>
            </div>
          )}
        </div>
        <Section title="Sync" />
        <div className="setting-list">
          <button className="setting-row link danger" onClick={() => { if (confirm("Turn off sync? This deletes the synced copy of your library and signs out every device. Your library on this PC stays.")) void attempt(api.idTurnOff().then(refresh), "Sync is off"); }}>
            <span className="row-icon"><SignOut size={18} /></span><div><b>Turn off sync</b><i>Deletes the synced copy and signs out every device. Your library here stays.</i></div>
          </button>
        </div>
      </>)}
      {open === "phone" && <PhoneLogin close={close} />}
      {open === "pin" && <PinLogin close={close} forgot={() => setOpen("forgot")} />}
      {open === "forgot" && <Forgot close={close} />}
      {open === "code" && <CodeLogin close={close} />}
      {open === "setpin" && <SetPin close={close} username={s.username} />}
      {open === "devices" && <Devices close={close} />}
    </>
  );
}
