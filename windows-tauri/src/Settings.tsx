// Settings and the Equalizer. What sync carries between devices (theme, accent, name) is kept as the phone keeps it.
import { motion } from "motion/react";
import { megabytes, useReadyUpdate } from "./UpdateBar";
import { Switch } from "radix-ui";
import { OutputMenu } from "./OutputPicker";
import { Infinity as InfinityIcon, SpeakerHigh, SpeakerHifi, HardDrives, Gauge, Waveform, Key, ClockCounterClockwise, FloppyDisk, DownloadSimple, CellTower, Moon, AppWindow, CaretRight, Code, Copy, Drop, FolderOpen, Info, LinkSimple, MusicNotes, MusicNotesPlus, Palette, ShieldCheck, Sliders, UserCircle, type Icon } from "@phosphor-icons/react";
import { type CSSProperties, type ReactNode, useEffect, useState } from "react";
import { toast } from "sonner";
import { ArrowsClockwise } from "@phosphor-icons/react";
import { api } from "./api";
import { askSpotifyKeys } from "./SpotifyImport";
import { version } from "../src-tauri/tauri.conf.json";
import { MeroIdSection } from "./Account";
import { importPlaylist } from "./Library";
import { Button, ask, attempt } from "./parts";
import { useLibrary, type SettingsTab, go, songs, swap, useSettings } from "./state";

/** Each accent as the dark theme shows it, for its swatch. */
/** The phone stores an accent as its enum name ("Peach"); the stylesheet and ACCENTS key it in lowercase. Read either, write the phone's. */
export const accentKey = (a?: string) => { const k = a?.toLowerCase(); return k && k in ACCENTS ? k : "violet"; }; // an unknown one never leaves the UI colourless
export const accentName = (key: string) => key[0].toUpperCase() + key.slice(1);

export const ACCENTS: Record<string, string> = { cherry: "#ff375f", glacier: "#7dbfcf", violet: "#c5a8ff", blue: "#a8c7fa", peach: "#ffb59d", green: "#a6d3a0", amber: "#fed703", rose: "#ffb1c8", teal: "#7fd8ca", lime: "#c6e77d", crimson: "#ffb3b0", sky: "#8cd8f0", orchid: "#edb4e8", sand: "#e2c39b" };

/** One line in a settings card: an icon, the name and what it does, and the control on the right. */
export function Row({ icon: Glyph, title, detail, children }: { icon: Icon; title: string; detail?: string; children?: ReactNode }) {
  return (
    <div className="setting-row">
      <span className="row-icon"><Glyph size={18} /></span>
      <div><b>{title}</b>{detail && <i>{detail}</i>}</div>
      {children && <div className="setting-control">{children}</div>}
    </div>
  );
}

export function Choice<T extends string>({ label, value, options, set }: { label: string; value: T; options: [T, string][]; set: (v: T) => void }) {
  return (
    <div className="segmented small" role="radiogroup" aria-label={label}>
      {options.map(([v, text]) => (
        <button key={v} role="radio" aria-checked={value === v} onClick={() => set(v)}>
          {value === v && <motion.span layoutId={`seg-${label}`} className="seg-pill" transition={{ type: "spring", stiffness: 500, damping: 38 }} />}
          <span>{text}</span>
        </button>
      ))}
    </div>
  );
}

export function Toggle({ label, on, disabled, set }: { label: string; on: boolean; disabled?: boolean; set: (on: boolean) => void }) {
  return <Switch.Root className="toggle" aria-label={label} checked={on} disabled={disabled} onCheckedChange={set}><Switch.Thumb /></Switch.Root>;
}

