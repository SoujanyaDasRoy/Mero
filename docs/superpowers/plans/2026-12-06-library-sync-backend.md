# Library Sync Backend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The share-site endpoints that the Windows app and phones use to keep one person's library in step: encrypted step logs per library, device pairing, and scheduled clean-up.

**Architecture:** Extends the existing Cloudflare Pages site (`docs/share-site/cloudflare`, `meroapp.pages.dev`). Libraries are ordered logs of opaque, client-encrypted blobs in D1, addressed by an id and guarded by a bearer token; both are derived on the device from the library key, which the site never sees. Pairing is a short-lived mailbox in D1 that carries one public key one way and one sealed box back. A separate small Worker with a daily cron deletes expired pairings, retired libraries and abandoned ones.

**Tech Stack:** Cloudflare Pages Functions (JavaScript, ES modules), D1, Workers cron; bash + curl test scripts run against `wrangler pages dev` locally, then a smoke run against the live site.

**Spec:** `docs/superpowers/specs/2026-12-06-desktop-and-library-sync-design.md` (sections "Library sync", "Linking a device (pairing)", "Unlinking", "Server").

## Global Constraints

- The site never receives the library key `K`, play history in clear text, or anything identifying a person. It stores only: library id, a SHA-256 of the access token, opaque blobs, sizes, times.
- Library id: 22 characters `[A-Za-z0-9_-]` (client computes `base64url(SHA-256("mero-lib-id" ‖ K))[0..22]`).
- Access token: 43 characters `[A-Za-z0-9_-]` (client computes `base64url(SHA-256("mero-lib-token" ‖ K))`), sent as `Authorization: Bearer <token>`. The site stores `sha256hex(token)`; every library call checks it. Wrong or missing token → `401 {"error":"unauthorised"}`, and the response says nothing else (not whether the library exists).
- Steps: at most **1,000 per request**; each blob at most **300 KB** decoded (base64 in JSON); request body at most **3 MB**, counted as it arrives (reuse `readBody`/`readJson`).
- `GET` pages steps **1,000** at a time with `more: true` when more remain (same as groups).
- Repeated `opId` in a library is skipped; any other clash fails loudly (`ON CONFLICT(id, op_id) DO NOTHING`, as in `_groups.js`).
- Pairing code: 8 characters from the existing `ALPHABET`, **expires 10 minutes** after creation, its box can be set **once**.
- Retired library (after a rekey) is deleted **30 days** after retirement. A library not read for **365 days** is deleted. `last_read` is written at most **once a day** per library.
- Rate limits per sender per hour via the existing `overLimit`: `libCreate: 10`, `libSteps: 600`, `pairCreate: 20`, `pairBox: 30`.
- Group playlist tables and endpoints are untouched; the clean-up job never touches `groups`/`steps`.
- Deploy: `wrangler pages deploy public --project-name meroapp --branch main` from `docs/share-site/cloudflare`. Commits end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Plan decision (not in the spec, which only says the site addresses a library by id): the separate bearer token, so an id that leaks (logs, screenshots) grants nothing.
- The **sync code** (spec: "Sync code") is the library key `K` written for people; devices derive id and token from it exactly as above, so it needs **no server change**. Nothing in this plan stores or receives a sync code.

## Review Focus

1. **A wrong, missing or other library's token** on every library route gets 401 with an identical body whether or not the library exists. Test: Task 2 checks "no token", "wrong token", "token of library A on library B", "unknown id" all return the same 401.
2. **A pairing code reused**: the second box gets 409; an expired code gets 404 for every route; a deleted code gets 404. Test: Task 3 checks each.
3. **A resend after a lost reply** (same `opId`) is skipped and `head` doesn't move. Test: Task 2 "repeat opId".
4. **A blob or body over the limit, including a chunked body**, gets 413 and stores nothing. Test: Task 2 "301 KB blob", "chunked 3.1 MB body".
5. **A retired library stays readable until its date, then disappears; the clean-up leaves group playlists alone.** Test: Task 4 runs the cron locally against seeded rows with past and future dates, and a group row that must survive.

---

### Task 1: Schema and shared helpers

