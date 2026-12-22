// A newer Mero is downloaded and waiting: a bar across the top says so, and installing is the person's choice.
import { CloudArrowDown, Info, X } from "@phosphor-icons/react";
import { listen } from "@tauri-apps/api/event";
import { useEffect, useState } from "react";
import { toast } from "sonner";
import { api, type UpdateReady } from "./api";

/** The update that is downloaded and waiting, or null. Mero downloads it by itself; this only reads. */
export function useReadyUpdate() {
  const [ready, setReady] = useState<UpdateReady | null>(null);
  useEffect(() => {
    void api.pendingUpdate().then(setReady, () => {});
    const heard = listen<UpdateReady | null>("update-ready", (e) => setReady(e.payload));
    return () => { void heard.then((off) => off()); };
  }, []);
  return [ready, setReady] as const;
}

export const megabytes = (bytes: number) => `${Math.max(1, Math.round(bytes / 1e6))} MB`;

export function UpdateBar() {
  const [ready] = useReadyUpdate();
  const [hidden, setHidden] = useState(false);
  const [installing, setInstalling] = useState(false);
  const shown = ready !== null && !hidden;
  // the window below makes room for the bar (see .frame)
  useEffect(() => {
    document.documentElement.style.setProperty("--update-h", shown ? "56px" : "0px");
    return () => { document.documentElement.style.removeProperty("--update-h"); };
  }, [shown]);
  if (!shown) return null;
  const install = () => {
    setInstalling(true);
    api.installUpdate().catch(() => { toast.error("The update didn't install. Try again in Settings, About."); setInstalling(false); });
  };
  return (
    <div className="update-bar" data-tauri-drag-region role="region" aria-label="Update available">
      <CloudArrowDown size={26} weight="fill" aria-hidden />
      <div className="update-what"><b>{ready.version} • {megabytes(ready.size)}</b><span>Update available</span></div>
      {ready.notes && <button className="icon-button" aria-label="What's new" onClick={() => toast(`Mero ${ready.version}`, { description: ready.notes ?? undefined, duration: 15000 })}><Info size={20} weight="fill" /></button>}
      <button className="update-go" onClick={install} disabled={installing}>{installing ? "Updating…" : "Update"}</button>
      <button className="icon-button" aria-label="Not now" onClick={() => setHidden(true)}><X size={20} /></button>
    </div>
  );
}