/** Looks for a newer Mero on GitHub, and installs it when asked. */
function UpdateRow() {
  const [state, setState] = useState<"idle" | "checking" | "installing">("idle");
  const [ready, setReady] = useReadyUpdate();
  const check = async () => {
    setState("checking");
    try { const v = await api.checkUpdate(); setReady(v); if (!v) toast("Mero is up to date"); }
    catch { toast.error("Couldn't check for updates. Check your connection."); }
    setState("idle");
  };
  const install = async () => {
    setState("installing");
    try { await api.installUpdate(); } catch { toast.error("The update didn't install. Try again."); setState("idle"); }
  };
  return (
    <Row icon={ArrowsClockwise} title="Updates" detail={ready ? `Mero ${ready.version} (${megabytes(ready.size)}) is downloaded. Mero closes, updates and opens again.` : "Mero looks for updates by itself and downloads them"}>
      {ready
        ? <Button kind="primary" onClick={() => void install()} disabled={state === "installing"}>{state === "installing" ? "Installing…" : "Install and restart"}</Button>
        : <Button onClick={() => void check()} disabled={state === "checking"}>{state === "checking" ? "Checking…" : "Check for updates"}</Button>}
    </Row>
  );
}

export const setting = (key: Parameters<typeof api.setSetting>[0], value: string | number) => void attempt(api.setSetting(key, value));

const TABS: [SettingsTab, string, Icon][] = [["look", "Appearance", Palette], ["playback", "Playback", Sliders], ["library", "Library", MusicNotes], ["meroid", "Mero ID", UserCircle], ["about", "About", Info]];
const SOURCE = "https://github.com/SoujanyaDasRoy/Mero";

