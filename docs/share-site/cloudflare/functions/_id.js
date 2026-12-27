// Mero ID: accounts, sessions and the secret-handling helpers. Not a route.
//
// The site never sees a PIN or the recovery code. It gets an auth key (stretched from the PIN on the device),
// the recovery code locked under the PIN ("wrapped"), and a proof of the recovery code. A 6-digit PIN has only
// a million values, so both PIN-derived values are kept under PEPPER: a stolen database alone can't be used to
// try PINs offline.
import { json } from "./_lib.js";

export const USERNAME = /^[a-z0-9_.]{3,20}$/;
/** 32 bytes as base64url: auth keys, proofs, session tokens. */
export const KEY = /^[A-Za-z0-9_-]{43}$/;
/** SHA-256 as hex: a session token's hash, sent when the session is made. */
export const HASH = /^[0-9a-f]{64}$/;
export const SLOT = /^[A-Za-z0-9_-]{22}$/;
export const OP = /^[A-Za-z0-9_-]{1,64}$/;
export const B64URL = /^[A-Za-z0-9_-]+$/;
/** A P-256 public key, uncompressed (65 bytes, first byte 4), as base64url. */
export const PUB = /^B[A-Za-z0-9_-]{86}$/;
export const MAX_WRAPPED = 200;
export const MAX_SEALED = 300;
export const MAX_BLOB = 400_000;
export const MAX_ITEMS = 1000;
export const MAX_LIB_BODY = 1_000_000;
export const PAGE_CHARS = 1_000_000;
export const DAY_ITEMS = 10_000;
export const SITE_DAY_ITEMS = 30_000;
export const MAX_ID_BODY = 4096;
export const DAY_MS = 86_400_000;

const enc = new TextEncoder();

export function normUser(raw) {
  if (typeof raw !== "string") return null;
  const u = raw.trim().toLowerCase();
  return USERNAME.test(u) ? u : null;
}

export function deviceName(raw) {
  const name = typeof raw === "string" ? raw.replace(/[\u0000-\u001f\u007f]/g, "").trim().slice(0, 40).trim() : "";
  return name || "Device";
}

function hex(buf) {
  return Array.from(new Uint8Array(buf), (b) => b.toString(16).padStart(2, "0")).join("");
}

function b64url(bytes) {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function unb64url(text) {
  const s = atob(text.replace(/-/g, "+").replace(/_/g, "/"));
  return Uint8Array.from(s, (c) => c.charCodeAt(0));
}

export async function sha256hex(text) {
  return hex(await crypto.subtle.digest("SHA-256", enc.encode(text)));
}

/** Constant-time comparison of two hex strings of the same length. */
export function sameHex(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  return crypto.subtle.timingSafeEqual(enc.encode(a), enc.encode(b));
}

async function hmac(keyBytes, text) {
  const key = await crypto.subtle.importKey("raw", keyBytes, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(text)));
}

/** One key per purpose, derived from PEPPER. Without PEPPER nothing works: never fall back to no secret. */
async function pepperKey(env, label) {
  if (!env.PEPPER) throw new Error("PEPPER is not set");
  return hmac(unb64url(env.PEPPER.replace(/=+$/, "")), label);
}

export async function pepperAuth(env, authKey) {
  return hex(await hmac(await pepperKey(env, "mero-auth"), authKey));
}

async function wrapKey(env, usage) {
  return crypto.subtle.importKey("raw", await pepperKey(env, "mero-wrap"), "AES-GCM", false, [usage]);
}

/** Seals the PIN-locked recovery code under PEPPER, bound to the username so rows can't be swapped. */
export async function seal(env, username, wrapped) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = new Uint8Array(
    await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: enc.encode(username) }, await wrapKey(env, "encrypt"), enc.encode(wrapped)),
  );
  const out = new Uint8Array(12 + ct.length);
  out.set(iv);
  out.set(ct, 12);
  return b64url(out);
}

export async function unseal(env, username, sealed) {
  const bytes = unb64url(sealed);
  const plain = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv: bytes.slice(0, 12), additionalData: enc.encode(username) },
    await wrapKey(env, "decrypt"),
    bytes.slice(12),
  );
  return new TextDecoder().decode(plain);
}

export function unauthorised() {
  return json({ error: "unauthorised" }, 401);
}

export function bearer(request) {
  const m = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(request.headers.get("authorization") || "");
  return m ? m[1] : null;
}

/** The caller's session and account, or a 401 that looks the same whatever was wrong. */
export async function authed(env, request) {
  const token = bearer(request);
  if (!token) return { error: unauthorised() };
  const hash = await sha256hex(token);
  const s = await env.DB.prepare(
    `SELECT s.id, s.account, s.name, s.seen, s.country, a.username, a.day, a.day_items
     FROM sessions s JOIN accounts a ON a.id = s.account WHERE s.hash = ?1`,
  ).bind(hash).first();
  if (!s) return { error: unauthorised() };
  // Written at most once a day (every write counts against the free plan's daily limit), and when the country
  // changes: Cloudflare names it, no address is kept.
  const country = /^[A-Z]{2}$/.test(request.cf?.country || "") ? request.cf.country : s.country;
  if (Date.now() - s.seen > DAY_MS || country !== s.country) {
    await env.DB.prepare("UPDATE sessions SET seen = ?2, country = ?3 WHERE id = ?1").bind(s.id, Date.now(), country).run();
  }
  return { s };
}
