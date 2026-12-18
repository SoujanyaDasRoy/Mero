// Settings and the Equalizer. What sync carries between devices (theme, accent, name) is kept as the phone keeps it.
import { motion } from "motion/react";
import { CaretRight, FileArrowUp, FolderOpen, MusicNotesPlus, Sliders } from "@phosphor-icons/react";
import { type CSSProperties, type ReactNode, useEffect, useState } from "react";
import { toast } from "sonner";
import { api } from "./api";
import { MeroIdSection } from "./Account";
import { Button, Section, Slider, ask, attempt } from "./parts";
import { go, songs, useSettings } from "./state";

/** Each accent as the dark theme shows it, for its swatch. */
export const ACCENTS: Record<string, string> = { cherry: "#ff375f", glacier: "#7dbfcf", violet: "#c5a8ff", blue: "#a8c7fa", peach: "#ffb59d", green: "#a6d3a0", amber: "#fed703", rose: "#ffb1c8", teal: "#7fd8ca", lime: "#c6e77d", crimson: "#ffb3b0", sky: "#8cd8f0", orchid: "#edb4e8", sand: "#e2c39b" };

function Row({ title, detail, children }: { title: string; detail?: string; children: ReactNode }) {
  return <div className="setting-row"><div><b>{title}</b>{detail && <i>{detail}</i>}</div><div className="setting-control">{children}</div></div>;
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

const set = (key: Parameters<typeof api.setSetting>[0], value: string | number) => void attempt(api.setSetting(key, value));

export function Settings() {
  const s = useSettings();
  const theme = s.theme_mode ?? "Dark";
  const accent = s.accent ?? "cherry";
  return (
    <div className="settings">
      <header className="page-head"><h1>Settings</h1></header>
      <MeroIdSection />

      <Section title="Appearance" />
      <Row title="Theme"><Choice label="Theme" value={theme} options={[["System", "System"], ["Light", "Light"], ["Dark", "Dark"]]} set={(v) => set("theme_mode", v)} /></Row>
      <Row title="Accent colour" detail="Synced with your phone when you sign in">
        <div className="swatches" role="radiogroup" aria-label="Accent colour">
          {Object.entries(ACCENTS).map(([a, colour]) => <button key={a} role="radio" aria-checked={accent === a} aria-label={a} title={a[0].toUpperCase() + a.slice(1)} className="swatch" style={{ "--swatch": colour } as CSSProperties} onClick={() => set("accent", a)} />)}
        </div>
      </Row>
      <Row title="Your name" detail={s.display_name ? `Home greets you as ${s.display_name}` : "For Home's greeting"}>
        <Button onClick={() => void ask("Your name", "Name", s.display_name ?? "").then((n) => n !== null && set("display_name", n))}>{s.display_name ? "Change" : "Add"}</Button>
      </Row>

      <Section title="Playback" />
      <button className="setting-row link" onClick={() => go({ page: "equalizer" })}>
        <div><b>Equalizer</b><i>{s.eq_on === "on" ? s.eq_preset || "Custom" : "Off"}</i></div><Sliders size={20} /><CaretRight size={16} />
      </button>

      <Section title="Window" />
      <Row title="Close button" detail="Keep playing from the tray, or quit Mero">
        <Choice label="Close button" value={s.close_to_tray === "off" ? "off" : "on"} options={[["on", "Keep in tray"], ["off", "Quit"]]} set={(v) => set("close_to_tray", v)} />
      </Row>

      <Section title="Music on this PC" />
      <Row title="Add your own music" detail="MP3, M4A, FLAC, WAV, OGG and Opus files play from where they are">
        <Button icon={MusicNotesPlus} onClick={() => void attempt(api.importMusic(false).then((n) => n && toast(`Added ${songs(n)}`)))}>Files</Button>
        <Button icon={FolderOpen} onClick={() => void attempt(api.importMusic(true).then((n) => n && toast(`Added ${songs(n)}`)))}>Folder</Button>
      </Row>

      <Section title="About" />
      <p className="about-text">Mero is free software under the GPL-3.0 licence. No ads, no sign-in with Google, and nothing about what you play leaves this PC unless you turn on sync.</p>
    </div>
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
