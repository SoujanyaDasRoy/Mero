// What plays on the person's phone (or their other PC) right now, over the player bar, with one button to carry on here.
import { DesktopTower, DeviceMobile, Play } from "@phosphor-icons/react";
import { listen } from "@tauri-apps/api/event";
import { useEffect, useState } from "react";
import { create } from "zustand";
import { type Device, api } from "./api";
import { Cover, attempt } from "./parts";
import { clock, positionAt, usePlayer } from "./state";

const useDevices = create<{ all: Device[] }>(() => ({ all: [] }));
void listen<Device[]>("devices", (e) => useDevices.setState({ all: e.payload }));
void api.devices().then((all) => useDevices.setState({ all })).catch(() => {});

/** The device worth a word: one that plays; or a paused one to pick up from, while nothing plays here. */
export function useOtherDevice(): Device | undefined {
  const all = useDevices((s) => s.all);
  const busy = usePlayer((p) => p.status === "playing" || p.status === "loading");
  return all.find((d) => d.status === "playing") ?? (busy ? undefined : all[0]);
}

const PC = " (Windows)";

function Time({ device }: { device: Device }) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    setNow(Date.now());
    if (device.status !== "playing") return;
    const timer = setInterval(() => document.visibilityState === "visible" && setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [device]);
  return <span className="device-time">{clock(positionAt(device, Math.max(now, device.atMs)))}{device.durationMs > 0 && ` / ${clock(device.durationMs)}`}</span>;
}

export function DeviceBar({ inert }: { inert: boolean }) {
  const d = useOtherDevice();
  const phones = useDevices((s) => s.all.filter((x) => !x.name.endsWith(PC)).length);
  const [going, setGoing] = useState(false);
  if (!d) return null;
  const pc = d.name.endsWith(PC);
  const where = pc ? d.name.slice(0, -PC.length) : phones > 1 ? d.name : "your phone"; // a phone's own name is a model number
  const Icon = pc ? DesktopTower : DeviceMobile;
  const here = async () => {
    setGoing(true);
    await attempt(api.playHere(d.id));
    setGoing(false);
  };
  return (
    <section className="device-bar" aria-label={`On ${where}`} inert={inert}>
      <Icon size={18} weight="fill" className="device-icon" data-on={d.status === "playing" || undefined} aria-hidden />
      <span className="device-where">{d.status === "playing" ? "Playing" : "Paused"} on {where}</span>
      <Cover url={d.thumbnailUrl} size={28} />
      <span className="device-song"><b>{d.title}</b> <i>{d.artist}</i></span>
      <Time device={d} />
      <button className="button primary" disabled={going} onClick={() => void here()} title="Carry on here from the same spot"><Play size={14} weight="fill" />Play here</button>
    </section>
  );
}
