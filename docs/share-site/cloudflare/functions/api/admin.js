import { json } from "../_lib.js";
import { sameHex, sha256hex } from "../_id.js";

// GET /api/admin  (Authorization: Bearer <ADMIN_KEY>)  ->  who has a Mero ID, on which devices, and how much they use it.
// Read-only, for the owner. The key is the Pages secret ADMIN_KEY; without it, or with a wrong one, the route does not
// exist (404), so it can't be told apart from any other missing page. Never returns what is secret (auth, proof, wrapped,
// session tokens) or what is encrypted (the library's contents); a person who turned sharing off has no "last played".
export async function onRequestGet({ request, env }) {
  const key = /^Bearer (.{20,200})$/.exec(request.headers.get("authorization") || "")?.[1];
  if (!env.ADMIN_KEY || !key || !sameHex(await sha256hex(key), await sha256hex(env.ADMIN_KEY))) {
    return new Response("Not found", { status: 404 });
  }
  const all = (sql) => env.DB.prepare(sql).all().then((r) => r.results);
  const [accounts, sessions, libs, friends, presence, totals] = await Promise.all([
    all("SELECT id, username, display, share, friend_code IS NOT NULL AS has_code FROM accounts ORDER BY id"),
    all("SELECT account, id, name, made, seen, country FROM sessions ORDER BY seen DESC"),
    all("SELECT account, COUNT(*) AS items, SUM(LENGTH(blob)) AS bytes FROM lib_items GROUP BY account"),
    all("SELECT a, b, state FROM friends"),
    all("SELECT account, title, artist, playing, at FROM presence"),
    env.DB.prepare(
      `SELECT (SELECT COUNT(*) FROM groups) AS groups, (SELECT COUNT(*) FROM steps) AS steps,
              (SELECT COALESCE(SUM(items), 0) FROM budget WHERE day = ?1) AS writes_today,
              (SELECT COUNT(*) FROM login_requests WHERE sealed IS NULL AND expires > ?2) AS waiting_logins`,
    ).bind(Math.floor(Date.now() / 86_400_000), Date.now()).first(),
  ]);
  const by = (rows, k) => new Map(rows.map((r) => [r[k], r]));
  const lib = by(libs, "account");
  const song = by(presence, "account");
  return json({
    now: Date.now(),
    totals: { ...totals, accounts: accounts.length, devices: sessions.length },
    accounts: accounts.map((a) => ({
      id: a.id,
      username: a.username,
      display: a.display,
      sharing: !!a.share,
      friendCode: !!a.has_code,
      items: lib.get(a.id)?.items ?? 0,
      kb: Math.round((lib.get(a.id)?.bytes ?? 0) / 1024),
      friends: friends.filter((f) => f.state === "friends" && (f.a === a.id || f.b === a.id)).length,
      asks: friends.filter((f) => f.state === "asked" && (f.a === a.id || f.b === a.id)).length,
      lastPlayed: a.share && song.has(a.id) ? { title: song.get(a.id).title, artist: song.get(a.id).artist, playing: !!song.get(a.id).playing, at: song.get(a.id).at } : null,
      devices: sessions.filter((s) => s.account === a.id).map((s) => ({ name: s.name, first: s.made || null, seen: s.seen, country: s.country })),
    })),
  });
}