export function Settings({ tab = "look" }: { tab?: SettingsTab }) {
  const s = useSettings();
  const theme = s.theme_mode ?? "Dark";
  const accent = accentKey(s.accent);
  return (
    <div className="settings">
      <header className="page-head"><h1>Settings</h1></header>
      <div className="segmented wide" role="tablist" aria-label="Settings">
        {TABS.map(([id, label, Glyph]) => (
          <button key={id} role="tab" aria-selected={tab === id} onClick={() => swap({ page: "settings", tab: id })}>
            {tab === id && <motion.span layoutId="seg-settings" className="seg-pill" transition={{ type: "spring", stiffness: 500, damping: 38 }} />}
            <Glyph size={17} weight={tab === id ? "fill" : "regular"} /><span>{label}</span>
          </button>
        ))}
      </div>

      {tab === "look" && (
        <div className="setting-list">
          <Row icon={Palette} title="Theme" detail="System follows Windows">
            <Choice label="Theme" value={theme} options={[["System", "System"], ["Light", "Light"], ["Dark", "Dark"]]} set={(v) => setting("theme_mode", v)} />
          </Row>
          <div className="setting-row stack">
            <span className="row-icon"><Drop size={18} /></span>
            <div><b>Accent colour</b><i>Synced with your phone when you sign in</i></div>
            <div className="swatches" role="radiogroup" aria-label="Accent colour">
              {Object.entries(ACCENTS).map(([a, colour]) => <button key={a} role="radio" aria-checked={accent === a} aria-label={a} title={a[0].toUpperCase() + a.slice(1)} className="swatch" style={{ "--swatch": colour } as CSSProperties} onClick={() => setting("accent", accentName(a))} />)}
            </div>
          </div>
          <Row icon={AppWindow} title="Now Playing layout" detail={{ classic: "Square cover, controls below", immersive: "The cover fills the left side", upnext: "What is coming, under the controls" }[s.player_variant ?? "classic"]}>
            <Choice label="Now Playing layout" value={s.player_variant ?? "classic"} options={[["classic", "Classic"], ["immersive", "Immersive"], ["upnext", "Up Next"]]} set={(v) => setting("player_variant", v)} />
          </Row>
          <Row icon={UserCircle} title="Your name" detail={s.display_name ? `Home greets you as ${s.display_name}` : "For Home's greeting"}>
            <Button onClick={() => void ask("Your name", "Name", s.display_name ?? "").then((n) => n !== null && setting("display_name", n))}>{s.display_name ? "Change" : "Add"}</Button>
          </Row>
        </div>
      )}

      {tab === "playback" && (
        <div className="setting-list">
          <button className="setting-row link" onClick={() => go({ page: "equalizer" })}>
            <span className="row-icon"><Sliders size={18} /></span>
            <div><b>Equalizer</b><i>{s.eq_on === "on" ? "On: presets, curve and extras" : "Off: presets, curve and extras"}</i></div>
            <CaretRight size={16} className="chev" />
          </button>
          <Row icon={Waveform} title="Streaming format" detail="For songs not already on this PC">
            <Choice label="Streaming format" value={s.stream_codec ?? "aac"} options={[["aac", "AAC"], ["opus", "Opus"]]} set={(v) => setting("stream_codec", v)} />
          </Row>
          <Row icon={DownloadSimple} title="Download format" detail="Opus files are .webm; AAC ones are .m4a">
            <Choice label="Download format" value={s.download_codec ?? "aac"} options={[["aac", "AAC"], ["opus", "Opus"]]} set={(v) => setting("download_codec", v)} />
          </Row>
          <Row icon={Gauge} title="Opus quality" detail="Lower uses less data">
            <Choice label="Opus quality" value={s.quality ?? "high"} options={[["low", "Low"], ["medium", "Medium"], ["high", "High"]]} set={(v) => setting("quality", v)} />
          </Row>
          <Row icon={SpeakerHifi} title="Play on" detail={s.output_device || "Windows default"}>
            <OutputMenu><button className="text-button">Change</button></OutputMenu>
          </Row>
          <Row icon={InfinityIcon} title="Endless play" detail="Keep adding songs when the queue runs out">
            <Toggle label="Endless play" on={s.infinite !== "off"} set={(v) => { setting("infinite", v ? "on" : "off"); if (v) setting("autopause", "off"); }} />
          </Row>
          <Row icon={Moon} title="Pause when idle" detail={s.infinite !== "off" ? "Turn endless play off to use this" : "Stops after an hour without touching the keyboard or mouse"}>
            <Toggle label="Pause when idle" on={s.infinite === "off" && s.autopause === "on"} disabled={s.infinite !== "off"} set={(v) => setting("autopause", v ? "on" : "off")} />
          </Row>
          <Row icon={SpeakerHigh} title="Pause for other sound" detail="When a video or voice note plays in another app, Mero waits and then carries on">
            <Toggle label="Pause for other sound" on={s.resumeafter === "on"} set={(v) => setting("resumeafter", v ? "on" : "off")} />
          </Row>
          <Row icon={AppWindow} title="Close button" detail="Keep playing from the tray, or quit Mero">
            <Choice label="Close button" value={s.close_to_tray === "off" ? "off" : "on"} options={[["on", "Keep in tray"], ["off", "Quit"]]} set={(v) => setting("close_to_tray", v)} />
          </Row>
        </div>
      )}

      {tab === "library" && (
        <div className="setting-list">
          <Row icon={MusicNotes} title="Add your own music" detail="MP3, M4A, FLAC, WAV, OGG and Opus files play from where they are">
            <Button icon={MusicNotesPlus} onClick={() => void attempt(api.importMusic(false).then((n) => n && toast(`Added ${songs(n)}`)))}>Files</Button>
            <Button icon={FolderOpen} onClick={() => void attempt(api.importMusic(true).then((n) => n && toast(`Added ${songs(n)}`)))}>Folder</Button>
          </Row>
          <StorageRows />
          <BackupRows />
          <SpotifyRow />
          <Row icon={LinkSimple} title="Import a playlist" detail="Paste a YouTube Music or Spotify playlist address">
            <Button onClick={() => void importPlaylist()}>Paste link</Button>
          </Row>
        </div>
      )}

      {tab === "meroid" && <MeroIdSection />}

      {tab === "about" && (
        <div className="setting-list">
          <Row icon={Info} title={`Mero ${version} for Windows`} detail="Free and ad-free, under the GPL-3.0 licence" />
          <UpdateRow />
          <Row icon={ShieldCheck} title="Privacy" detail="No sign-in with Google. Nothing about what you play leaves this PC unless you turn on sync." />
          <Row icon={Code} title="Source code" detail={SOURCE.replace("https://", "")}>
            <Button icon={Copy} onClick={() => void attempt(navigator.clipboard.writeText(SOURCE), "Link copied")}>Copy link</Button>
          </Row>
        </div>
      )}
    </div>
  );
}

