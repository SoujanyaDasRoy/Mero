import { json } from "../../../_lib.js";
import { authed } from "../../../_id.js";
import { nudge } from "../../../_live.js";
import { friendId, notFound } from "../../../_friends.js";

// POST /api/listen/{follower}/ok  ->  200 { state: "on" }. The host lets a friend listen along.
export async function onRequestPost(context) {
  const { request, env, params } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const follower = friendId(params);
  if (!follower) return notFound();
  const r = await env.DB.prepare("UPDATE listens SET state = 'on', at = ?3 WHERE follower = ?1 AND host = ?2").bind(follower, a.s.account, Date.now()).run();
  if (r.meta.changes) nudge(context, follower, "friends");
  return r.meta.changes ? json({ state: "on" }) : notFound();
}
