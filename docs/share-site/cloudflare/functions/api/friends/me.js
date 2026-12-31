import { json } from "../../_lib.js";
import { readJson } from "../../_groups.js";
import { MAX_ID_BODY, authed } from "../../_id.js";
import { nudge } from "../../_live.js";
import { displayName } from "../../_friends.js";

// PUT /api/friends/me  { name?, share?, open?, control? }  ->  204. The name friends see, whether they see what I play,
// whether they join without asking, and whether those listening may control the player.
export async function onRequestPut(context) {
  const { request, env } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  const { name, share, open, control } = read.body || {};
  if (name !== undefined && name !== null && typeof name !== "string") return json({ error: "bad" }, 400);
  if ([share, open, control].some((v) => v !== undefined && typeof v !== "boolean")) return json({ error: "bad" }, 400);
  const me = a.s.account;
  const steps = [];
  if (name !== undefined) steps.push(env.DB.prepare("UPDATE accounts SET display = ?2 WHERE id = ?1").bind(me, displayName(name)));
  if (share !== undefined) {
    steps.push(env.DB.prepare("UPDATE accounts SET share = ?2 WHERE id = ?1").bind(me, share ? 1 : 0));
    // Stopping sharing also stops anyone listening along: they would be following something they can't see.
    if (!share) steps.push(env.DB.prepare("UPDATE accounts SET open = 0 WHERE id = ?1").bind(me), env.DB.prepare("DELETE FROM listens WHERE host = ?1").bind(me));
  }
  if (open !== undefined) {
    steps.push(env.DB.prepare("UPDATE accounts SET open = ?2, share = MAX(share, ?2) WHERE id = ?1").bind(me, open ? 1 : 0));
    // Whoever is still waiting for a yes has it now.
    if (open) steps.push(env.DB.prepare("UPDATE listens SET state = 'on', at = ?2 WHERE host = ?1 AND state = 'asked'").bind(me, Date.now()));
  }
  if (control !== undefined) steps.push(env.DB.prepare("UPDATE accounts SET control = ?2 WHERE id = ?1").bind(me, control ? 1 : 0));
  const listeners = steps.length ? (await env.DB.prepare("SELECT follower FROM listens WHERE host = ?1").bind(me).all()).results : [];
  if (steps.length) await env.DB.batch(steps);
  for (const l of listeners) nudge(context, l.follower, "host");
  return new Response(null, { status: 204 });
}
