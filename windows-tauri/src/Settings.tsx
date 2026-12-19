// Settings and the Equalizer. What sync carries between devices (theme, accent, name) is kept as the phone keeps it.
import { motion } from "motion/react";
import { Switch } from "radix-ui";
import { OutputMenu } from "./OutputPicker";
import { Infinity as InfinityIcon, SpeakerHigh, SpeakerHifi, HardDrives, Key, ClockCounterClockwise, FloppyDisk, DownloadSimple, CellTower, Moon, AppWindow, CaretRight, Code, Copy, Drop, FileArrowUp, FolderOpen, Info, LinkSimple, MusicNotes, MusicNotesPlus, Palette, ShieldCheck, Sliders, UserCircle, type Icon } from "@phosphor-icons/react";
import { type CSSProperties, type ReactNode, useEffect, useState } from "react";
import { toast } from "sonner";
import { api } from "./api";
import { askSpotifyKeys } from "./SpotifyImport";
import { version } from "../src-tauri/tauri.conf.json";
import { MeroIdSection } from "./Account";
import { importPlaylist } from "./Library";
import { Button, Slider, ask, attempt } from "./parts";
import { useLibrary, type SettingsTab, go, songs, swap, useSettings } from "./state";

/** Each accent as the dark theme shows it, for its swatch. */
export const ACCENTS: Record<string, string> = { cherry: "#ff375f", glacier: "#7dbfcf", violet: "#c5a8ff", blue: "#a8c7fa", peach: "#ffb59d", green: "#a6d3a0", amber: "#fed703", rose: "#ffb1c8", teal: "#7fd8ca", lime: "#c6e77d", crimson: "#ffb3b0", sky: "#8cd8f0", orchid: "#edb4e8", sand: "#e2c39b" };

/** One line in a settings card: an icon, the name and what it does, and the control on the right. */
function Row({ icon: Glyph, title, detail, children }: { icon: Icon; title: string; detail?: string; children?: ReactNode }) {
  return (
    <div className="setting-row">
      <span className="row-icon"><Glyph size={18} /></span>
      <div><b>{title}</b>{detail && <i>{detail}</i>}</div>
      {children && <div className="setting-control">{children}</div>}
    </div>
  );
}

