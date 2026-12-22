import { json } from "../../_lib.js";
import { LIMITS, busy, overLimit, readJson } from "../../_groups.js";
import { HASH, KEY, MAX_ID_BODY, deviceName, normUser, pepperAuth, sameHex, unseal } from "../../_id.js";

// POST /api/id/login  { username, auth, session, name }  ->  200 { wrapped }
//   401 { error: "wrong", left }   429 { error: "locked", retryAt }
//
// Every try is counted before the auth key is checked, in one statement, so guesses sent in parallel can't
// get past the lock. Each 10th counted try locks for 1 hour, doubling up to a week (the shift is capped
// because SQLite's 1 << 64 is 0). A correct key clears the count.
export async function onRequestPost({ request, env }) {
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  if (await overLimit(env, request, "idLogin", LIMITS.idLogin)) return busy();
  const { auth, session, name } = read.body || {};
  const username = normUser(read.body?.username);
  if (!username || typeof auth !== "string" || !KEY.test(auth) || typeof session !== "string" || !HASH.test(session)) {
    return json({ error: "bad" }, 400);
  }
  const now = Date.now();
  const row = await env.DB.prepare(
    `UPDATE accounts SET fails = fails + 1,
       locked_until = CASE WHEN (fails + 1) % 10 = 0
         THEN ?2 + MIN(1 << MIN((fails + 1) / 10 - 1, 8), 168) * 3600000 ELSE locked_until END
     WHERE username = ?1 AND locked_until <= ?2 AND auth IS NOT NULL
     RETURNING id, auth, wrapped, fails, locked_until`,
  ).bind(username, now).first();

  if (!row) {
    const locked = await env.DB.prepare("SELECT locked_until FROM accounts WHERE username = ?1").bind(username).first();
    if (locked && locked.locked_until > now) return json({ error: "locked", retryAt: locked.locked_until }, 429);
    return json({ error: "wrong" }, 401);
  }
  if (sameHex(await pepperAuth(env, auth), row.auth)) {
    await env.DB.batch([
      env.DB.prepare("UPDATE accounts SET fails = 0, locked_until = 0 WHERE id = ?1").bind(row.id),
      env.DB.prepare("INSERT INTO sessions (hash, account, name, seen, made) VALUES (?1, ?2, ?3, ?4, ?4) ON CONFLICT(hash) DO NOTHING")
        .bind(session, row.id, deviceName(name), now),
    ]);
    return json({ wrapped: await unseal(env, username, row.wrapped) });
  }
  if (row.locked_until > now) return json({ error: "locked", retryAt: row.locked_until }, 429);
  return json({ error: "wrong", left: 10 - (row.fails % 10) }, 401);
}
