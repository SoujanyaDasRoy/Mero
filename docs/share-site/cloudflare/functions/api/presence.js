import { json } from "../_lib.js";
import { readJson } from "../_groups.js";
import { authed } from "../_id.js";
import { nudge } from "../_live.js";
import { nameOf, readNext, readPresence } from "../_friends.js";

/** The next twenty songs come along while a friend listens. */
const MAX_BODY = 32_768;
/** Friends hear "started playing" at once, unless this one was playing a moment ago. */
const QUIET_MS = 30 * 60_000;
/** A skip nobody carried out is no longer wanted; a song still is for a while. */
const SKIP_MS = 20_000, ADD_MS = 10 * 60_000;

// PUT /api/presence  { video, title, artist, thumb, dur, pos, playing, next?, done?, source?, alone? }  ->  { listeners, now, wants? }
// One row per account, overwritten. The app writes it on a change and about once a minute while playing
// (every ten seconds while someone listens along), so a stale `at` means the app went away.
// An app that shares its queue sends `next`, and gets what listening friends ask of it: { id, kind, by, ... }. Each is
// given again until `done`, the highest id carried out, comes back.
// `source`: "liked" when the next songs are their liked ones. `alone`: they now hear a file only they have, for so many ms more.
export async function onRequestPut(context) {
  const { request, env } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const read = await readJson(request, MAX_BODY);
  if (read.error) return read.error;
  const p = readPresence(read.body);
  if (!p) return json({ error: "bad" }, 400);
  const now = Date.now();
  const me = a.s.account;
  const queue = readNext(read.body.next);
  const next = queue && JSON.stringify(queue);
  const source = read.body.source === "liked" ? "liked" : null;
  const alone = Number.isFinite(read.body.alone) && read.body.alone >= 0 ? Math.min(Math.floor(read.body.alone), 86_400_000) : null;
  const done = Number.isSafeInteger(read.body.done) ? read.body.done : 0;
  const steps = [
    env.DB.prepare("SELECT * FROM presence WHERE account = ?1").bind(me),
    env.DB.prepare(
      `INSERT INTO presence (account, video, title, artist, thumb, dur, pos, playing, at, next, source, alone) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
       ON CONFLICT(account) DO UPDATE SET video = ?2, title = ?3, artist = ?4, thumb = ?5, dur = ?6, pos = ?7, playing = ?8, at = ?9, next = ?10, source = ?11, alone = ?12`,
    ).bind(me, p.video, p.title, p.artist, p.thumb, p.dur, p.pos, p.playing, now, next, source, alone),
    env.DB.prepare("SELECT follower FROM listens WHERE host = ?1 AND state = 'on'").bind(me),
  ];
  if (queue) {
    steps.push(
      env.DB.prepare("DELETE FROM wants WHERE host = ?1 AND (id <= ?2 OR at < CASE WHEN kind = 'add' THEN ?3 ELSE ?4 END)").bind(me, done, now - ADD_MS, now - SKIP_MS),
      env.DB.prepare("SELECT w.id, w.kind, w.body, x.id AS person, x.display, x.username FROM wants w JOIN accounts x ON x.id = w.follower WHERE w.host = ?1 ORDER BY w.id").bind(me),
    );
  }
  const [before, , listeners, , wants] = await env.DB.batch(steps);
  const was = before.results[0];
  const followers = listeners.results;
  if (followers.length && isNews(was, { ...p, source, alone }, next, now)) for (const l of followers) nudge(context, l.follower, "host");
  if (p.playing && !(was?.playing === 1 && now - was.at < QUIET_MS)) await tellFriends(context, me);
  return json({
    listeners: followers.length,
    now,
    ...(queue && {
      wants: wants.results.map((w) => ({ ...JSON.parse(w.body), id: w.id, kind: w.kind, by: { id: w.person, name: nameOf(w), username: w.username || null } })),
    }),
  });
}

/** Whether followers can't work this out from what they were told: a heartbeat is not worth waking them for. */
function isNews(was, p, next, now) {
  if (!was || was.video !== p.video || was.playing !== p.playing || (was.next || null) !== next || was.source !== p.source || (was.alone === null) !== (p.alone === null)) return true;
  const spot = was.pos + (was.playing ? now - was.at : 0);
  return Math.abs(p.pos - spot) > 1_500;
}

async function tellFriends(context, me) {
  const rows = await context.env.DB.prepare(
    "SELECT CASE WHEN f.a = ?1 THEN f.b ELSE f.a END AS id FROM friends f JOIN accounts x ON x.id = ?1 WHERE (f.a = ?1 OR f.b = ?1) AND f.state = 'friends' AND x.share = 1",
  ).bind(me).all();
  for (const r of rows.results) nudge(context, r.id, "friends");
}

// DELETE /api/presence  ->  204. Stopped playing (the last song stays as "last played", just not playing).
export async function onRequestDelete({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  await env.DB.prepare("UPDATE presence SET playing = 0, at = ?2 WHERE account = ?1").bind(a.s.account, Date.now()).run();
  return new Response(null, { status: 204 });
}
