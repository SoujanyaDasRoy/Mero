import { authed } from "../../_id.js";
import { friendId, notFound } from "../../_friends.js";
import { json } from "../../_lib.js";

// POST /api/friends/{id}  ->  200 { state: "friends" }. Accepts their ask.
export async function onRequestPost({ request, env, params }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const id = friendId(params);
  if (!id) return notFound();
  const r = await env.DB.prepare("UPDATE friends SET state = 'friends', at = ?3 WHERE a = ?1 AND b = ?2 AND state = 'asked'").bind(id, a.s.account, Date.now()).run();
  return r.meta.changes ? json({ state: "friends" }) : notFound();
}

// DELETE /api/friends/{id}  ->  204. Declines, cancels or ends a friendship, and any listening along between us.
export async function onRequestDelete({ request, env, params }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const id = friendId(params);
  if (!id) return notFound();
  const me = a.s.account;
  await env.DB.batch([
    env.DB.prepare("DELETE FROM friends WHERE (a = ?1 AND b = ?2) OR (a = ?2 AND b = ?1)").bind(me, id),
    env.DB.prepare("DELETE FROM listens WHERE (follower = ?1 AND host = ?2) OR (follower = ?2 AND host = ?1)").bind(me, id),
  ]);
  return new Response(null, { status: 204 });
}
