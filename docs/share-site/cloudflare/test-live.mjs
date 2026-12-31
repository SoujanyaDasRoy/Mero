// What plays on a Mero ID's own devices, live, against a running site:  H=http://127.0.0.1:8788 node test-live.mjs
// Makes throwaway accounts and deletes them at the end. Never point it at the live site.
import { createHash, randomBytes } from "node:crypto";

const H = process.env.H || "http://127.0.0.1:8788";
if (!["127.0.0.1", "localhost"].includes(new URL(H).hostname)) throw new Error("only a local site: this makes accounts");
const rand = () => randomBytes(32).toString("base64url");
const sha = (s) => createHash("sha256").update(s).digest("hex");
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (ok, what) => { console.log((ok ? "ok   " : "FAIL ") + what); if (!ok) failed++; };

async function req(method, path, token, body) {
  const headers = { "content-type": "application/json", ...(token && { authorization: "Bearer " + token }) };
  const r = await fetch(H + path, { method, headers, body: body && JSON.stringify(body) });
  const text = await r.text();
  return { st: r.status, b: text ? JSON.parse(text) : null };
}
async function device(proof, name) {
  const token = rand();
  const r = await req("POST", "/api/id", null, { proof, session: sha(token), name });
  if (r.st !== 201) throw new Error("sign up failed " + r.st);
  return token;
}
/** A connected device: everything it was told, and `next(t)`, the next message of that kind. */
async function connect(token) {
  const ws = new WebSocket(H.replace("http", "ws") + "/api/live", { headers: { authorization: "Bearer " + token } });
  const got = [];
  ws.onmessage = (e) => got.push(e.data === "pong" ? { t: "pong" } : JSON.parse(e.data));
  await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = () => no(new Error("refused")); });
  const next = async (t, ms = 3000) => {
    for (const end = Date.now() + ms; Date.now() < end; await wait(10)) {
      const i = got.findIndex((m) => m.t === t);
      if (i >= 0) return got.splice(i, 1)[0];
    }
    return null;
  };
  return { ws, got, next, send: (m) => ws.send(typeof m === "string" ? m : JSON.stringify(m)), close: () => ws.close(), get closed() { return ws.readyState >= WebSocket.CLOSING; } };
}
const song = (over = {}) => ({ t: "now", video: "dQw4w9WgXcQ", title: "Khat", artist: "Navjot Ahuja", thumb: "https://i.ytimg.com/x.jpg", dur: 200000, pos: 5000, playing: true, speed: 1, ...over });

const proof = rand(), other = rand();
const [phoneToken, pcToken, strangerToken] = [await device(proof, "SM-A556E"), await device(proof, "PC (Windows)"), await device(other, "Stranger")];
try {
  check((await req("GET", "/api/live", phoneToken)).st === 426, "a plain request is told to upgrade");
  check(await connect(rand()).then(() => false, () => true), "a device that is not signed in is refused");

  const phone = await connect(phoneToken);
  check((await phone.next("hi")).devices.length === 0, "the first device sees no other");
  const pc = await connect(pcToken);
  const stranger = await connect(strangerToken);
  check((await pc.next("hi")).devices.length === 0, "a device with nothing playing is not listed");
  await stranger.next("hi");

  const t0 = Date.now();
  phone.send(song());
  const d = await pc.next("device");
  console.log("     told after " + (Date.now() - t0) + " ms");
  check(d.name === "SM-A556E" && d.now.title === "Khat" && d.now.pos === 5000 && d.now.playing === true, "the PC hears what the phone plays");
  check(Math.abs(d.at - d.now.at) < 1000, "with the site's own clock beside it");
  check(!(await phone.next("device", 300)), "the phone is not told about itself");

  phone.send(song({ video: "nope" }));
  phone.send("not json");
  phone.send("x".repeat(9000));
  check(!(await pc.next("device", 300)), "a message that makes no sense is dropped");
  phone.send(song({ title: "x".repeat(900), thumb: "javascript:1", speed: 99 }));
  const cut = await pc.next("device");
  check(cut.now.title.length === 200 && cut.now.thumb === null && cut.now.speed === 1, "text is cut, a bad cover and speed are dropped");

  pc.send({ t: "take" });
  check(await phone.next("pause"), "playing here pauses the phone");
  check(!(await pc.next("pause", 300)), "but not the PC itself");

  const again = await connect(phoneToken);
  await again.next("hi");
  await wait(200);
  check(phone.closed, "the same device connecting again replaces its old connection");
  check((await pc.next("device")).now === null, "and starts with nothing playing");
  again.send(song({ playing: false }));
  check((await pc.next("device")).now.playing === false, "a pause is told too");

  const late = await connect(pcToken);
  check((await late.next("hi")).devices[0]?.now.title === "Khat", "a device that connects later hears at once");
  late.send("ping");
  check(await late.next("pong"), "ping is answered");

  const item = { slot: randomBytes(16).toString("base64url"), op: "a", blob: "AAAA" };
  check((await req("POST", "/api/lib", phoneToken, { items: [item] })).st === 200, "the phone sends a library change");
  check(await late.next("lib"), "the PC is told to fetch it");

  const code = (await req("GET", "/api/friends", phoneToken)).b.me.code;
  await wait(200);
  await req("POST", "/api/friends", strangerToken, { code });
  check(await again.next("friends"), "a friend request is told at once");
  const asker = (await req("GET", "/api/friends", phoneToken)).b.incoming[0].id;
  await req("POST", `/api/friends/${asker}`, phoneToken);
  check(await stranger.next("friends"), "and so is the answer");
  check(!(await again.next("lib", 300)), "the phone is not told about its own change");

  again.close();
  check((await late.next("device")).now === null, "a device that goes away is gone from the list");

  const phone3 = await connect(phoneToken);
  await phone3.next("hi");
  check((await req("DELETE", "/api/id/sessions", pcToken)).st === 204, "log out everywhere else");
  await wait(300);
  check(phone3.closed && !late.closed, "a device that is logged out is cut off, this one is not");
  check(stranger.got.length === 0, "another Mero ID never hears any of it");

  check((await req("DELETE", "/api/id", pcToken)).st === 204, "delete the Mero ID");
  await wait(300);
  check(late.closed, "its devices are cut off");
  stranger.close();
} finally {
  await req("DELETE", "/api/id", pcToken);
  await req("DELETE", "/api/id", strangerToken);
}
console.log(failed ? failed + " failed" : "all passed");
process.exit(failed ? 1 : 0);
