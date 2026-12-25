// What was opened from search, most recent first. This PC only; a song is kept by its id, never an address.
import type { SearchItem } from "./api";

const KEY = "mero.recent-results";
const MAX = 6;

export function recentResults(): SearchItem[] {
  try { return (JSON.parse(localStorage.getItem(KEY) ?? "[]") as SearchItem[]).slice(0, MAX); } catch { return []; }
}

export function remember(item: SearchItem) {
  localStorage.setItem(KEY, JSON.stringify([item, ...recentResults().filter((r) => r.id !== item.id)].slice(0, MAX)));
}

export const forgetRecents = () => localStorage.removeItem(KEY);