**Files:**
- Create: `docs/share-site/cloudflare/migrate-002.sql`
- Modify: `docs/share-site/cloudflare/schema.sql` (append the same tables, for a fresh database)
- Create: `docs/share-site/cloudflare/functions/_library.js`
- Create: `docs/share-site/cloudflare/test-library.sh` (scaffold: `H`, helpers, cleanup trap, `fail`, ends with `echo "all library checks passed"`)

**Interfaces:**
- Produces (SQL):
  ```sql
  CREATE TABLE libraries (id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, head INTEGER NOT NULL DEFAULT 0,
                          created_at INTEGER NOT NULL, last_read INTEGER NOT NULL, retire_at INTEGER);
  CREATE TABLE lib_steps (id TEXT NOT NULL, seq INTEGER NOT NULL, op_id TEXT NOT NULL, blob TEXT NOT NULL,
                          at INTEGER NOT NULL, PRIMARY KEY (id, seq), UNIQUE (id, op_id));
  CREATE TABLE pairings (code TEXT PRIMARY KEY, pub TEXT NOT NULL, box TEXT, expires_at INTEGER NOT NULL);
  CREATE INDEX libraries_last_read ON libraries (last_read);
  CREATE INDEX libraries_retire ON libraries (retire_at);
  CREATE INDEX pairings_expiry ON pairings (expires_at);
  ```
  (`blob` holds the base64 text as sent; `at`, `created_at`, `last_read`, `retire_at`, `expires_at` are epoch ms.)
- Produces (JS, `_library.js`):
  - `export const LIB_ID = /^[A-Za-z0-9_-]{22}$/`, `TOKEN = /^[A-Za-z0-9_-]{43}$/`, `MAX_BLOB_BYTES = 300 * 1024`, `MAX_LIB_BODY = 3 * 1024 * 1024`, `PAIR_TTL_MS = 600_000`, `RETIRE_DAYS = 30`
  - `export async function sha256hex(text: string): Promise<string>`
  - `export async function authorise(env, request, id): Promise<{ row } | { error: Response }>`: checks `LIB_ID`, the bearer token's shape, and `sha256hex(token) === row.token_hash`; any failure returns `{ error: json({error:"unauthorised"}, 401) }`.
  - `export async function touchRead(env, id, row): Promise<void>`: updates `last_read` only when `Date.now() - row.last_read > 86_400_000`.
  - `export function blobBytes(b64: string): number` (decoded size without decoding: `floor(len*3/4) - padding`).
  - `LIMITS` in `_groups.js` gains `libCreate: 10, libSteps: 600, pairCreate: 20, pairBox: 30` (one object, one place).

- [ ] **Step 1: Write `migrate-002.sql` and append the tables to `schema.sql`.**
- [ ] **Step 2: Apply locally and check.** Run: `wrangler d1 execute mero --local --file schema.sql && wrangler d1 execute mero --local --command "SELECT name FROM sqlite_master WHERE type='table'"`. Expected: lists `groups, steps, limits, libraries, lib_steps, pairings`.
- [ ] **Step 3: Write `_library.js`** with the exports above.
- [ ] **Step 4: Write the `test-library.sh` scaffold.** `H` defaults to `http://localhost:8788`; `ID`/`TOKEN` come from a helper `newlib()` that derives them from a random key with `openssl dgst -sha256 -binary | base64 | tr '+/' '-_' | tr -d '='` exactly as the client will (so the script also documents the derivation). Run it against `wrangler pages dev public --d1 DB=mero --kv SHARES` (local persistence): Expected: prints `all library checks passed` (no checks yet).
- [ ] **Step 5: Commit** `feat(share-site): library sync schema and helpers`.

---

### Task 2: Library endpoints

**Files:**
- Create: `functions/api/lib.js` (POST create)
- Create: `functions/api/lib/[id].js` (GET steps, DELETE library)
- Create: `functions/api/lib/[id]/steps.js` (POST steps)
- Create: `functions/api/lib/[id]/retire.js` (POST retire)
- Modify: `test-library.sh`

