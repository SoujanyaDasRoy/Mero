import { authed } from "../../_id.js";
import { cutOff } from "../../_live.js";

// DELETE /api/id/sessions  ->  204. "Log out everywhere else": every session of the account but the caller's.
export async function onRequestDelete(context) {
  const { request, env } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  await env.DB.prepare("DELETE FROM sessions WHERE account = ?1 AND id <> ?2").bind(a.s.account, a.s.id).run();
  cutOff(context, a.s.account, { but: a.s.id });
  return new Response(null, { status: 204 });
}
