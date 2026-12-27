import { json } from "../_lib.js";
import { readBody } from "../_groups.js";
import { B64URL, DAY_ITEMS, DAY_MS, MAX_BLOB, MAX_ITEMS, MAX_LIB_BODY, OP, PAGE_CHARS, SITE_DAY_ITEMS, SLOT, authed } from "../_id.js";
import { libraryChanged } from "../_live.js";

// The synced library: the newest encrypted value of each slot. Writing a slot replaces it and gives it the
// account's next seq, so a device asks for everything after the last seq it saw and gets each changed thing
// once. Slots and blobs are opaque here; the devices hold the keys.

// GET /api/lib?since=<seq>  ->  { head, items: [{ seq, blob }] }, oldest first, at most 1,000 items or
// 1,000,000 blob characters (always at least one: a blob is smaller than a page). Ask again from the last seq
// until it reaches head.
export async function onRequestGet({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const since = Math.max(0, parseInt(new URL(request.url).searchParams.get("since") || "0", 10) || 0);
  const [page, head] = await env.DB.batch([
    env.DB.prepare(
      `SELECT seq, blob FROM (
         SELECT seq, blob, SUM(length(blob)) OVER (ORDER BY seq) AS run
         FROM (SELECT seq, blob FROM lib_items WHERE account = ?1 AND seq > ?2 ORDER BY seq LIMIT ?3))
       WHERE run <= ?4 ORDER BY seq`,
    ).bind(a.s.account, since, MAX_ITEMS, PAGE_CHARS),
    env.DB.prepare("SELECT COALESCE(MAX(seq), 0) AS head FROM lib_items WHERE account = ?1").bind(a.s.account),
  ]);
  return json({ head: head.results[0].head, items: page.results });
}

// POST /api/lib  { items: [{ slot, op, blob }] } (1..1,000, body ≤ 1 MB)  ->  { head }
export async function onRequestPost(context) {
  const { request, env } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const bytes = await readBody(request, MAX_LIB_BODY);
  if (bytes === null) return json({ error: "too big" }, 413);
  let raw;
  try {
    raw = JSON.parse(new TextDecoder().decode(bytes)).items;
  } catch {
    return json({ error: "bad json" }, 400);
  }
  const items = Array.isArray(raw) ? raw.map(cleanItem) : [];
  if (items.length === 0 || items.length > MAX_ITEMS || items.includes(null)) return json({ error: "bad items" }, 400);

  // The free plan allows 100,000 row writes a day for the whole site, and an item costs about two. Past it,
  // every database call fails until midnight UTC, group playlists included, so stop well short of it.
  const day = Math.floor(Date.now() / DAY_MS);
  const quota = json({ error: "quota", retryAt: (day + 1) * DAY_MS }, 429);
  if ((a.s.day === day ? a.s.day_items : 0) + items.length > DAY_ITEMS) return quota;
  const site = await env.DB.prepare("SELECT items FROM budget WHERE day = ?1").bind(day).first();
  if ((site?.items || 0) + items.length > SITE_DAY_ITEMS) return quota;

  // ponytail: a retry whose first try landed *and* was then overwritten by another device puts the older
  // value back (the op guard only skips a retry while it is still the newest). Fixing it needs conditional
  // writes (send the seq last seen for the slot); add that if it is ever seen.
  const [, , , head] = await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO lib_items (account, slot, seq, op, blob)
       SELECT ?1, json_extract(j.value, '$.slot'), base.m + j.key + 1, json_extract(j.value, '$.op'), json_extract(j.value, '$.blob')
       FROM json_each(?2) AS j, (SELECT COALESCE(MAX(seq), 0) AS m FROM lib_items WHERE account = ?1) AS base
       WHERE true
       ON CONFLICT(account, slot) DO UPDATE SET seq = excluded.seq, op = excluded.op, blob = excluded.blob
       WHERE lib_items.op <> excluded.op`,
    ).bind(a.s.account, JSON.stringify(items)),
    env.DB.prepare(
      "UPDATE accounts SET day_items = CASE WHEN day = ?2 THEN day_items + ?3 ELSE ?3 END, day = ?2 WHERE id = ?1",
    ).bind(a.s.account, day, items.length),
    env.DB.prepare("INSERT INTO budget (day, items) VALUES (?1, ?2) ON CONFLICT(day) DO UPDATE SET items = items + ?2").bind(day, items.length),
    env.DB.prepare("SELECT COALESCE(MAX(seq), 0) AS head FROM lib_items WHERE account = ?1").bind(a.s.account),
  ]);
  libraryChanged(context, a.s);
  return json({ head: head.results[0].head });
}

function cleanItem(i) {
  if (!i || typeof i.slot !== "string" || !SLOT.test(i.slot) || typeof i.op !== "string" || !OP.test(i.op)) return null;
  if (typeof i.blob !== "string" || i.blob.length === 0 || i.blob.length > MAX_BLOB || !B64URL.test(i.blob)) return null;
  return { slot: i.slot, op: i.op, blob: i.blob };
}
