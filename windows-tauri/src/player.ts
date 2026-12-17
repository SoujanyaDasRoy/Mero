import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { useEffect, useState } from "react";
import { create } from "zustand";

export interface Song {
  id: string;
  title: string;
  artist: string;
  album: string;
  durationSec: number;
  thumbnailUrl: string | null;
}

export interface SearchItem {
  id: string;
  title: string;
  subtitle: string;
  thumbnailUrl: string | null;
  song: Song | null;
}

export interface LyricLine {
  atMs: number;
  text: string;
}

export interface Lyrics {
  lines: LyricLine[];
  synced: boolean;
  source: string;
}

export interface PlayerState {
  status: "idle" | "loading" | "playing" | "paused" | "failed";
  song: Song | null;
  positionMs: number;
  atMs: number;
  durationMs: number;
  error: string | null;
  eqOn: boolean;
}

export const usePlayer = create<PlayerState>(() => ({
  status: "idle", song: null, positionMs: 0, atMs: 0, durationMs: 0, error: null, eqOn: false,
}));

/** Rust says where the song was and when; while it plays, the rest is arithmetic. */
export function positionAt(s: Pick<PlayerState, "status" | "positionMs" | "atMs" | "durationMs">, now: number): number {
  const at = s.status === "playing" ? s.positionMs + Math.max(0, now - s.atMs) : s.positionMs;
  return s.durationMs > 0 ? Math.min(at, s.durationMs) : at;
}

/** The last line that has begun, or -1 before the first. */
export function currentLine(lines: LyricLine[], ms: number): number {
  return lines.findLastIndex((l) => l.atMs <= ms);
}

/** The position, four times a second, and only while there is a window to see it in. */
export function usePosition(): number {
  const state = usePlayer();
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    setNow(Date.now());
    if (state.status !== "playing") return;
    const timer = setInterval(() => document.visibilityState === "visible" && setNow(Date.now()), 250);
    return () => clearInterval(timer);
  }, [state]);
  return positionAt(state, Math.max(now, state.atMs));
}

export async function connect() {
  await listen<PlayerState>("player", (e) => usePlayer.setState(e.payload));
  usePlayer.setState(await invoke<PlayerState>("player"));
}

/** Cover art at the size it is drawn. */
export const art = (url: string | null, px: number) => url?.replace(/=w\d+-h\d+[^/]*$/, `=w${px}-h${px}-l90-rj`) ?? undefined;

export const clock = (ms: number) => {
  const s = Math.floor(ms / 1000);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
};
