// node shots.mjs <outdir> [widths...]: screenshots of every page at each width through the running test app's debugger
// port (9333, see measure.ps1 for how it is started), and a list of what overflows sideways or sits past the window's edge.
// Widths are CSS pixels, so 608 stands for the 760-wide minimum window at 125% scaling and 506 for 150%.
import { writeFileSync, mkdirSync } from "node:fs";
const out = process.argv[2];
const widths = process.argv.slice(3).map(Number);
if (!widths.length) widths.push(760, 1000, 1280, 1920);
mkdirSync(out, { recursive: true });
const page = (await (await fetch("http://127.0.0.1:9333/json")).json()).find((t) => t.type === "page");
const ws = new WebSocket(page.webSocketDebuggerUrl); await new Promise((r) => (ws.onopen = r));
let n = 0; const waiting = new Map();
ws.onmessage = (m) => { const d = JSON.parse(m.data); if (d.id) { waiting.get(d.id)?.(d); waiting.delete(d.id); } };
const send = (method, params = {}) => new Promise((r) => { waiting.set(++n, r); ws.send(JSON.stringify({ id: n, method, params })); setTimeout(() => r({ result: {} }), 8000); }); // a hidden window never answers a screenshot
const ev = async (js) => (await send("Runtime.evaluate", { expression: js, awaitPromise: true, returnByValue: true })).result.result?.value;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const press = (selector, text) => ev(`(() => { const b = [...document.querySelectorAll(${JSON.stringify(selector)})].find((b) => !${JSON.stringify(text)} || (b.ariaLabel || b.title || b.innerText || "").trim().startsWith(${JSON.stringify(text)})); b?.click(); return !!b; })()`);

/** Everything wider than the window, or hanging off its right edge, outside what is meant to scroll. */
const overflow = (w) => ev(`(() => {
  const bad = [];
  if (document.documentElement.scrollWidth > innerWidth) bad.push("page scrolls sideways by " + (document.documentElement.scrollWidth - innerWidth));
  for (const el of document.querySelectorAll("body *")) {
    const r = el.getBoundingClientRect();
    if (r.width === 0 || r.height === 0 || getComputedStyle(el).visibility === "hidden") continue;
    if (r.right > innerWidth + 1 && !el.closest("[data-scrolls], .marquee, .toasts, .popups, .backdrop, aside, [inert]")) { bad.push((el.className || el.tagName) + " ends at " + Math.round(r.right)); if (bad.length > 6) break; }
    if (el.scrollWidth > el.clientWidth + 2 && getComputedStyle(el).overflowX === "visible" && el.clientWidth > 0 && /^(BUTTON|H1|H2|H3|SPAN|P)$/.test(el.tagName) && !el.closest(".marquee")) bad.push("text spills out of " + (el.className || el.tagName) + ": " + (el.innerText || "").slice(0, 30));
  }
  return [...new Set(bad)].slice(0, 8);
})()`);

const steps = [
  ["home", () => press(".nav-row", "Home")],
  ["library", () => press(".nav-row", "Library")],
  ["friends", () => press(".nav-row", "Friends")],
  ["liked", () => press(".playlist-row", "Liked")],
  ["settings-look", async () => { await press("button", "Settings"); await sleep(300); await press("[role=tab]", "Appearance"); }],
  ["settings-playback", () => press("[role=tab]", "Playback")],
  ["settings-library", () => press("[role=tab]", "Library")],
  ["settings-meroid", () => press("[role=tab]", "Mero ID")],
  ["settings-about", () => press("[role=tab]", "About")],
  ["now", async () => { await press(".nav-row", "Home"); await sleep(300); await press(".bar-song > button", "Open Now Playing"); }],
  ["now-queue", async () => { await press("[role=tab]", "Up next"); }],
  ["now-related", async () => { await press("[role=tab]", "Related"); }],
];

const report = [];
for (const w of widths) {
  const h = w <= 800 ? 560 : 820;
  await send("Emulation.setDeviceMetricsOverride", { width: w, height: h, deviceScaleFactor: 1, mobile: false });
  await sleep(600);
  for (const [name, act] of steps) {
    await act(); await sleep(900);
    const shot = await send("Page.captureScreenshot", { format: "jpeg", quality: 72 });
    if (!shot.result.data) { report.push(`${name} @ ${w}: no screenshot (window ${await ev("document.visibilityState")})`); continue; }
    writeFileSync(`${out}/${name}-${w}.jpg`, Buffer.from(shot.result.data, "base64"));
    const bad = await overflow(w);
    if (bad.length) report.push(`${name} @ ${w}: ${bad.join("; ")}`);
  }
  await press(".nav-row", "Home"); await sleep(200);
}
await send("Emulation.clearDeviceMetricsOverride");
console.log(report.length ? report.join("\n") : "nothing overflows");
ws.close();
