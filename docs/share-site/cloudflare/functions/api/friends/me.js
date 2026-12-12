import { json } from "../../_lib.js";
import { readJson } from "../../_groups.js";
import { MAX_ID_BODY, authed } from "../../_id.js";
import { displayName } from "../../_friends.js";

// PUT /api/friends/me  { name?, share? }  ->  204. The name friends see, and whether they see what I play.
export async function onRequestPut({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  const { name, share } = read.body || {};
  if (name !== undefined && name !== null && typeof name !== "string") return json({ error: "bad" }, 400);
  if (share !== undefined && typeof share !== "boolean") return json({ error: "bad" }, 400);
  const me = a.s.account;
  const steps = [];
  if (name !== undefined) steps.push(env.DB.prepare("UPDATE accounts SET display = ?2 WHERE id = ?1").bind(me, displayName(name)));
  if (share !== undefined) {
    steps.push(env.DB.prepare("UPDATE accounts SET share = ?2 WHERE id = ?1").bind(me, share ? 1 : 0));
    // Stopping sharing also stops anyone listening along: they would be following something they can't see.
    if (!share) steps.push(env.DB.prepare("DELETE FROM listens WHERE host = ?1").bind(me));
  }
  if (steps.length) await env.DB.batch(steps);
  return new Response(null, { status: 204 });
}
