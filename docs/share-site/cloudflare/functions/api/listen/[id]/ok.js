import { json } from "../../../_lib.js";
import { authed } from "../../../_id.js";
import { friendId, notFound } from "../../../_friends.js";

// POST /api/listen/{follower}/ok  ->  200 { state: "on" }. The host lets a friend listen along.
export async function onRequestPost({ request, env, params }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const follower = friendId(params);
  if (!follower) return notFound();
  const r = await env.DB.prepare("UPDATE listens SET state = 'on', at = ?3 WHERE follower = ?1 AND host = ?2").bind(follower, a.s.account, Date.now()).run();
  return r.meta.changes ? json({ state: "on" }) : notFound();
}
