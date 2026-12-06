import { CODE, json } from "../../_lib.js";
import { authed } from "../../_id.js";

// GET /api/login/<code>  (the phone, logged in)  ->  { name, pub } while it waits for approval.
// The phone compares `pub` with the key in the QR before approving, so a swapped key is caught.
export async function onRequestGet({ params, request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  if (!CODE.test(params.code)) return json({ error: "gone" }, 404);
  const r = await env.DB.prepare("SELECT name, pub FROM login_requests WHERE code = ?1 AND sealed IS NULL AND expires > ?2")
    .bind(params.code, Date.now())
    .first();
  return r ? json(r) : json({ error: "gone" }, 404);
}
