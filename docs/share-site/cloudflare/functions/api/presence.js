import { json } from "../_lib.js";
import { readJson } from "../_groups.js";
import { MAX_ID_BODY, authed } from "../_id.js";
import { readPresence } from "../_friends.js";

// PUT /api/presence  { video, title, artist, thumb, dur, pos, playing }  ->  { listeners, now }
// One row per account, overwritten. The app writes it on a change and about once a minute while playing
// (every ten seconds while someone listens along), so a stale `at` means the app went away.
export async function onRequestPut({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  const p = readPresence(read.body);
  if (!p) return json({ error: "bad" }, 400);
  const now = Date.now();
  const [, listeners] = await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO presence (account, video, title, artist, thumb, dur, pos, playing, at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
       ON CONFLICT(account) DO UPDATE SET video = ?2, title = ?3, artist = ?4, thumb = ?5, dur = ?6, pos = ?7, playing = ?8, at = ?9`,
    ).bind(a.s.account, p.video, p.title, p.artist, p.thumb, p.dur, p.pos, p.playing, now),
    env.DB.prepare("SELECT COUNT(*) AS n FROM listens WHERE host = ?1 AND state = 'on'").bind(a.s.account),
  ]);
  return json({ listeners: listeners.results[0].n, now });
}

// DELETE /api/presence  ->  204. Stopped playing (the last song stays as "last played", just not playing).
export async function onRequestDelete({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  await env.DB.prepare("UPDATE presence SET playing = 0, at = ?2 WHERE account = ?1").bind(a.s.account, Date.now()).run();
  return new Response(null, { status: 204 });
}
