import { FastForward, FileArrowUp, Scales, Waveform } from "@phosphor-icons/react";
import { useCallback, useEffect, useState } from "react";
import { toast } from "sonner";
import { type EqBand, type EqProfile, api } from "./api";
import { EqCurve } from "./EqCurve";
import { Button, Slider, attempt } from "./parts";
import { Choice, Row, Toggle, setting } from "./Settings";
import { useSettings } from "./state";

const FREQUENCIES = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
const PRESETS: [string, number[]][] = [
  ["Flat", [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]], ["Extended", [4, 2, 0, 0, 0, 0, 0, 1, 2, 4]], ["Bass Boost", [9, 8, 6, 3, 0, 0, 0, 1, 2, 2]],
  ["Less Bass", [-8, -7, -5, -2, 0, 0, 0, 0, 0, 0]], ["Vocal", [-3, -2, 0, 2, 5, 6, 4, 2, 0, -1]], ["Rock", [5, 4, 2, -1, -2, 0, 3, 5, 5, 4]],
  ["Electronic", [7, 6, 2, 0, -2, 1, 2, 4, 6, 6]], ["Acoustic", [2, 3, 3, 2, 1, 2, 3, 4, 3, 2]], ["Podcast", [-4, -3, -1, 2, 5, 6, 4, 1, -2, -3]],
  ["Dance", [6, 5, 2, 1, -1, 1, 3, 5, 5, 4]], ["Night", [-2, -1, 0, 2, 3, 3, 2, 0, -2, -3]],
];
const flat = (gains: number[]): EqBand[] => FREQUENCIES.map((freq, i) => ({ freq, gain: gains[i], q: 1.414 }));
const db = (v: number) => `${v > 0 ? "+" : ""}${Math.round(v * 10) / 10} dB`;
/** The phone's speeds (EqualizerScreen.kt). Pitch stays as it is. */
const SPEEDS = [0.75, 1, 1.25, 1.5, 2];

export function Equalizer() {
  const s = useSettings();
  const on = s.eq_on === "on";
  const match = s.eqmatch === "on";
  const [tuned, setTuned] = useState<string | null>(null);
  const [devices, setDevices] = useState<string[]>([]);
  const [p, setP] = useState<EqProfile>();
  const load = useCallback(() => void api.eqProfile(tuned).then(setP), [tuned]);
  useEffect(load, [load, s.output_device]);
  useEffect(() => void api.outputDevices().then(setDevices), []);

  // heard as soon as it changes, and kept; with Match level on, the preamp follows the curve
  const keep = useCallback(async (bands: EqBand[], preamp: number, preset: string) => {
    const level = match ? await api.autoPreamp(bands) : preamp;
    setP((old) => old && { ...old, bands, preamp: level, preset });
    await attempt(api.setEq(bands, level, preset, tuned));
    if (!on) await api.setSetting("eq_on", "on");
    load();
  }, [match, tuned, on, load]);
  const curve = useCallback((bands: EqBand[]) => void keep(bands, p?.preamp ?? 0, "Custom"), [keep, p?.preamp]);

  const fromFile = async () => {
    try {
      const file = await api.importEqProfile();
      if (!file) return;
      await keep(flat(file.gains.map((g) => Math.round(g * 10) / 10)), Math.round(file.preamp * 10) / 10, file.name || "Imported");
      toast(`Using ${file.name || "the profile"}`);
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
          <label className="switch"><input type="checkbox" role="switch" checked={on} onChange={(e) => setting("eq_on", e.currentTarget.checked ? "on" : "off")} /><span>{on ? "On" : "Off"}</span></label>
        </div>
      </header>
      <div className="speed-row">
        <b>Playback speed</b>
        <Choice label="Playback speed" value={String(s.speed ?? 1)} options={SPEEDS.map((v) => [String(v), `${v}x`])} set={(v) => void attempt(api.setSpeed(Number(v)))} />
      </div>
      <div className="speed-row">
        <b>Tuned for</b>
        <div className="tuned">
          {p?.own && p.device && <Button kind="quiet" onClick={() => void attempt(api.forgetEqProfile(p.device!).then(() => { setTuned(null); load(); }))}>Use the shared one</Button>}
          <select aria-label="Tuned for" value={tuned ?? ""} onChange={(e) => setTuned(e.currentTarget.value || null)}>
            <option value="">{p?.device && !tuned ? `Auto (${p.device})` : "Auto"}</option>
            {devices.map((d) => <option key={d} value={d}>{d}</option>)}
          </select>
        </div>
      </div>
      {p && (
        <>
          <div className="chips" role="radiogroup" aria-label="Presets">
            {PRESETS.map(([name, g]) => <button key={name} className="chip" role="radio" aria-checked={p.preset === name} onClick={() => void api.autoPreamp(flat(g)).then((level) => keep(flat(g), level, name))}>{name}</button>)}
            {!PRESETS.some((x) => x[0] === p.preset) && <span className="chip" aria-checked role="radio">{p.preset}</span>}
          </div>
          <EqCurve bands={p.bands} disabled={!on} onCommit={curve} />
          <div className="eq-extras">
            {match ? <p className="hint">Preamp {db(p.preamp)}, set for you</p> : (
              <label className="eq-slide"><span>Preamp</span><Slider label="Preamp" value={p.preamp} min={-12} max={6} step={0.5} valueText={db(p.preamp)} onCommit={(v) => void keep(p.bands, v, p.preset)} disabled={!on} /><output>{db(p.preamp)}</output></label>
            )}
            <label className="eq-slide"><span>Crossfeed</span><Slider label="Crossfeed" value={s.crossfeed ?? 0} min={0} max={1} step={0.05} valueText={`${Math.round((s.crossfeed ?? 0) * 100)}%`} onCommit={(v) => setting("crossfeed", v)} /><output>{s.crossfeed ? `${Math.round(s.crossfeed * 100)}%` : "Off"}</output></label>
          </div>
        </>
      )}
      <div className="setting-list">
        <Row icon={Scales} title="Match level" detail="The preamp follows the curve, for fair comparing"><Toggle label="Match level" on={match} set={(v) => setting("eqmatch", v ? "on" : "off")} /></Row>
        <Row icon={Waveform} title="Even volume" detail="Every song about as loud as the next"><Toggle label="Even volume" on={s.norm === "on"} set={(v) => setting("norm", v ? "on" : "off")} /></Row>
        <Row icon={FastForward} title="Skip silence" detail="Cuts quiet gaps short"><Toggle label="Skip silence" on={s.silence === "on"} set={(v) => setting("silence", v ? "on" : "off")} /></Row>
      </div>
      <div className="list-actions">
        <Button onClick={() => void keep(flat(PRESETS[0][1]), 0, "Flat")} kind="quiet">Reset</Button>
      </div>
    </div>
  );
}
