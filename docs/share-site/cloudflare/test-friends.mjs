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

  // joining without asking
  const N = (video, by) => ({ video, title: "N", artist: "R", thumb: null, dur: 1000, by });
  check((await req("GET", "/api/friends", undefined, a)).b.me.open === false, "friends can't just join at first");
  await req("POST", `/api/listen/${aId}`, undefined, b);
  check((await req("PUT", "/api/friends/me", { open: "yes" }, a)).st === 400, "open is yes or no");
  await req("PUT", "/api/friends/me", { open: true }, a);
  check((await req("GET", `/api/listen/${aId}`, undefined, b)).b.state === "on", "opening lets in whoever was waiting");
  await req("DELETE", `/api/listen/${aId}`, undefined, b);
  check((await req("GET", "/api/friends", undefined, b)).b.friends.find((f) => f.id === aId).open === true, "b sees a is open");
  check((await req("POST", `/api/listen/${aId}`, undefined, b)).b.state === "on", "b joins at once");
  await req("POST", `/api/listen/${aId}`, undefined, c);
  check((await req("GET", "/api/friends", undefined, b)).b.friends.find((f) => f.id === aId).listening === 2, "b sees how many listen");

  // the shared queue
  const put = (more = {}, over = {}) => req("PUT", "/api/presence", { video: "dQw4w9WgXcQ", title: "Never", pos: 9000, dur: 213000, playing: true, ...over, ...more }, a);
  check((await put()).b.wants === undefined, "an older app is told nothing of the queue");
  await put({ next: [N("aaaaaaaaaaa", null), N("bbbbbbbbbbb", bId), { video: "bad" }] });
  r = (await req("GET", `/api/listen/${aId}`, undefined, b)).b;
  check(r.next.length === 2 && r.next[1].by === bId && r.control === false && r.listeners.length === 1 && r.listeners[0].id !== bId, "b sees what comes next, who added it and who else listens");
  check(r.source === null && r.alone === null, "nothing said of liked songs or a file");
  await put({ next: [], source: "liked", alone: 79000 }, { playing: false });
  r = (await req("GET", `/api/listen/${aId}`, undefined, b)).b;
  check(r.source === "liked" && r.alone === 79000, "b hears that a plays a file only a has");
  r = (await req("GET", "/api/friends", undefined, a)).b;
  check(r.me.id === aId && r.listeners.length === 2 && r.listeners.every((l) => Date.now() - l.since < 60_000), "a sees since when each listens");
  const want = (body, who = b) => req("POST", `/api/listen/${aId}/want`, body, who);
  check((await want({ kind: "add", video: "ccccccccccc", title: "Mine", artist: "Me", dur: 5 })).st === 204, "b adds a song");
  check((await want({ kind: "add", video: "x" })).st === 400 && (await want({ kind: "explode" })).st === 400, "nonsense is refused");
  check((await want({ kind: "next" })).st === 403, "b can't skip");
  await req("PUT", "/api/friends/me", { control: true }, a);
  check((await want({ kind: "next" })).st === 204 && (await want({ kind: "seek", pos: 5000 })).st === 204, "unless a allows it");
  r = (await put({ next: [], done: 0 })).b.wants;
  check(r.length === 3 && r[0].kind === "add" && r[0].video === "ccccccccccc" && r[0].by.id === bId && r[2].pos === 5000, "a's player gets them in order, with who asked");
  check((await put({ next: [], done: r[0].id })).b.wants.length === 2, "done ones are not given again");
  check((await put({ next: [], done: r[2].id })).b.wants.length === 0, "nor any after that");
  await req("DELETE", `/api/listen/${aId}`, undefined, c);
  check((await want({ kind: "add", video: "ccccccccccc" }, c)).st === 404, "someone who left can't add");
  await req("DELETE", `/api/listen/${bId}`, undefined, a);
  check((await req("GET", `/api/listen/${aId}`, undefined, b)).st === 404, "a can put b out");
  await req("PUT", "/api/friends/me", { open: false }, a);

  // taste: "Help suggest songs to friends"
  const taste = (who, body, method = body ? "PUT" : "GET") => req(method, "/api/friends/taste", body, who);
  const [s1, s2, s3, s4] = ["aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "ddddddddddd"];
  check((await taste(undefined)).st === 401, "taste needs a session");
  check((await taste(b, { songs: [[s1, 1], [s2, 0.5]], pairs: [[s1, s2, 0.5]] })).st === 204, "b shares");
  r = await taste(a);
  check(r.st === 200 && r.b.songs.length === 0 && r.b.pairs.length === 0, "a, who does not share, gets nothing");
  check((await taste(a, { songs: "x" })).st === 400, "nonsense is refused");
  await taste(a, { songs: [[s1, 1], ["short", 1], [s4, -1], [s4, "9"]], pairs: [] });
  r = (await taste(a)).b;
  check(JSON.stringify(r) === JSON.stringify({ songs: [[s1, 1], [s2, 0.5]], pairs: [[s1, s2, 1]] }), "a, sharing, gets b's, with no word of whose");
  await taste(c, { songs: [[s3, 1]], pairs: [] });
  r = (await taste(a)).b;
  check(r.songs[0][0] === s1 && r.songs.some((s) => s[0] === s3 && s[1] < 0.5), "c, who plays nothing a does, counts less");
  check(!(await taste(b)).b.songs.some((s) => s[0] === s3), "b, not c's friend, gets nothing of c's");
  check((await taste(b, undefined, "DELETE")).st === 204 && !(await taste(a)).b.songs.some((s) => s[0] === s2), "b stops: gone from a's at once");
  await taste(b, { songs: [[s2, 1]], pairs: [] });

  // ending
  await req("POST", `/api/listen/${aId}`, undefined, b);
  check((await req("DELETE", `/api/listen/${bId}`, undefined, a)).st === 204, "host declines");
  check((await req("GET", `/api/listen/${aId}`, undefined, b)).st === 404, "declined is ended");
  check((await req("DELETE", `/api/friends/${aId}`, undefined, b)).st === 204, "b removes a");
  check(!(await req("GET", "/api/friends", undefined, a)).b.friends.some((f) => f.id === bId), "gone from a's list too");
  check((await req("POST", `/api/listen/${aId}`, undefined, b)).st === 404, "no listening along after removing");
  check(!(await taste(a)).b.songs.some((s) => s[0] === s2), "nor anything of b's taste");
} finally {
  for (const t of [a, b, c]) await req("DELETE", "/api/id", undefined, t);
}
const gone = await req("GET", "/api/friends", undefined, a);
check(gone.st === 401, "deleted account is gone");
console.log(failed ? `${failed} failed` : "all passed");
process.exit(failed ? 1 : 0);
