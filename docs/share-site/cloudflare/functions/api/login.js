import { json, newCode } from "../_lib.js";
import { LIMITS, busy, overLimit, readJson } from "../_groups.js";
import { HASH, MAX_ID_BODY, PUB, deviceName } from "../_id.js";

const LOGIN_TTL_MS = 10 * 60 * 1000;

// POST /api/login  { pub, token, name }  ->  201 { code, expires }
// A PC asking to be let in by a phone. `token` is the hash of the session token the PC made for itself: once
// the phone approves, that token works. Expired requests are cleared here, so no scheduled job is needed.
export async function onRequestPost({ request, env }) {
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  if (await overLimit(env, request, "loginCreate", LIMITS.loginCreate)) return busy();
  const { pub, token, name } = read.body || {};
  if (typeof pub !== "string" || !PUB.test(pub) || typeof token !== "string" || !HASH.test(token)) {
    return json({ error: "bad" }, 400);
  }
  const now = Date.now();
  const code = newCode();
  const expires = now + LOGIN_TTL_MS;
  // ponytail: a code clash (57^8 codes) fails the insert with a 500 and the PC asks again; not worth a loop.
  await env.DB.batch([
    env.DB.prepare("DELETE FROM login_requests WHERE expires <= ?1").bind(now),
    env.DB.prepare("INSERT INTO login_requests (code, token, pub, name, expires) VALUES (?1, ?2, ?3, ?4, ?5)")
      .bind(code, token, pub, deviceName(name), expires),
  ]);
  return json({ code, expires }, 201);
}
