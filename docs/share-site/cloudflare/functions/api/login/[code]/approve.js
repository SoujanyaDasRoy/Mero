import { CODE, json } from "../../../_lib.js";
import { readJson } from "../../../_groups.js";
import { B64URL, MAX_ID_BODY, MAX_SEALED, authed } from "../../../_id.js";

const RESULT_GRACE_MS = 5 * 60 * 1000;

// POST /api/login/<code>/approve  { sealed }  (the phone, logged in)  ->  204
// `sealed` is the recovery code sealed to the PC's key; the site can't open it. In one transaction the PC's
// session becomes real, and the request stays readable for 5 more minutes so a lost reply can be retried.
export async function onRequestPost({ params, request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  if (!CODE.test(params.code)) return json({ error: "gone" }, 404);
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  const sealed = read.body?.sealed;
  if (typeof sealed !== "string" || !B64URL.test(sealed) || sealed.length > MAX_SEALED) return json({ error: "bad" }, 400);
  const now = Date.now();
  const [update] = await env.DB.batch([
    env.DB.prepare(
      "UPDATE login_requests SET account = ?2, sealed = ?3, expires = ?4 WHERE code = ?1 AND sealed IS NULL AND expires > ?5",
    ).bind(params.code, a.s.account, sealed, now + RESULT_GRACE_MS, now),
    env.DB.prepare(
      `INSERT INTO sessions (hash, account, name, seen, made)
       SELECT token, account, name, ?4, ?4 FROM login_requests WHERE code = ?1 AND account = ?2 AND sealed = ?3
       ON CONFLICT(hash) DO NOTHING`,
    ).bind(params.code, a.s.account, sealed, now),
  ]);
  return update.meta.changes === 1 ? new Response(null, { status: 204 }) : json({ error: "gone" }, 404);
}
