import { json } from "../../../_lib.js";
import { authed } from "../../../_id.js";

// DELETE /api/id/sessions/<id>  ->  204. Logs out one device of the caller's own account (or the caller).
export async function onRequestDelete({ params, request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const id = Number(params.id);
  if (!Number.isSafeInteger(id)) return json({ error: "gone" }, 404);
  const r = await env.DB.prepare("DELETE FROM sessions WHERE id = ?1 AND account = ?2").bind(id, a.s.account).run();
  return r.meta.changes === 1 ? new Response(null, { status: 204 }) : json({ error: "gone" }, 404);
}
