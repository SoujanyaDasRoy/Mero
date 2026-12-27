import { json } from "../../../_lib.js";
import { authed } from "../../../_id.js";
import { cutOff } from "../../../_live.js";

// DELETE /api/id/sessions/<id>  ->  204. Logs out one device of the caller's own account (or the caller).
export async function onRequestDelete(context) {
  const { params, request, env } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const id = Number(params.id);
  if (!Number.isSafeInteger(id)) return json({ error: "gone" }, 404);
  const r = await env.DB.prepare("DELETE FROM sessions WHERE id = ?1 AND account = ?2").bind(id, a.s.account).run();
  if (r.meta.changes !== 1) return json({ error: "gone" }, 404);
  cutOff(context, a.s.account, { only: id });
  return new Response(null, { status: 204 });
}
