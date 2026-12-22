// node play.mjs [open]: starts a song in the running test app through its debugger port, then lets go of the port.
// open: also opens Now Playing. Used by measure.ps1, so the measurement is not carrying a debugger.
const page = (await (await fetch("http://127.0.0.1:9333/json")).json()).find((t) => t.type === "page");
const ws = new WebSocket(page.webSocketDebuggerUrl); await new Promise((r) => (ws.onopen = r));
let n = 0; const waiting = new Map();
ws.onmessage = (m) => { const d = JSON.parse(m.data); if (d.id) { waiting.get(d.id)?.(d); waiting.delete(d.id); } };
const ev = (js) => new Promise((r) => { waiting.set(++n, r); ws.send(JSON.stringify({ id: n, method: "Runtime.evaluate", params: { expression: js, awaitPromise: true, returnByValue: true } })); });
const inv = (c, a = {}) => ev(`window.__TAURI_INTERNALS__.invoke(${JSON.stringify(c)}, ${JSON.stringify(a)}).then(r => JSON.stringify(r), e => "ERR " + e)`).then((r) => r.result.result.value);
await ev(`localStorage.setItem("mero.onboarded","1")`);
if (await ev(`!!document.querySelector(".onboarding")`).then((r) => r.result.result.value)) { await ev(`location.reload()`); await new Promise((r) => setTimeout(r, 3000)); } // the first-run screen would sit over everything
const found = JSON.parse(await inv("search", { query: "Daft Punk Instant Crush", kind: "song" }));
const songs = found.map((i) => i.song).filter(Boolean).slice(0, 4);
await inv("set_volume", { volume: 0.02 });
await ev(`window.__TAURI_INTERNALS__.invoke("play", ${JSON.stringify({ songs, start: 0 })})`);
await new Promise((r) => setTimeout(r, 4000));
if (process.argv[2] === "open") await ev(`document.querySelector('.bar-song > button')?.click()`);
ws.close();
