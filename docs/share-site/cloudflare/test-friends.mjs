// Friends and Listen Along against a running site:  H=http://localhost:8788 node test-friends.mjs
// Makes throwaway accounts and deletes them at the end.
import { createHash, randomBytes } from "node:crypto";

const H = process.env.H || "http://localhost:8788";
const rand = () => randomBytes(32).toString("base64url");
const sha = (s) => createHash("sha256").update(s).digest("hex");
let failed = 0;
const check = (ok, what) => { console.log((ok ? "ok   " : "FAIL ") + what); if (!ok) failed++; };

async function req(method, path, body, token) {
  const headers = { "content-type": "application/json" };
  if (token) headers.authorization = "Bearer " + token;
  const r = await fetch(H + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await r.text();
  let json = null; try { json = JSON.parse(text); } catch {}
  return { st: r.status, b: json };
}

async function account(name) {
  const token = rand();
  const r = await req("POST", "/api/id", { proof: rand(), session: sha(token), name });
  if (r.st !== 201) throw new Error("sign up failed " + r.st);
  return token;
}

const [a, b, c] = [await account("A"), await account("B"), await account("C")];
try {
  const ga = (await req("GET", "/api/friends", undefined, a)).b;
  check(/^[A-Za-z0-9]{8}$/.test(ga.me.code) && ga.me.share === true && ga.friends.length === 0, "a has a friend code, sharing on, no friends");
  check((await req("GET", "/api/friends", undefined, a)).b.me.code === ga.me.code, "the code stays the same");
  check((await req("GET", "/api/friends")).st === 401, "needs a session");

  check((await req("PUT", "/api/friends/me", { name: "  Ann\u0007 " }, a)).st === 204, "a sets a name");
  check((await req("POST", "/api/friends", { code: ga.me.code }, a)).st === 400, "can't befriend yourself");
  check((await req("POST", "/api/friends", { code: "ZZZZZZZZ" }, b)).st === 404, "unknown code is 404");
  check((await req("POST", "/api/friends", { username: "nobody_here_x" }, b)).st === 404, "unknown username is 404");

  let r = await req("POST", "/api/friends", { code: ga.me.code }, b);
  check(r.st === 200 && r.b.state === "asked", "b asks a");
  const aId = r.b.id;
  let gb = (await req("GET", "/api/friends", undefined, b)).b;
  check(gb.outgoing.length === 1 && gb.outgoing[0].name === "Ann", "b sees the ask going out, with a's name");
  let gaa = (await req("GET", "/api/friends", undefined, a)).b;
  check(gaa.incoming.length === 1, "a sees the ask coming in");
  const bId = gaa.incoming[0].id;
  check(gaa.incoming[0].name === "Mero friend", "no name set shows as Mero friend");

  check((await req("POST", `/api/listen/${aId}`, undefined, b)).st === 404, "no listening along before friends");
  check((await req("POST", `/api/friends/${bId}`, undefined, a)).b.state === "friends", "a accepts");
  check((await req("POST", "/api/friends", { code: ga.me.code }, b)).b.state === "friends", "asking again says friends");

  // c asks a, then a asks c back: that is accepting.
  const gc = (await req("GET", "/api/friends", undefined, c)).b;
  await req("POST", "/api/friends", { code: ga.me.code }, c);
  check((await req("POST", "/api/friends", { code: gc.me.code }, a)).b.state === "friends", "asking back accepts");

  // presence
  check((await req("PUT", "/api/presence", { video: "short" }, a)).st === 400, "presence needs a video id");
  r = await req("PUT", "/api/presence", { video: "dQw4w9WgXcQ", title: "Never", artist: "Rick", thumb: "https://i.ytimg.com/x.jpg", dur: 213000, pos: 5000, playing: true }, a);
  check(r.st === 200 && r.b.listeners === 0, "a reports playing, no listeners");
  gb = (await req("GET", "/api/friends", undefined, b)).b;
  const fa = gb.friends.find((f) => f.id === aId);
  check(fa?.presence?.video === "dQw4w9WgXcQ" && fa.presence.playing === true && fa.presence.pos === 5000, "b sees what a plays");

  // listen along
  r = await req("POST", `/api/listen/${aId}`, undefined, b);
  check(r.b.state === "asked", "b asks to listen with a");
  check((await req("GET", `/api/listen/${aId}`, undefined, b)).b.presence === null, "no presence until a accepts");
  gaa = (await req("GET", "/api/friends", undefined, a)).b;
  check(gaa.listenAsks.length === 1 && gaa.listenAsks[0].id === bId, "a sees b's listen ask");
  check((await req("POST", `/api/listen/${bId}/ok`, undefined, a)).b.state === "on", "a accepts");
  r = await req("GET", `/api/listen/${aId}`, undefined, b);
  check(r.b.state === "on" && r.b.presence.video === "dQw4w9WgXcQ" && typeof r.b.now === "number", "b follows a");
  check((await req("PUT", "/api/presence", { video: "dQw4w9WgXcQ", pos: 9000, playing: false }, a)).b.listeners === 1, "a learns one friend listens");
  check((await req("GET", "/api/friends", undefined, b)).b.following.state === "on", "b's list says following a");

  // privacy
  check((await req("PUT", "/api/friends/me", { share: false }, a)).st === 204, "a stops sharing");
  gb = (await req("GET", "/api/friends", undefined, b)).b;
  check(gb.friends.find((f) => f.id === aId).presence === null, "b no longer sees a's song");
  check((await req("GET", `/api/listen/${aId}`, undefined, b)).st === 404, "stopping sharing ended listening along");
  check((await req("POST", `/api/listen/${aId}`, undefined, b)).st === 403, "can't ask to listen with someone private");
  await req("PUT", "/api/friends/me", { share: true }, a);

  // ending
  await req("POST", `/api/listen/${aId}`, undefined, b);
  check((await req("DELETE", `/api/listen/${bId}`, undefined, a)).st === 204, "host declines");
  check((await req("GET", `/api/listen/${aId}`, undefined, b)).st === 404, "declined is ended");
  check((await req("DELETE", `/api/friends/${aId}`, undefined, b)).st === 204, "b removes a");
  check(!(await req("GET", "/api/friends", undefined, a)).b.friends.some((f) => f.id === bId), "gone from a's list too");
  check((await req("POST", `/api/listen/${aId}`, undefined, b)).st === 404, "no listening along after removing");
} finally {
  for (const t of [a, b, c]) await req("DELETE", "/api/id", undefined, t);
}
const gone = await req("GET", "/api/friends", undefined, a);
check(gone.st === 401, "deleted account is gone");
console.log(failed ? `${failed} failed` : "all passed");
process.exit(failed ? 1 : 0);
