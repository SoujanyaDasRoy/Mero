import { json } from "../_lib.js";
import { nudge } from "../_live.js";
import { busy, overLimit, readJson } from "../_groups.js";
import { MAX_ID_BODY, authed, normUser } from "../_id.js";
import { CODE, MAX_OUTGOING, friendCode, nameOf, notFound, presenceJson } from "../_friends.js";

// GET /api/friends  ->  { now, me, friends, incoming, outgoing, listenAsks, listeners, following }
export async function onRequestGet({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  const me = a.s.account;
  const self = await env.DB.prepare("SELECT friend_code, display, username, share, open, control FROM accounts WHERE id = ?1").bind(me).first();
  const code = await friendCode(env, me, self.friend_code);
  const [friends, incoming, outgoing, listens] = await env.DB.batch([
    env.DB.prepare(
      `SELECT x.id, x.display, x.username, x.share, x.open, (SELECT COUNT(*) FROM listens l WHERE l.host = x.id AND l.state = 'on') AS listening, p.video, p.title, p.artist, p.thumb, p.dur, p.pos, p.playing, p.at
       FROM friends f JOIN accounts x ON x.id = CASE WHEN f.a = ?1 THEN f.b ELSE f.a END
       LEFT JOIN presence p ON p.account = x.id AND x.share = 1
       WHERE (f.a = ?1 OR f.b = ?1) AND f.state = 'friends' ORDER BY p.at DESC`,
    ).bind(me),
    env.DB.prepare("SELECT x.id, x.display, x.username FROM friends f JOIN accounts x ON x.id = f.a WHERE f.b = ?1 AND f.state = 'asked' ORDER BY f.at DESC").bind(me),
    env.DB.prepare("SELECT x.id, x.display, x.username FROM friends f JOIN accounts x ON x.id = f.b WHERE f.a = ?1 AND f.state = 'asked' ORDER BY f.at DESC").bind(me),
    env.DB.prepare(
      `SELECT l.follower, l.host, l.state, l.at, x.id, x.display, x.username FROM listens l
       JOIN accounts x ON x.id = CASE WHEN l.follower = ?1 THEN l.host ELSE l.follower END
       WHERE l.follower = ?1 OR l.host = ?1`,
    ).bind(me),
  ]);
  const person = (r) => ({ id: r.id, name: nameOf(r), username: r.username || null });
  const following = listens.results.find((l) => l.follower === me);
  return json({
    now: Date.now(),
    me: { id: me, code, name: self.display || null, username: self.username || null, share: self.share === 1, open: self.open === 1, control: self.control === 1 },
    friends: friends.results.map((r) => ({ ...person(r), sharing: r.share === 1, open: r.share === 1 && r.open === 1, listening: r.share === 1 ? r.listening : 0, presence: presenceJson(r) })),
    incoming: incoming.results.map(person),
    outgoing: outgoing.results.map(person),
    listenAsks: listens.results.filter((l) => l.host === me && l.state === "asked").map(person),
    listeners: listens.results.filter((l) => l.host === me && l.state === "on").map((l) => ({ ...person(l), since: l.at })),
    following: following ? { ...person(following), state: following.state } : null,
  });
}

// POST /api/friends  { code } | { username }  ->  200 { id, state: "asked" | "friends" }   404 unknown   400 self
export async function onRequestPost(context) {
  const { request, env } = context;
  const a = await authed(env, request);
  if (a.error) return a.error;
  const read = await readJson(request, MAX_ID_BODY);
  if (read.error) return read.error;
  if (await overLimit(env, request, "friendAsk", 30)) return busy();
  const { code, username } = read.body || {};
  const user = normUser(username);
  const target = typeof code === "string" && CODE.test(code)
    ? await env.DB.prepare("SELECT id FROM accounts WHERE friend_code = ?1").bind(code).first()
    : user ? await env.DB.prepare("SELECT id FROM accounts WHERE username = ?1").bind(user).first() : null;
  if (!target) return notFound();
  const me = a.s.account;
  if (target.id === me) return json({ error: "self" }, 400);
  const rows = (await env.DB.prepare("SELECT a, b, state FROM friends WHERE (a = ?1 AND b = ?2) OR (a = ?2 AND b = ?1)").bind(me, target.id).all()).results;
  const theirs = rows.find((r) => r.a === target.id);
  if (rows.some((r) => r.state === "friends")) return json({ id: target.id, state: "friends" });
  if (theirs) {
    // They already asked me: asking back is accepting.
    await env.DB.prepare("UPDATE friends SET state = 'friends', at = ?3 WHERE a = ?1 AND b = ?2").bind(target.id, me, Date.now()).run();
    nudge(context, target.id, "friends");
    return json({ id: target.id, state: "friends" });
  }
  if (!rows.length) {
    const pending = await env.DB.prepare("SELECT COUNT(*) AS n FROM friends WHERE a = ?1 AND state = 'asked'").bind(me).first();
    if (pending.n >= MAX_OUTGOING) return busy();
    await env.DB.prepare("INSERT INTO friends (a, b, state, at) VALUES (?1, ?2, 'asked', ?3)").bind(me, target.id, Date.now()).run();
    nudge(context, target.id, "friends");
  }
  return json({ id: target.id, state: "asked" });
}
