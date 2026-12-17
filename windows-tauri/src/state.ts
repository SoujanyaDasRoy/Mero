import { listen } from "@tauri-apps/api/event";
import { useEffect, useState } from "react";
import { create } from "zustand";
import { type Lyrics, type PlayerState, type QueueState, api } from "./api";

export const usePlayer = create<PlayerState>(() => ({
  status: "idle", song: null, positionMs: 0, atMs: 0, durationMs: 0, error: null, shuffle: false, repeat: "off", volume: 1,
}));

export const useQueue = create<QueueState>(() => ({ songs: [], index: null }));

export type Page = "home" | "library" | "friends" | "settings";

interface Ui {
  page: Page;
  /** Now Playing covers the window; it is never a page, so going back never leaves the music (CLAUDE.md 7). */
  nowPlaying: boolean;
  searching: boolean;
}

export const useUi = create<Ui>(() => ({ page: "home", nowPlaying: false, searching: false }));

export const open = (page: Page) => useUi.setState({ page, nowPlaying: false, searching: false });

export async function connect() {
  await listen<PlayerState>("player", (e) => usePlayer.setState(e.payload));
  await listen<QueueState>("queue", (e) => useQueue.setState(e.payload));
  usePlayer.setState(await api.player());
  useQueue.setState(await api.queue());
}

/** Rust says where the song was and when; while it plays, the rest is arithmetic. */
export function positionAt(s: Pick<PlayerState, "status" | "positionMs" | "atMs" | "durationMs">, now: number): number {
  const at = s.status === "playing" ? s.positionMs + Math.max(0, now - s.atMs) : s.positionMs;
  return s.durationMs > 0 ? Math.min(at, s.durationMs) : at;
}

/** The last line that has begun, or -1 before the first. */
export function currentLine(lines: Lyrics["lines"], ms: number): number {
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

/** Cover art at the size it is drawn. */
export const art = (url: string | null | undefined, px: number) => url?.replace(/=w\d+-h\d+[^/]*$/, `=w${px}-h${px}-l90-rj`);

export const clock = (ms: number) => {
  const s = Math.floor(ms / 1000);
  const [h, m, sec] = [Math.floor(s / 3600), Math.floor(s / 60) % 60, String(s % 60).padStart(2, "0")];
  return h ? `${h}:${String(m).padStart(2, "0")}:${sec}` : `${m}:${sec}`;
};
