import { json } from "../../_lib.js";
import { authed } from "../../_id.js";
import { areFriends, friendId, notFound, presenceJson } from "../../_friends.js";

// POST /api/listen/{host}  ->  200 { state }. Ask a friend to listen along with them. One at a time.
export async function onRequestPost({ request, env, params }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const host = friendId(params);
  const me = a.s.account;
  if (!host || !(await areFriends(env, me, host))) return notFound();
  const sharing = await env.DB.prepare("SELECT share FROM accounts WHERE id = ?1").bind(host).first();
  if (!sharing || sharing.share !== 1) return json({ error: "private" }, 403);
  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare("DELETE FROM listens WHERE follower = ?1 AND host <> ?2").bind(me, host),
    env.DB.prepare("INSERT INTO listens (follower, host, state, at) VALUES (?1, ?2, 'asked', ?3) ON CONFLICT(follower, host) DO NOTHING").bind(me, host, now),
  ]);
  const row = await env.DB.prepare("SELECT state FROM listens WHERE follower = ?1 AND host = ?2").bind(me, host).first();
  return json({ state: row.state });
}

// GET /api/listen/{host}  ->  { state, now, presence }   404 { error: "ended" }. The follower's poll.
export async function onRequestGet({ request, env, params }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const host = friendId(params);
  if (!host) return notFound("ended");
  const row = await env.DB.prepare(
    `SELECT l.state, p.video, p.title, p.artist, p.thumb, p.dur, p.pos, p.playing, p.at
     FROM listens l LEFT JOIN presence p ON p.account = l.host WHERE l.follower = ?1 AND l.host = ?2`,
  ).bind(a.s.account, host).first();
  if (!row) return notFound("ended");
  return json({ state: row.state, now: Date.now(), presence: row.state === "on" ? presenceJson(row) : null });
}

// DELETE /api/listen/{other}  ->  204. Either side ends it (follower leaving, host declining or stopping).
export async function onRequestDelete({ request, env, params }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const other = friendId(params);
  if (!other) return notFound();
  await env.DB.prepare("DELETE FROM listens WHERE (follower = ?1 AND host = ?2) OR (follower = ?2 AND host = ?1)").bind(a.s.account, other).run();
  return new Response(null, { status: 204 });
}
