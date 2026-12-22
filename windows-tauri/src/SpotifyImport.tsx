import { listen } from "@tauri-apps/api/event";
import { useEffect, useRef } from "react";
import { toast } from "sonner";
import { create } from "zustand";
import { api } from "./api";
import { Button } from "./parts";
import { go, songs as count } from "./state";

const useMissing = create<{ missing: string[] | null }>(() => ({ missing: null }));

export const isSpotify = (text: string) => /^\s*spotify:playlist:|open\.spotify\.com\/(intl-[a-z-]+\/)?playlist\//i.test(text);
export async function importSpotify(link: string) {
  const waiting = toast.loading("Reading the Spotify playlist…");
  const off = await listen<[number, number]>("spotify-progress", (e) => toast.loading(`Finding songs, ${e.payload[0]} of ${e.payload[1]}`, { id: waiting }));
  try {
    const done = await api.spotifyImport(link.trim());
    go({ page: "collection", source: { kind: "playlist", id: done.id } });
    toast(`Added ${count(done.found)}`, { description: done.capped ? "Spotify shows only the first 100 songs of a playlist." : undefined });
    if (done.missing.length) useMissing.setState({ missing: done.missing });
  } finally {
    off();
    toast.dismiss(waiting);
  }
}

export function SpotifyDialogs() {
  const missing = useMissing((s) => s.missing);
  const box = useRef<HTMLDialogElement>(null);
  useEffect(() => { if (missing) box.current?.showModal(); }, [missing]);
  if (!missing) return null;
  const close = () => useMissing.setState({ missing: null });
  return (
    <dialog ref={box} onClose={close} aria-labelledby="spotify-title" className="id-dialog">
      <h2 id="spotify-title">Not found</h2>
      <p className="hint">{count(missing.length)} had no match on YouTube Music.</p>
      <ul className="missing-list">{missing.map((m, i) => <li key={i}>{m}</li>)}</ul>
      <footer><Button onClick={close}>Done</Button></footer>
    </dialog>
  );
}
