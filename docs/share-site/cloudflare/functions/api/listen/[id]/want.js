import { json } from "../../../_lib.js";
import { busy, readJson } from "../../../_groups.js";
import { MAX_ID_BODY, authed } from "../../../_id.js";
import { nudge } from "../../../_live.js";
import { friendId, notFound, readWant } from "../../../_friends.js";

const MAX_WAITING = 50;

// POST /api/listen/{host}/want  { kind, ... }  ->  204   403 the host keeps control   404 not listening along
// A listening friend asks something of the host's player, which does it and forgets it (PUT /api/presence):
//   add { video, title, artist, thumb, dur }   remove { video }   move { video, to }   next   previous   pause   play   seek { pos }
export async function onRequestPost(context) {
  const { request, env, params } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const host = friendId(params);
  if (!host) return notFound();
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  const want = readWant(read.body);
  if (!want) return json({ error: "bad" }, 400);
  const me = a.s.account;
  const row = await env.DB.prepare(
    `SELECT h.control, (SELECT COUNT(*) FROM wants w WHERE w.host = ?2) AS waiting
     FROM listens l JOIN accounts h ON h.id = l.host WHERE l.follower = ?1 AND l.host = ?2 AND l.state = 'on'`,
  ).bind(me, host).first();
  if (!row) return notFound();
  if (want.control && row.control !== 1) return json({ error: "host only" }, 403);
  if (row.waiting >= MAX_WAITING) return busy();
  await env.DB.prepare("INSERT INTO wants (host, follower, kind, body, at) VALUES (?1, ?2, ?3, ?4, ?5)")
    .bind(host, me, want.kind, JSON.stringify(want.body), Date.now()).run();
  nudge(context, host, "wants");
  return new Response(null, { status: 204 });
}
