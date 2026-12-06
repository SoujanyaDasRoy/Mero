import { json } from "../../_lib.js";
import { LIMITS, busy, overLimit, readJson } from "../../_groups.js";
import { B64URL, KEY, MAX_ID_BODY, MAX_WRAPPED, normUser, pepperAuth, seal, sha256hex } from "../../_id.js";

// POST /api/id/pin  { proof, username, auth, wrapped }  ->  204
// Proof of the recovery code finds the account. Choosing a username and PIN, changing the PIN, renaming and
// "forgot my PIN" are all this one call. It also clears a lock.
export async function onRequestPost({ request, env }) {
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  if (await overLimit(env, request, "idPin", LIMITS.idPin)) return busy();
  const { proof, auth, wrapped } = read.body || {};
  const username = normUser(read.body?.username);
  if (
    typeof proof !== "string" || !KEY.test(proof) || !username || typeof auth !== "string" || !KEY.test(auth) ||
    typeof wrapped !== "string" || !B64URL.test(wrapped) || wrapped.length > MAX_WRAPPED
  ) {
    return json({ error: "bad" }, 400);
  }
  const proofHash = await sha256hex(proof);
  const account = await env.DB.prepare("SELECT id FROM accounts WHERE proof = ?1").bind(proofHash).first();
  if (!account) return json({ error: "wrong" }, 401);
  const taken = await env.DB.prepare("SELECT 1 FROM accounts WHERE username = ?1 AND id <> ?2").bind(username, account.id).first();
  if (taken) return json({ error: "taken" }, 409);
  await env.DB.prepare(
    "UPDATE accounts SET username = ?2, auth = ?3, wrapped = ?4, fails = 0, locked_until = 0 WHERE id = ?1",
  ).bind(account.id, username, await pepperAuth(env, auth), await seal(env, username, wrapped)).run();
  return new Response(null, { status: 204 });
}
