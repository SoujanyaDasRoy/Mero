// The Rust side of Mero, as the window sees it. Keep in step with src-tauri/src/commands.rs.
import { invoke } from "@tauri-apps/api/core";

export interface Song {
  id: string;
  title: string;
  artist: string;
  album: string;
  durationSec: number;
  thumbnailUrl: string | null;
}

export type ItemKind = "song" | "album" | "artist" | "playlist";

export interface SearchItem {
  kind: ItemKind;
  id: string;
  title: string;
  subtitle: string;
  thumbnailUrl: string | null;
  song: Song | null;
}

export interface Lyrics {
  lines: { atMs: number; text: string }[];
  synced: boolean;
  source: string;
}

export type Repeat = "off" | "all" | "one";

export interface PlayerState {
  status: "idle" | "loading" | "playing" | "paused" | "failed";
  song: Song | null;
  positionMs: number;
  atMs: number;
  durationMs: number;
  error: string | null;
  shuffle: boolean;
  repeat: Repeat;
  volume: number;
}

export interface QueueState {
  songs: Song[];
  index: number | null;
}

export const api = {
  player: () => invoke<PlayerState>("player"),
  queue: () => invoke<QueueState>("queue"),
  play: (songs: Song[], start = 0) => invoke<void>("play", { songs, start }),
  playNext: (song: Song) => invoke<void>("play_next", { song }),
  addToQueue: (songs: Song[]) => invoke<void>("add_to_queue", { songs }),
  jumpTo: (item: number) => invoke<void>("jump_to", { item }),
  removeFromQueue: (item: number) => invoke<void>("remove_from_queue", { item }),
  moveInQueue: (from: number, to: number) => invoke<void>("move_in_queue", { from, to }),
  toggle: () => invoke<void>("toggle"),
  next: () => invoke<void>("next"),
  previous: () => invoke<void>("previous"),
  retry: () => invoke<void>("retry"),
  seek: (ms: number) => invoke<void>("seek", { ms: Math.round(ms) }),
  setVolume: (volume: number) => invoke<void>("set_volume", { volume }),
  setShuffle: (on: boolean) => invoke<void>("set_shuffle", { on }),
  setRepeat: (repeat: Repeat) => invoke<void>("set_repeat", { repeat }),
  search: (query: string, kind: ItemKind) => invoke<SearchItem[]>("search", { query, kind }),
  suggest: (input: string) => invoke<string[]>("suggest", { input }),
  radio: (videoId: string) => invoke<Song[]>("radio", { videoId }),
  lyrics: (song: Song) => invoke<Lyrics>("lyrics", { song }),
  searchLyrics: (song: Song, query: string) => invoke<Lyrics>("search_lyrics", { song, query }),
};