**Interfaces:**
- Consumes: Task 1 helpers; `readJson`, `overLimit`, `busy`, `json` from `_groups.js`/`_lib.js`.
- Produces (all `application/json`, `cache-control: no-store`):
  - `POST /api/lib` with `Authorization: Bearer <token>`, body `{ "id": "<22>" }` → `201 {"head":0}`; `409 {"error":"exists"}` if the id exists; `400` bad shape; `429` over `libCreate`.
  - `GET /api/lib/<id>?since=<n>` → `200 {"head":n, "retireAt":ms|null, "steps":[{"seq":n,"blob":"<b64>"}], "more"?:true}`; touches `last_read`.
  - `POST /api/lib/<id>/steps` body `{"steps":[{"opId":"<1..64 [A-Za-z0-9_-]>","blob":"<b64>"}]}` (1..1,000) → `200 {"head":n}`; `413` blob > 300 KB or body > 3 MB; `400` bad shape; `429` over `libSteps`.
  - `POST /api/lib/<id>/retire` → `200 {"retireAt": now + 30 days}` (idempotent: keeps the earlier date if already set).
  - `DELETE /api/lib/<id>` → `204`; deletes the row and its steps in one batch.
  - Every route: bad/missing/wrong token or unknown id → `401 {"error":"unauthorised"}` (identical).

- [ ] **Step 1: Write the failing checks in `test-library.sh`:**
  1. create → 201 head 0; create again → 409
  2. append 2 steps (`o1`,`o2`) → head 2; `GET since=0` → seq 1,2 with the same blobs, no `more`
  3. **repeat opId** `o1` → head still 2
  4. `GET since=1` → only seq 2
  5. **401 sameness**: no token, wrong token, library A's token on library B, unknown id: all `401` and byte-identical bodies
  6. **413**: a 301 KB blob; a 3.1 MB body sent with `Transfer-Encoding: chunked`; afterwards head unchanged
  7. 400: 1,001 steps; opId with `/`; blob not base64
  8. paging: 1,500 small steps in two posts → `since=0` returns 1,000 and `more:true`; `since=1000` returns 500
  9. retire → `retireAt` ≈ now + 30 days (±1 min); retire again → same value; GET still 200 and shows `retireAt`
  10. DELETE → 204; then GET → 401
