// The live connections of a Mero ID's own devices (../../live). Not a route.

const live = (env, account) => env.LIVE.get(env.LIVE.idFromName(String(account)));

export const connect = (env, account, request) => live(env, account).fetch(request);

/** Runs after the answer is sent, and never spoils it: live updates are an extra, the change itself is already saved. */
function later({ env, waitUntil }, account, work) {
  waitUntil((async () => work(live(env, account)))().catch((e) => console.error("live", e)));
}

export const libraryChanged = (context, s) => later(context, s.account, (l) => l.library(s.id));
/** Something changed that this account's devices should look at now: "host" (the friend they follow), "wants" or "friends". */
export const nudge = (context, account, what) => later(context, account, (l) => l.nudge(what));
export const cutOff = (context, account, who) => later(context, account, (l) => l.cut(who));
