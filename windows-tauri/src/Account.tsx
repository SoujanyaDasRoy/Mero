// Mero ID in Settings: bring the phone's library here, keep this PC in step, and see the devices signed in.
import { ArrowsClockwise, DeviceMobile, Key, Password, SignOut, UserCircle } from "@phosphor-icons/react";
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

function PinLogin({ close }: { close: () => void }) {
  const [user, setUser] = useState("");
  const [pin, setPin] = useState("");
  return (
    <Dialog title="Log in with username and PIN" close={close}>
      <Form confirm="Log in" busy={!user.trim() || pin.length < 6} submit={async () => { await api.idLogIn(user, pin); toast("Logged in. Your library is coming over."); close(); }}>
        <label>Username<input value={user} onChange={(e) => setUser(e.currentTarget.value)} autoFocus autoComplete="username" spellCheck={false} /></label>
        <label>PIN or password<input type="password" value={pin} onChange={(e) => setPin(e.currentTarget.value)} autoComplete="current-password" /></label>
        <p className="hint">What you chose in Mero on your phone, under Settings, Mero ID.</p>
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

function SetPin({ close, username }: { close: () => void; username: string | null }) {
  const [user, setUser] = useState(username ?? "");
  const [pin, setPin] = useState("");
  return (
    <Dialog title={username ? "Change username or PIN" : "Choose a username and PIN"} close={close}>
      <Form confirm="Save" busy={user.trim().length < 3 || pin.length < 6} submit={async () => { await api.idSetCredentials(user, pin); toast("Saved. Use them to log in on another device."); void refresh(); close(); }}>
        <label>Username<input value={user} onChange={(e) => setUser(e.currentTarget.value.toLowerCase())} autoFocus spellCheck={false} maxLength={20} /></label>
        <label>PIN or password<input type="password" value={pin} onChange={(e) => setPin(e.currentTarget.value)} autoComplete="new-password" /></label>
        <p className="hint">3 to 20 letters, numbers, dots or underscores; a PIN of 6 or more characters. Mero can't reset a forgotten PIN, but your recovery code always works.</p>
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

type Open = null | "phone" | "pin" | "code" | "setpin" | "devices";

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
      <Section title="Mero ID" subtitle="Likes, playlists, history and your theme, the same on your phone and this PC" />
      <div className="id-card">
        <UserCircle size={40} weight="duotone" />
        <div><b>{s.state === "on" ? (s.username ?? "Your Mero ID") : "Mero ID"}</b><i>{status}</i></div>
        {s.state === "on" && <Button icon={ArrowsClockwise} onClick={() => void attempt(api.idSyncNow(), "Synced")} disabled={s.syncing || !s.allowed}>Sync now</Button>}
        {s.state === "off" && <Button kind="primary" onClick={() => void attempt(api.idTurnOn(), "Sync is on")} disabled={!s.allowed}>Turn on sync</Button>}
      </div>
      <div className="id-ways">
        <p>Use Mero on your phone? Log in here with the same Mero ID and everything comes over. Nothing on this PC is lost: the two libraries are put together.</p>
        <div className="id-buttons">
          <Button icon={DeviceMobile} kind="primary" onClick={() => setOpen("phone")} disabled={!s.allowed}>Log in with your phone</Button>
          <Button icon={Password} onClick={() => setOpen("pin")} disabled={!s.allowed}>Username and PIN</Button>
          <Button icon={Key} onClick={() => setOpen("code")} disabled={!s.allowed}>Recovery code</Button>
        </div>
      </div>
      {s.state === "on" && (
        <div className="id-more">
          <button className="setting-row link" onClick={() => setOpen("setpin")}><div><b>{s.username ? "Change username or PIN" : "Choose a username and PIN"}</b><i>To log in on another device without your phone</i></div></button>
          <button className="setting-row link" onClick={() => setOpen("devices")}><div><b>Devices</b><i>Where this Mero ID is signed in</i></div></button>
          <button className="setting-row link" onClick={() => void api.idRecoveryCode().then(setCode)}>
            <div><b>Recovery code</b><i>{code ? <span className="mono selectable">{code}</span> : "Show it. Anyone with it can open your library, so keep it private."}</i></div>
          </button>
          <button className="setting-row link danger" onClick={() => { if (confirm("Turn off sync? This deletes the synced copy of your library and signs out every device. Your library on this PC stays.")) void attempt(api.idTurnOff().then(refresh), "Sync is off"); }}>
            <div><b><SignOut size={16} /> Turn off sync</b><i>Deletes the synced copy. Your library here stays.</i></div>
          </button>
        </div>
      )}
      {open === "phone" && <PhoneLogin close={close} />}
      {open === "pin" && <PinLogin close={close} />}
      {open === "code" && <CodeLogin close={close} />}
      {open === "setpin" && <SetPin close={close} username={s.username} />}
      {open === "devices" && <Devices close={close} />}
    </>
  );
}
