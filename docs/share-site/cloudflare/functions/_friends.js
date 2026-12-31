// Friends and Listen Along helpers. Not a route.
import { CODE, ID, json, newCode } from "./_lib.js";

export const MAX_DISPLAY = 40;
export const MAX_TEXT = 200;
export const MAX_OUTGOING = 50;
/** A friend id in a path: an account's row id. */
export const ACCOUNT_ID = /^[1-9][0-9]{0,15}$/;

export function displayName(raw) {
  if (typeof raw !== "string") return null;
  const s = raw.replace(/[\u0000-\u001f\u007f]/g, "").trim().slice(0, MAX_DISPLAY).trim();
  return s || null;
}

function text(raw) {
  return typeof raw === "string" ? raw.replace(/[\u0000-\u001f\u007f]/g, "").slice(0, MAX_TEXT) : "";
}

/** A presence body, checked; null when it is not one. Local files are never sent (no video id). */
export function readPresence(b) {
  if (!b || typeof b !== "object" || typeof b.video !== "string" || !ID.test(b.video)) return null;
  const n = (v) => (Number.isFinite(v) && v >= 0 ? Math.min(Math.floor(v), 86_400_000) : 0);
  const thumb = typeof b.thumb === "string" && /^https:\/\/[^\s"<>]{1,490}$/.test(b.thumb) ? b.thumb : null;
  return { video: b.video, title: text(b.title), artist: text(b.artist), thumb, dur: n(b.dur), pos: n(b.pos), playing: b.playing === true ? 1 : 0 };
}

const MAX_NEXT = 20;

/** The songs after this one, as [{ video, title, artist, thumb, dur, by }] (`by`: the friend who added it, or null); null when not sent. */
export function readNext(list) {
  if (!Array.isArray(list)) return null;
  return list.slice(0, MAX_NEXT).map((s) => {
    const p = readPresence(s);
    return p && { video: p.video, title: p.title, artist: p.artist, thumb: p.thumb, dur: p.dur, by: Number.isSafeInteger(s.by) && s.by > 0 ? s.by : null };
  }).filter(Boolean);
}

/** What a friend may ask of the host's player. Adding a song, and taking back one's own, is always allowed; the rest needs `control`. */
export function readWant(b) {
  const kind = b?.kind;
  const place = Number.isSafeInteger(b?.to) && b.to >= 0 ? Math.min(b.to, MAX_NEXT) : 0;
  if (kind === "add") {
    const p = readPresence(b);
    return p && { kind, body: { video: p.video, title: p.title, artist: p.artist, thumb: p.thumb, dur: p.dur } };
  }
  if (kind === "remove" || kind === "move") {
    if (typeof b.video !== "string" || !ID.test(b.video)) return null;
    return { kind, control: kind === "move", body: kind === "move" ? { video: b.video, to: place } : { video: b.video } };
  }
  if (kind === "seek") return Number.isFinite(b.pos) && b.pos >= 0 ? { kind, control: true, body: { pos: Math.min(Math.floor(b.pos), 86_400_000) } } : null;
  if (["next", "previous", "pause", "play"].includes(kind)) return { kind, control: true, body: {} };
  return null;
}

export function nameOf(row) {
  return row.display || row.username || "Mero friend";
}

/** The caller's friend code, made the first time it is needed. */
export async function friendCode(env, account, current) {
  if (current) return current;
  for (let i = 0; i < 5; i++) {
    const code = newCode();
    const r = await env.DB.prepare("UPDATE accounts SET friend_code = ?2 WHERE id = ?1 AND friend_code IS NULL AND NOT EXISTS (SELECT 1 FROM accounts WHERE friend_code = ?2)")
      .bind(account, code).run();
    if (r.meta.changes) return code;
    const again = await env.DB.prepare("SELECT friend_code FROM accounts WHERE id = ?1").bind(account).first();
    if (again?.friend_code) return again.friend_code;
  }
  throw new Error("no friend code");
}

export async function areFriends(env, me, other) {
  return !!(await env.DB.prepare("SELECT 1 FROM friends WHERE state = 'friends' AND ((a = ?1 AND b = ?2) OR (a = ?2 AND b = ?1))").bind(me, other).first());
}

export function presenceJson(p) {
  if (!p || !p.video) return null;
  return { video: p.video, title: p.title, artist: p.artist, thumb: p.thumb, dur: p.dur, pos: p.pos, playing: p.playing === 1, at: p.at };
}

export function friendId(params) {
  return ACCOUNT_ID.test(params.id || "") ? Number(params.id) : null;
}

export function notFound(error = "unknown") {
  return json({ error }, 404);
}

export { CODE };