- [ ] **Step 2: Run, expect FAIL** (`bash test-library.sh` against local dev: first check fails with 404/405).
- [ ] **Step 3: Implement the four route files.** Appending reuses the `INSERT … SELECT … FROM json_each(?) … WHERE true ON CONFLICT(id, op_id) DO NOTHING` shape from `_groups.js` `appendSteps`, adapted to `lib_steps`/`libraries` (copy, don't generalise: the two tables differ in columns). Rate-limit check happens after auth and size checks, as in the group routes.
- [ ] **Step 4: Run, expect PASS.** Expected: `all library checks passed`.
- [ ] **Step 5: Commit** `feat(share-site): library step log with token auth`.

---

### Task 3: Pairing endpoints and the link page

**Files:**
- Create: `functions/api/pair.js` (POST create)
- Create: `functions/api/pair/[code].js` (GET, DELETE)
- Create: `functions/api/pair/[code]/box.js` (PUT box)
- Create: `functions/link/[code].js` (HTML page)
- Modify: `test-library.sh`

**Interfaces:**
- Produces:
  - `POST /api/pair` body `{"pub":"<base64url, 65-byte uncompressed P-256 point, 87 chars>"}` → `201 {"code":"<8>","expiresAt":ms}`; `400` bad pub; `429` over `pairCreate`.
  - `GET /api/pair/<code>` → `200 {"pub":"…","box":"…"|null,"expiresAt":ms}`; `404` unknown or expired.
  - `PUT /api/pair/<code>/box` body `{"box":"<base64url, ≤ 512 chars>"}` → `204`; `409` if a box is already set; `404` unknown/expired; `429` over `pairBox`.
  - `DELETE /api/pair/<code>` → `204` (idempotent).
  - `GET /link/<code>` → HTML via `page()`: title "Link a device to Mero", line "Open this on the phone that has your Mero library (Mero 1.16 or newer)."; no OG image beyond the logo; `noindex` (already in `page()`). Mero on the phone intercepts this URL via App Links (app plan, not here).
- Expiry is checked on every read (`expires_at < Date.now()` → 404) so correctness doesn't depend on the cron.

- [ ] **Step 1: Write the failing checks:** create (pub = 87-char base64url of 65 bytes starting `0x04`) → 201, code 8 chars, expiry ≈ +10 min; GET → pub echoed, box null; PUT box → 204; GET → box set; **PUT box again → 409**; DELETE → 204; GET → 404; bad pub (64 bytes) → 400; box of 600 chars → 400; **expired**: create, then `wrangler d1 execute mero --local --command "UPDATE pairings SET expires_at = 0 WHERE code='…'"`, then GET/PUT → 404; `GET /link/<code>` → 200 and contains "Link a device to Mero".
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement the routes and the page.**
- [ ] **Step 4: Run, expect PASS** (`all library checks passed`, Task 2 checks still green).
- [ ] **Step 5: Commit** `feat(share-site): device pairing mailbox and link page`.

---

### Task 4: Scheduled clean-up Worker

**Files:**
- Create: `docs/share-site/cleanup/wrangler.toml` (name `meroapp-cleanup`, `main = "src/index.js"`, `[triggers] crons = ["17 3 * * *"]`, same D1 binding `DB` → database `mero`)
- Create: `docs/share-site/cleanup/src/index.js`
- Create: `docs/share-site/cleanup/test-cleanup.sh`

**Interfaces:**
- Produces: `export default { async scheduled(event, env, ctx) }` running one `env.DB.batch` of:
  - `DELETE FROM pairings WHERE expires_at < :now`
  - `DELETE FROM lib_steps WHERE id IN (SELECT id FROM libraries WHERE (retire_at IS NOT NULL AND retire_at < :now) OR last_read < :now - 365 days)` and the matching `DELETE FROM libraries …`
  - `DELETE FROM limits WHERE hour < :hourNow - 1`
  - Nothing touching `groups` or `steps`.

- [ ] **Step 1: Write `test-cleanup.sh`:** against local D1 (`--local`, same persistence dir as the Pages dev server, `--persist-to ../cloudflare/.wrangler/state`): seed a pairing expired 1 ms ago and one expiring in 5 min; libraries `retired_past` (retire_at = now−1), `retired_future` (now + 1 day), `stale` (last_read = now − 366 days), `fresh` (last_read = now), each with 2 steps; one group with 1 step. Trigger with `wrangler dev --test-scheduled` and `curl "http://localhost:8787/__scheduled?cron=17+3+*+*+*"`. Assert with `wrangler d1 execute --local`: only the future pairing, `retired_future` and `fresh` (and their steps) remain; the group and its step remain.
- [ ] **Step 2: Run, expect FAIL** (no Worker yet).
- [ ] **Step 3: Implement `src/index.js`.**
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat(share-site): daily clean-up of pairings and retired or abandoned libraries`.

---

### Task 5: Deploy, live smoke test, docs

**Files:**
- Modify: `docs/share-site/cloudflare/README.md` (routes table, `migrate-002.sql`, local dev command, test scripts)
- Create: `docs/share-site/cleanup/README.md` (what it deletes and when; deploy command)
- Modify: `SECURITY.md` ("What Mero's share site stores": library data is end-to-end encrypted ciphertext the site can't read; the access token is stored only as a hash; pairing mailboxes expire in 10 minutes; libraries unread for a year and retired ones after 30 days are deleted)

- [ ] **Step 1: Apply the migration to the live database.** Run: `wrangler d1 execute mero --remote -y --file migrate-002.sql`. Expected: "Executed 6 queries" (3 tables, 3 indexes).
- [ ] **Step 2: Deploy both.** Run: `wrangler pages deploy public --project-name meroapp --branch main` (from `cloudflare/`) and `wrangler deploy` (from `cleanup/`). Expected: "Deployment complete" and the Worker listing its cron `17 3 * * *`.
- [ ] **Step 3: Live smoke.** Run: `H=https://meroapp.pages.dev bash test-library.sh` (skips check 8's 1,500 steps when `H` is not localhost, to keep live writes small) and `bash test-groups.sh`. Expected: both print their "all … checks passed"; afterwards `SELECT COUNT(*) FROM libraries` and `FROM pairings` on the live database are 0 (the script's cleanup trap deleted what it made).
- [ ] **Step 4: Write the docs above.**
- [ ] **Step 5: Commit and push** `docs(share-site): library sync backend` and `git push origin main`.
