import { json } from "../../_lib.js";
import { authed } from "../../_id.js";
import { nudge } from "../../_live.js";
import { areFriends, friendId, nameOf, notFound, presenceJson } from "../../_friends.js";

// POST /api/listen/{host}  ->  200 { state }. Listen along with a friend: at once ("on") if they let friends
// join, otherwise it is asked. One at a time.
export async function onRequestPost(context) {
  const { request, env, params } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const host = friendId(params);
  const me = a.s.account;
  if (!host || !(await areFriends(env, me, host))) return notFound();
  const sharing = await env.DB.prepare("SELECT share, open FROM accounts WHERE id = ?1").bind(host).first();
  if (!sharing || sharing.share !== 1) return json({ error: "private" }, 403);
  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare("DELETE FROM listens WHERE follower = ?1 AND host <> ?2").bind(me, host),
    env.DB.prepare("INSERT INTO listens (follower, host, state, at) VALUES (?1, ?2, ?4, ?3) ON CONFLICT(follower, host) DO UPDATE SET state = CASE WHEN ?4 = 'on' THEN 'on' ELSE state END").bind(me, host, now, sharing.open === 1 ? "on" : "asked"),
  ]);
  const row = await env.DB.prepare("SELECT state FROM listens WHERE follower = ?1 AND host = ?2").bind(me, host).first();
  nudge(context, host, "friends");
  return json({ state: row.state });
}

// GET /api/listen/{host}  ->  { state, now, presence, next, control, listeners, source, alone }   404 { error: "ended" }. The follower's poll.
export async function onRequestGet({ request, env, params }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const host = friendId(params);
  if (!host) return notFound("ended");
  const row = await env.DB.prepare(
    `SELECT l.state, h.control, p.next, p.video, p.title, p.artist, p.thumb, p.dur, p.pos, p.playing, p.at, p.source, p.alone
     FROM listens l JOIN accounts h ON h.id = l.host LEFT JOIN presence p ON p.account = l.host WHERE l.follower = ?1 AND l.host = ?2`,
  ).bind(a.s.account, host).first();
  if (!row) return notFound("ended");
  if (row.state !== "on") return json({ state: row.state, now: Date.now(), presence: null });
  const listeners = await env.DB.prepare(
    "SELECT x.id, x.display, x.username FROM listens l JOIN accounts x ON x.id = l.follower WHERE l.host = ?1 AND l.state = 'on' AND l.follower <> ?2 ORDER BY l.at",
  ).bind(host, a.s.account).all();
  return json({
    state: "on", now: Date.now(), presence: presenceJson(row), next: JSON.parse(row.next || "[]"), control: row.control === 1, source: row.source, alone: row.alone,
    listeners: listeners.results.map((r) => ({ id: r.id, name: nameOf(r), username: r.username || null })),
  });
}

// DELETE /api/listen/{other}  ->  204. Either side ends it (follower leaving, host declining or stopping).
export async function onRequestDelete(context) {
  const { request, env, params } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const other = friendId(params);
  if (!other) return notFound();
  await env.DB.prepare("DELETE FROM listens WHERE (follower = ?1 AND host = ?2) OR (follower = ?2 AND host = ?1)").bind(a.s.account, other).run();
  nudge(context, other, "friends");
  nudge(context, other, "host");
  return new Response(null, { status: 204 });
}