const size = (bytes: number) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(1)} GB` : `${Math.round(bytes / 1e6)} MB`);

/** Downloads and the space Mero takes (the phone's storage settings). */
function StorageRows() {
  const s = useSettings();
  const kept = useLibrary((l) => l.counts[4]);
  const [now, setNow] = useState<Awaited<ReturnType<typeof api.storage>>>();
  const look = () => void api.storage().then(setNow);
  useEffect(look, [kept]);
  const folder = async () => {
    const copied = await api.chooseDownloadFolder();
    if (copied === null) return;
    toast(`Downloads will be copied there. ${copied ? `Copied ${songs(copied)}.` : ""}`);
    look();
  };
  return (
    <>
      <Row icon={HardDrives} title="Cache" detail={now ? `${size(now.cacheBytes)} of songs heard lately, up to 1 GB` : "…"}>
        <Button onClick={() => void attempt(api.clearCache().then(look), "Cache cleared")}>Clear cache</Button>
      </Row>
      <Row icon={DownloadSimple} title="Downloads" detail={now ? `${songs(kept)}, ${size(now.downloadBytes)}` : "…"}>
        <Button disabled={!kept} onClick={() => { if (confirm(`Remove all ${songs(kept)} you downloaded? They stay in your library.`)) void attempt(api.removeDownloads().then((n) => { toast(`Removed ${songs(n)}`); look(); })); }}>Remove all</Button>
      </Row>
      <Row icon={FolderOpen} title="Download folder" detail={now?.folder ? `Copies go to ${now.folder}` : "Also copy downloads into a folder of yours"}>
        {now?.folder && <Button onClick={() => void attempt(api.forgetDownloadFolder().then(look))}>Stop</Button>}
        <Button onClick={() => void attempt(folder())}>Choose</Button>
      </Row>
      <Row icon={CellTower} title="Don't download on a metered connection" detail="Playing still works">
        <Toggle label="Don't download on a metered connection" on={s.no_metered === "on"} set={(v) => setting("no_metered", v ? "on" : "off")} />
      </Row>
    </>
  );
}

/** The library as a file (Backup.kt), by hand or kept up to date in a folder. */
function BackupRows() {
  const [folder, setFolder] = useState<string | null>(null);
  const [withCode, setWithCode] = useState(false);
  const look = () => void api.backupFolder().then(setFolder);
  useEffect(look, []);
  const restore = async () => {
    if (!confirm("Restoring replaces your library here with what's in the backup. Go on?")) return;
    const back = await api.restoreBackup();
    if (!back) return;
    toast(`Restored ${songs(back.songs)} and ${back.playlists} ${back.playlists === 1 ? "playlist" : "playlists"}`);
    if (back.recovery && confirm("This backup holds a Mero ID recovery code. Log in with it now?")) await api.idLogInCode(back.recovery);
  };
  return (
    <>
      <Row icon={FloppyDisk} title="Back up" detail={withCode ? "The file can then log in as you: keep it to yourself" : "Playlists, likes, history and settings in one file"}>
        <label className="with-code"><input type="checkbox" checked={withCode} onChange={(e) => setWithCode(e.currentTarget.checked)} />Include my recovery code</label>
        <Button onClick={() => void attempt(api.saveBackup(withCode).then((saved) => { if (saved) toast("Backed up"); }))}>Save</Button>
        <Button onClick={() => void attempt(restore())}>Restore</Button>
      </Row>
      <Row icon={ClockCounterClockwise} title="Automatic backup" detail={folder ? `Kept up to date in ${folder}, hourly` : "Keep a copy in a folder of yours, such as OneDrive"}>
        {folder && <Button onClick={() => void attempt(api.forgetBackupFolder().then(look))}>Stop</Button>}
        <Button onClick={() => void attempt(api.chooseBackupFolder().then((chosen) => { if (chosen) { toast("Backed up"); look(); } }))}>Choose folder</Button>
      </Row>
    </>
  );
}

/** The person's own Spotify app, which reading a Spotify playlist needs. */
function SpotifyRow() {
  const [ready, setReady] = useState(false);
  const look = () => void api.spotifyReady().then(setReady);
  useEffect(look, []);
  return (
    <Row icon={Key} title="Spotify keys" detail={ready ? "Saved on this PC, encrypted" : "Needed to read a Spotify playlist. Only titles and artists are read"}>
      {ready
        ? <Button onClick={() => void attempt(api.spotifyForgetKeys().then(look))}>Forget</Button>
        : <Button onClick={() => askSpotifyKeys()}>Add</Button>}
    </Row>
  );
}
