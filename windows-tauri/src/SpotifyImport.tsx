import { listen } from "@tauri-apps/api/event";
import { type FormEvent, useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { create } from "zustand";
import { api, why } from "./api";
import { Button } from "./parts";
import { go, songs as count } from "./state";

/** `keys` asks for the person's own Spotify app, then goes on to `link`; `missing` lists what had no match. */
type Step = { kind: "keys"; link?: string } | { kind: "missing"; missing: string[] };
const useStep = create<{ step: Step | null }>(() => ({ step: null }));

export const isSpotify = (text: string) => /^\s*spotify:playlist:|open\.spotify\.com\/(intl-[a-z-]+\/)?playlist\//i.test(text);
export const askSpotifyKeys = (link?: string) => useStep.setState({ step: { kind: "keys", link } });

export async function importSpotify(link: string) {
  if (!(await api.spotifyReady())) return askSpotifyKeys(link);
  const waiting = toast.loading("Reading the Spotify playlist…");
  const off = await listen<[number, number]>("spotify-progress", (e) => toast.loading(`Finding songs, ${e.payload[0]} of ${e.payload[1]}`, { id: waiting }));
  try {
    const done = await api.spotifyImport(link.trim());
    go({ page: "collection", source: { kind: "playlist", id: done.id } });
    toast(`Added ${count(done.found)}`);
    if (done.missing.length) useStep.setState({ step: { kind: "missing", missing: done.missing } });
  } finally {
    off();
    toast.dismiss(waiting);
  }
}

export function SpotifyDialogs() {
  const step = useStep((s) => s.step);
  const box = useRef<HTMLDialogElement>(null);
  const [id, setId] = useState("");
  const [secret, setSecret] = useState("");
  useEffect(() => { if (step) box.current?.showModal(); }, [step]);
  if (!step) return null;
  const close = () => { useStep.setState({ step: null }); setId(""); setSecret(""); };
  const save = async (e: FormEvent) => {
    e.preventDefault();
    try {
      await api.spotifySaveKeys(id, secret);
      const link = step.kind === "keys" ? step.link : undefined;
      close();
      if (link) await importSpotify(link);
    } catch (err) {
      toast.error(why(err));
    }
  };
  return (
    <dialog ref={box} onClose={close} aria-labelledby="spotify-title" className="id-dialog">
      {step.kind === "keys" ? (
        <form onSubmit={(e) => void save(e)}>
          <h2 id="spotify-title">Your Spotify keys</h2>
          <p className="hint">Make an app at developer.spotify.com and paste its two keys. They stay on this PC, encrypted. Spotify now needs Premium for this, and may refuse to hand over playlists.</p>
          <label>Client id<input value={id} onChange={(e) => setId(e.currentTarget.value)} spellCheck={false} maxLength={64} className="mono" autoFocus /></label>
          <label>Client secret<input type="password" value={secret} onChange={(e) => setSecret(e.currentTarget.value)} maxLength={64} className="mono" /></label>
          <footer><button type="button" className="text-button" onClick={close}>Cancel</button><button className="text-button primary" disabled={!id.trim() || !secret.trim()}>Save</button></footer>
        </form>
      ) : (
        <>
          <h2 id="spotify-title">Not found</h2>
          <p className="hint">{count(step.missing.length)} had no match on YouTube Music.</p>
          <ul className="missing-list">{step.missing.map((m, i) => <li key={i}>{m}</li>)}</ul>
          <footer><Button onClick={close}>Done</Button></footer>
        </>
      )}
    </dialog>
  );
}
