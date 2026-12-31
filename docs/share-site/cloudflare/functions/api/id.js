import { json } from "../_lib.js";
import { LIMITS, busy, overLimit, readJson } from "../_groups.js";
import { HASH, KEY, MAX_ID_BODY, authed, deviceName, sha256hex } from "../_id.js";
import { cutOff } from "../_live.js";

// POST /api/id  { proof, session, name, existing? }  ->  201 { username }   404 { error: "unknown" } when `existing` is set and no such account
// Proof of the recovery code is the credential. Makes the account if it's new (an updated phone does this by
// itself), then adds the session. So it is sign-up, a retried sign-up and "log in with the recovery code".
export async function onRequestPost({ request, env }) {
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  if (await overLimit(env, request, "idCreate", LIMITS.idCreate)) return busy();
  const { proof, session, name, existing } = read.body || {};
  if (typeof proof !== "string" || !KEY.test(proof) || typeof session !== "string" || !HASH.test(session)) {
    return json({ error: "bad" }, 400);
  }
  const proofHash = await sha256hex(proof);
  // Logging in with a typed recovery code must never invent an account: a typo would make an empty one.
  if (existing === true && !(await env.DB.prepare("SELECT 1 FROM accounts WHERE proof = ?1").bind(proofHash).first())) {
    return json({ error: "unknown" }, 404);
  }
  const [, , row] = await env.DB.batch([
    env.DB.prepare("INSERT INTO accounts (proof) VALUES (?1) ON CONFLICT(proof) DO NOTHING").bind(proofHash),
    env.DB.prepare(
      `INSERT INTO sessions (hash, account, name, seen, made)
       SELECT ?2, id, ?3, ?4, ?4 FROM accounts WHERE proof = ?1
       ON CONFLICT(hash) DO NOTHING`,
    ).bind(proofHash, session, deviceName(name), Date.now()),
    env.DB.prepare("SELECT username FROM accounts WHERE proof = ?1").bind(proofHash),
  ]);
  return json({ username: row.results[0].username }, 201);
}

// GET /api/id  ->  { username, sessions: [{ id, name, seen, current }] }
export async function onRequestGet({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const { results } = await env.DB.prepare("SELECT id, name, seen FROM sessions WHERE account = ?1 ORDER BY seen DESC")
    .bind(a.s.account)
    .all();
  return json({ username: a.s.username, sessions: results.map((r) => ({ ...r, current: r.id === a.s.id })) });
}

// DELETE /api/id  ->  204. The account, its library, sessions, login requests, friends and presence, at once.
export async function onRequestDelete(context) {
  const { request, env } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const id = a.s.account;
  await env.DB.batch([
    env.DB.prepare("DELETE FROM lib_items WHERE account = ?1").bind(id),
    env.DB.prepare("DELETE FROM login_requests WHERE account = ?1").bind(id),
    env.DB.prepare("DELETE FROM sessions WHERE account = ?1").bind(id),
    env.DB.prepare("DELETE FROM friends WHERE a = ?1 OR b = ?1").bind(id),
    env.DB.prepare("DELETE FROM listens WHERE follower = ?1 OR host = ?1").bind(id),
    env.DB.prepare("DELETE FROM presence WHERE account = ?1").bind(id),
    env.DB.prepare("DELETE FROM wants WHERE host = ?1 OR follower = ?1").bind(id),
    env.DB.prepare("DELETE FROM tastes WHERE account = ?1").bind(id),
    env.DB.prepare("DELETE FROM accounts WHERE id = ?1").bind(id),
  ]);
  cutOff(context, id);
  return new Response(null, { status: 204 });
}
