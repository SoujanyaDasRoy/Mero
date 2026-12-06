import { authed } from "../../_id.js";

// DELETE /api/id/sessions  ->  204. "Log out everywhere else": every session of the account but the caller's.
export async function onRequestDelete({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  await env.DB.prepare("DELETE FROM sessions WHERE account = ?1 AND id <> ?2").bind(a.s.account, a.s.id).run();
  return new Response(null, { status: 204 });
}
