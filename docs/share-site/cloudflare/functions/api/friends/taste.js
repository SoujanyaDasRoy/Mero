import { ID, json } from "../../_lib.js";
import { busy, overLimit, readJson } from "../../_groups.js";
import { authed } from "../../_id.js";

// "Help suggest songs to friends". Off until a person turns it on; nothing here says whose a song is.
const MAX_BODY = 40_000;
const MAX_SONGS = 200;
const MAX_PAIRS = 300;

const isId = (v) => typeof v === "string" && ID.test(v);
const weight = (v) => (Number.isFinite(v) && v > 0 ? Math.round(Math.min(v, 1) * 1000) / 1000 : 0);

/** { songs: [[id, weight]], pairs: [[id, next id, weight]] }, checked; anything else in it is dropped. */
function readTaste(b) {
  if (!Array.isArray(b?.songs) || !Array.isArray(b?.pairs)) return null;
  return {
    songs: b.songs.slice(0, MAX_SONGS).filter((s) => Array.isArray(s) && isId(s[0]) && weight(s[1])).map((s) => [s[0], weight(s[1])]),
    pairs: b.pairs.slice(0, MAX_PAIRS).filter((p) => Array.isArray(p) && isId(p[0]) && isId(p[1]) && weight(p[2])).map((p) => [p[0], p[1], weight(p[2])]),
  };
}

/** How alike two lists of [id, weight] are, 0 to 1 (cosine). */
function alike(a, b) {
  const mine = new Map(a);
  const size = (l) => Math.sqrt(l.reduce((n, [, w]) => n + w * w, 0));
  const dot = b.reduce((n, [id, w]) => n + w * (mine.get(id) || 0), 0);
  return dot ? dot / (size(a) * size(b)) : 0;
}

/** Friends' summaries as one: a friend who plays what I play counts up to four times as much. Strongest first, 1 at the top. */
function together(mine, friends) {
  const songs = new Map();
  const pairs = new Map();
  const add = (m, k, w) => m.set(k, (m.get(k) || 0) + w);
  for (const f of friends) {
    const by = 0.25 + 0.75 * alike(mine.songs, f.songs);
    for (const [id, w] of f.songs) add(songs, id, by * w);
    for (const [a, b, w] of f.pairs) add(pairs, `${a} ${b}`, by * w);
  }
  const ranked = (m, n) => {
    const l = [...m].sort((x, y) => y[1] - x[1] || (x[0] < y[0] ? -1 : 1)).slice(0, n);
    return l.map(([k, w]) => [...k.split(" "), weight(w / l[0][1])]).filter((e) => e.at(-1));
  };
  return { songs: ranked(songs, MAX_SONGS), pairs: ranked(pairs, MAX_PAIRS) };
}

// PUT /api/friends/taste  { songs, pairs }  ->  204. Turns it on, or brings it up to date.
export async function onRequestPut({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const read = await readJson(request, MAX_BODY);
  if (read.error) return read.error;
  if (await overLimit(env, request, "taste", 60)) return busy();
  const taste = readTaste(read.body);
  if (!taste) return json({ error: "bad" }, 400);
  await env.DB.prepare("INSERT INTO tastes (account, body, at) VALUES (?1, ?2, ?3) ON CONFLICT(account) DO UPDATE SET body = ?2, at = ?3")
    .bind(a.s.account, JSON.stringify(taste), Date.now()).run();
  return new Response(null, { status: 204 });
}

// GET /api/friends/taste  ->  { songs, pairs }: friends' added together, without names. Only for someone who shares too; empty otherwise.
export async function onRequestGet({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const me = a.s.account;
  const mine = await env.DB.prepare("SELECT body FROM tastes WHERE account = ?1").bind(me).first();
  if (!mine) return json({ songs: [], pairs: [] });
  const { results } = await env.DB.prepare(
    `SELECT t.body FROM friends f JOIN tastes t ON t.account = CASE WHEN f.a = ?1 THEN f.b ELSE f.a END
     WHERE (f.a = ?1 OR f.b = ?1) AND f.state = 'friends'`,
  ).bind(me).all();
  return json(together(JSON.parse(mine.body), results.map((r) => JSON.parse(r.body))));
}

// DELETE /api/friends/taste  ->  204. Turns it off: what was shared is gone.
export async function onRequestDelete({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  await env.DB.prepare("DELETE FROM tastes WHERE account = ?1").bind(a.s.account).run();
  return new Response(null, { status: 204 });
}
