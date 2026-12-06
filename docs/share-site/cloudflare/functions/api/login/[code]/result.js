import { CODE, json } from "../../../_lib.js";
import { bearer, sha256hex } from "../../../_id.js";

// GET /api/login/<code>/result  with the PC's own token  ->  { status: "waiting" } or { sealed, username }
// Readable again until it expires, so a reply lost on the way to the PC is simply asked for again.
export async function onRequestGet({ params, request, env }) {
  const token = bearer(request);
  if (!token || !CODE.test(params.code)) return json({ error: "gone" }, 404);
  const r = await env.DB.prepare(
    `SELECT l.sealed, a.username FROM login_requests l LEFT JOIN accounts a ON a.id = l.account
     WHERE l.code = ?1 AND l.token = ?2 AND l.expires > ?3`,
  ).bind(params.code, await sha256hex(token), Date.now()).first();
  if (!r) return json({ error: "gone" }, 404);
  return r.sealed ? json({ sealed: r.sealed, username: r.username }) : json({ status: "waiting" });
}