function Choice<T extends string>({ label, value, options, set }: { label: string; value: T; options: [T, string][]; set: (v: T) => void }) {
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

function Toggle({ label, on, disabled, set }: { label: string; on: boolean; disabled?: boolean; set: (on: boolean) => void }) {
  return <Switch.Root className="toggle" aria-label={label} checked={on} disabled={disabled} onCheckedChange={set}><Switch.Thumb /></Switch.Root>;
}

const set = (key: Parameters<typeof api.setSetting>[0], value: string | number) => void attempt(api.setSetting(key, value));

const TABS: [SettingsTab, string, Icon][] = [["look", "Appearance", Palette], ["playback", "Playback", Sliders], ["library", "Library", MusicNotes], ["meroid", "Mero ID", UserCircle], ["about", "About", Info]];
const SOURCE = "https://github.com/SoujanyaDasRoy/Mero";

export function Settings({ tab = "look" }: { tab?: SettingsTab }) {
  const s = useSettings();
  const theme = s.theme_mode ?? "Dark";
  const accent = s.accent ?? "cherry";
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
            <Choice label="Theme" value={theme} options={[["System", "System"], ["Light", "Light"], ["Dark", "Dark"]]} set={(v) => set("theme_mode", v)} />
          </Row>
          <div className="setting-row stack">
            <span className="row-icon"><Drop size={18} /></span>
            <div><b>Accent colour</b><i>Synced with your phone when you sign in</i></div>
            <div className="swatches" role="radiogroup" aria-label="Accent colour">
              {Object.entries(ACCENTS).map(([a, colour]) => <button key={a} role="radio" aria-checked={accent === a} aria-label={a} title={a[0].toUpperCase() + a.slice(1)} className="swatch" style={{ "--swatch": colour } as CSSProperties} onClick={() => set("accent", a)} />)}
            </div>
          </div>
          <Row icon={UserCircle} title="Your name" detail={s.display_name ? `Home greets you as ${s.display_name}` : "For Home's greeting"}>
            <Button onClick={() => void ask("Your name", "Name", s.display_name ?? "").then((n) => n !== null && set("display_name", n))}>{s.display_name ? "Change" : "Add"}</Button>
          </Row>
        </div>
      )}

      {tab === "playback" && (
        <div className="setting-list">
          <button className="setting-row link" onClick={() => go({ page: "equalizer" })}>
            <span className="row-icon"><Sliders size={18} /></span>
            <div><b>Equalizer</b><i>{s.eq_on === "on" ? s.eq_preset || "Custom" : "Off"}</i></div>
            <CaretRight size={16} className="chev" />
          </button>
          <Row icon={SpeakerHifi} title="Play on" detail={s.output_device || "Windows default"}>
            <OutputMenu><button className="text-button">Change</button></OutputMenu>
          </Row>
          <Row icon={InfinityIcon} title="Endless play" detail="Keep adding songs when the queue runs out">
            <Toggle label="Endless play" on={s.infinite !== "off"} set={(v) => { set("infinite", v ? "on" : "off"); if (v) set("autopause", "off"); }} />
          </Row>
          <Row icon={Moon} title="Pause when idle" detail={s.infinite !== "off" ? "Turn endless play off to use this" : "Stops after an hour without touching the keyboard or mouse"}>
            <Toggle label="Pause when idle" on={s.infinite === "off" && s.autopause === "on"} disabled={s.infinite !== "off"} set={(v) => set("autopause", v ? "on" : "off")} />
          </Row>
          <Row icon={SpeakerHigh} title="Pause for other sound" detail="When a video or voice note plays in another app, Mero waits and then carries on">
            <Toggle label="Pause for other sound" on={s.resumeafter === "on"} set={(v) => set("resumeafter", v ? "on" : "off")} />
          </Row>
          <Row icon={AppWindow} title="Close button" detail="Keep playing from the tray, or quit Mero">
            <Choice label="Close button" value={s.close_to_tray === "off" ? "off" : "on"} options={[["on", "Keep in tray"], ["off", "Quit"]]} set={(v) => set("close_to_tray", v)} />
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
        <Toggle label="Don't download on a metered connection" on={s.no_metered === "on"} set={(v) => set("no_metered", v ? "on" : "off")} />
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

// --- the Equalizer ---

const BANDS = ["31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"];
const PRESETS: [string, number[]][] = [
  ["Flat", [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]], ["Extended", [4, 2, 0, 0, 0, 0, 0, 1, 2, 4]], ["Bass Boost", [9, 8, 6, 3, 0, 0, 0, 1, 2, 2]],
  ["Less Bass", [-8, -7, -5, -2, 0, 0, 0, 0, 0, 0]], ["Vocal", [-3, -2, 0, 2, 5, 6, 4, 2, 0, -1]], ["Rock", [5, 4, 2, -1, -2, 0, 3, 5, 5, 4]],
  ["Electronic", [7, 6, 2, 0, -2, 1, 2, 4, 6, 6]], ["Acoustic", [2, 3, 3, 2, 1, 2, 3, 4, 3, 2]], ["Podcast", [-4, -3, -1, 2, 5, 6, 4, 1, -2, -3]],
  ["Dance", [6, 5, 2, 1, -1, 1, 3, 5, 5, 4]], ["Night", [-2, -1, 0, 2, 3, 3, 2, 0, -2, -3]],
];
const db = (v: number) => `${v > 0 ? "+" : ""}${Math.round(v * 10) / 10} dB`;

/** The phone's speeds (EqualizerScreen.kt). Pitch stays as it is. */
const SPEEDS = [0.75, 1, 1.25, 1.5, 2];

export function Equalizer() {
  const s = useSettings();
  const [on, setOn] = useState(s.eq_on === "on");
  const [gains, setGains] = useState(() => { const g = (s.eq_gains ?? "").split(",").map(Number); return g.length === 10 && g.every(Number.isFinite) ? g : Array(10).fill(0); });
  const [preamp, setPreamp] = useState(Number(s.eq_preamp ?? 0) || 0);
  const [preset, setPreset] = useState(s.eq_preset ?? "Flat");
  // heard as soon as it changes, and kept
  useEffect(() => { void attempt(api.setEq(on, gains, preamp, preset)); }, [on, gains, preamp, preset]);

  const usePreset = async (name: string, g: number[]) => {
    setGains(g);
    setPreset(name);
    setPreamp(await api.autoPreamp(g));
    setOn(true);
  };
  const band = (i: number, v: number) => { const g = [...gains]; g[i] = v; setGains(g); setPreset("Custom"); };
  const fromFile = async () => {
    try {
      const p = await api.importEqProfile();
      if (!p) return;
      setGains(p.gains.map((g) => Math.round(g * 10) / 10));
      setPreamp(Math.round(p.preamp * 10) / 10);
      setPreset(p.name || "Imported");
      setOn(true);
      toast(`Using ${p.name || "the profile"}`);
    } catch (e) {
      toast.error(String(e));
    }
  };

  return (
    <div className="equalizer">
      <header className="page-head">
        <h1>Equalizer</h1>
        <div className="page-actions">
          <Button icon={FileArrowUp} onClick={() => void fromFile()}>Import headphone profile</Button>
          <label className="switch"><input type="checkbox" role="switch" checked={on} onChange={(e) => setOn(e.currentTarget.checked)} /><span>{on ? "On" : "Off"}</span></label>
        </div>
      </header>
      <div className="speed-row">
        <b>Playback speed</b>
        <Choice label="Playback speed" value={String(s.speed ?? 1)} options={SPEEDS.map((v) => [String(v), `${v}x`])} set={(v) => void attempt(api.setSpeed(Number(v)))} />
      </div>
      <div className="chips" role="radiogroup" aria-label="Presets">
        {PRESETS.map(([name, g]) => <button key={name} className="chip" role="radio" aria-checked={preset === name} onClick={() => void usePreset(name, g)}>{name}</button>)}
        {!PRESETS.some((p) => p[0] === preset) && <span className="chip" aria-checked role="radio">{preset}</span>}
      </div>
      <div className="eq-board" data-off={on ? undefined : true}>
        <div className="eq-band preamp">
          <output>{db(preamp)}</output>
          <Slider vertical label="Preamp" value={preamp} min={-12} max={6} step={0.5} valueText={db(preamp)} onCommit={setPreamp} disabled={!on} />
          <span>Pre</span>
        </div>
        {BANDS.map((hz, i) => (
          <div className="eq-band" key={hz} style={{ "--i": i } as CSSProperties}>
            <output>{db(gains[i])}</output>
            <Slider vertical label={`${hz} Hz`} value={gains[i]} min={-12} max={12} step={0.5} valueText={db(gains[i])} onCommit={(v) => band(i, v)} disabled={!on} />
            <span>{hz}</span>
          </div>
        ))}
      </div>
      <div className="list-actions">
        <Button onClick={() => void api.autoPreamp(gains).then(setPreamp)} disabled={!on}>Set preamp for me</Button>
        <Button onClick={() => void usePreset("Flat", PRESETS[0][1])} kind="quiet">Reset</Button>
      </div>
    </div>
  );
}
