import { json } from "../_lib.js";
import { authed } from "../_id.js";
import { connect } from "../_live.js";

// GET /api/live (a WebSocket)  ->  what plays on the caller's other devices, as it happens. JSON messages:
//   to the app:    { t: "hi", at, devices: [{ id, name, now }] }   { t: "device", at, id, name, now | null }   { t: "pause" }   { t: "lib" }
//                  { t: "host" } the friend followed did something   { t: "wants" } a listener asks something   { t: "friends" } who listens or plays changed
//   from the app:  { t: "now", video | null, title, artist, thumb, dur, pos, playing, speed }   { t: "take" }   ping (answered: pong)
// `at` is the site's clock, `now.at` when that device said it. Closed with 4000 (connected again) or 4001 (logged out).
export async function onRequestGet({ request, env }) {
  const a = await authed(env, request);
  if (a.error) return a.error;
  if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") return json({ error: "upgrade" }, 426);
  const headers = new Headers(request.headers);
  headers.delete("authorization");
  headers.set("x-mero-session", String(a.s.id));
  headers.set("x-mero-name", encodeURIComponent(a.s.name));
  return connect(env, a.s.account, new Request(request.url, { headers }));
}
