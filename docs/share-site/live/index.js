// One of these per Mero ID, holding a connection to each of its devices that is awake. A device says what it plays; the
// others hear it at once. Nothing is stored: what a device plays lives with its connection and is gone when that closes.
// The connections sleep between messages (hibernation), so an idle one costs nothing.
import { DurableObject } from "cloudflare:workers";
import { readPresence } from "../cloudflare/functions/_friends.js";

const MAX_MESSAGE = 4096;
/** The device was logged out, or connected again: the app must not take it for a lost connection. */
const REPLACED = 4000, LOGGED_OUT = 4001;

export class Live extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  // Only ../cloudflare/functions/api/live.js gets here, after checking who is asking.
  async fetch(request) {
    const id = Number(request.headers.get("x-mero-session"));
    const name = decodeURIComponent(request.headers.get("x-mero-name") || "Device");
    const devices = this.others(id).map((ws) => ws.deserializeAttachment()).filter((d) => d?.now);
    const old = this.ctx.getWebSockets(String(id));
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server, [String(id)]);
    server.serializeAttachment({ id, name, now: null });
    for (const ws of old) {
      if (ws.deserializeAttachment()?.now) this.tell(id, { t: "device", at: Date.now(), id, name, now: null });
      ws.close(REPLACED, "connected again");
    }
    server.send(JSON.stringify({ t: "hi", at: Date.now(), devices }));
    return new Response(null, { status: 101, webSocket: client });
  }

  webSocketMessage(ws, text) {
    if (typeof text !== "string" || text.length > MAX_MESSAGE) return;
    let m;
    try { m = JSON.parse(text); } catch { return; }
    const me = ws.deserializeAttachment();
    if (m?.t === "take") return this.tell(me.id, { t: "pause" });
    if (m?.t !== "now") return;
    const at = Date.now();
    let now = null;
    if (m.video !== null) { // null: nothing to show (a file on the device, or nothing at all)
      const p = readPresence(m);
      if (!p) return;
      now = { ...p, playing: p.playing === 1, speed: m.speed >= 0.25 && m.speed <= 4 ? m.speed : 1, at };
    }
    if (!now && !me.now) return;
    ws.serializeAttachment({ ...me, now });
    this.tell(me.id, { t: "device", at, id: me.id, name: me.name, now });
  }

  webSocketClose(ws, code) {
    const me = ws.deserializeAttachment();
    // replaced by a newer connection of the same device: that one speaks for it now
    if (me?.now && !this.ctx.getWebSockets(String(me.id)).some((o) => o !== ws && o.readyState === WebSocket.OPEN)) {
      this.tell(me.id, { t: "device", at: Date.now(), id: me.id, name: me.name, now: null });
    }
    // 1005, 1006 and 1015 only describe a close, they can't be sent
    ws.close([1004, 1005, 1006, 1015].includes(code) ? 1000 : code);
  }

  /** The library on the site changed: every device but the one that changed it fetches it. */
  library(from) {
    this.tell(from, { t: "lib" });
  }

  /** Told to every device: look at this now. Older apps don't know the word and carry on looking now and then. */
  nudge(what) {
    this.tell(null, { t: what });
  }

  /** Logged out: one device, or with `but` every other one, or all of them. */
  cut({ only, but } = {}) {
    for (const ws of only ? this.ctx.getWebSockets(String(only)) : but ? this.others(but) : this.ctx.getWebSockets()) ws.close(LOGGED_OUT, "logged out");
  }

  others(id) {
    return this.ctx.getWebSockets().filter((ws) => ws.readyState === WebSocket.OPEN && ws.deserializeAttachment()?.id !== id);
  }

  tell(from, message) {
    const text = JSON.stringify(message);
    for (const ws of this.others(from)) {
      try { ws.send(text); } catch { /* it closed just now */ }
    }
  }
}

export default { fetch: () => new Response("Not found", { status: 404 }) };
