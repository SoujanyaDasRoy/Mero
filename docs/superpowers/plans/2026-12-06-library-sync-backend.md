# Mero ID and Library Sync Backend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The share-site endpoints behind Mero ID and library sync: accounts with a PIN and a lock, sessions, an encrypted newest-per-slot item store, and "Log in with your phone".

**Architecture:** Extends the Cloudflare Pages site in `docs/share-site/cloudflare` (`meroapp.pages.dev`), same D1 database `mero`. The site is crypto-blind except for one secret, `PEPPER`, which it uses to HMAC auth keys and to seal each account's PIN-locked recovery code at rest. Library items are opaque blobs under opaque slot names; writing a slot replaces it and gives it the account's next sequence number, so devices pull "everything after N". No scheduled job: expired login requests are deleted when the next one is made.

**Tech Stack:** Cloudflare Pages Functions (JavaScript ES modules, Web Crypto), D1; bash + curl test script run against `wrangler pages dev`, then against the live site.

**Spec:** `docs/superpowers/specs/2026-12-06-desktop-and-library-sync-design.md` (sections "Library sync" and "Server").

## Global Constraints

- The site never receives the recovery code `R`, a PIN, or any library content in clear text. It receives: usernames, 32-byte auth keys / proofs as 43-char base64url, PIN-locked `R` (opaque, ≤ 200 chars), session token **hashes** at creation, session tokens as `Authorization: Bearer` afterwards, opaque blobs, slot names, device names.
- Stored: `accounts.auth = hex(HMAC-SHA256(pepperKey("mero-auth"), authKey))`; `accounts.wrapped = base64url(nonce12 ‖ AES-256-GCM(pepperKey("mero-wrap"), wrapped, aad = username))`; `accounts.proof = hex(SHA-256(proof))`; `sessions.hash = hex(SHA-256(token))`. `pepperKey(label)` = the 32 bytes of `HMAC-SHA256(base64decode(env.PEPPER), label)`. Missing `PEPPER` must throw (500), never fall back.
- Hash and HMAC comparisons use `crypto.subtle.timingSafeEqual` on equal-length encodings.
- Username: lower-cased, then `/^[a-z0-9_.]{3,20}$/`. Device name: trimmed, control characters removed, ≤ 40 chars, `"Device"` if empty.
- Lock: every login try is counted **before** the auth key is checked, in one `UPDATE … WHERE locked_until <= now RETURNING`. Each 10th counted try sets `locked_until = now + min(2^min(tries/10 − 1, 8), 168) hours`. A correct auth key sets `fails = 0, locked_until = 0`. So does a successful PIN change.
- Library: ≤ **1,000 items** and ≤ **1,000,000 bytes** of body per POST (counted as it arrives, `readBody`); blob ≤ **400,000** base64url chars; GET pages stop at 1,000 items or 1,000,000 blob chars. These keep one bound JSON parameter under D1's 2,000,000-byte limit and the parse inside the free plan's CPU budget.
- Daily write budget: D1 free allows 100,000 rows written per day **site-wide**, and queries fail until 00:00 UTC once it is exceeded (groups and share links included). Each item write costs about 2 rows (table + seq index). So: at most **10,000 items per account** and **30,000 items site-wide** per UTC day (table `budget`), both answered `429 {"error":"quota","retryAt":<next 00:00 UTC ms>}`, and no per-request rate-limit write on authenticated routes. Release day is the risk: every friend's updated phone moves its library in at once.
- Per-sender hourly limits (existing `overLimit`, unauthenticated routes only): `idCreate: 20`, `idLogin: 60`, `idPin: 20`, `loginCreate: 20`.
- Login request: code from `newCode()` (8 chars), `expires = now + 10 min`; approval sets `expires = now + 5 min` so the PC can collect after a lost reply. PC public key: 65-byte uncompressed P-256 point as base64url, `/^B[A-Za-z0-9_-]{86}$/`. Sealed `R` ≤ 300 chars base64url.
- Authenticated routes answer a missing, malformed, unknown or deleted token with an identical `401 {"error":"unauthorised"}`. All JSON responses use the existing `json()` (no-store).
- Group playlist tables and routes are untouched.
- Deploy: `wrangler pages deploy public --project-name meroapp --branch main` from `docs/share-site/cloudflare`. Commits end with the session's `Co-Authored-By` trailer.

## Review Focus

1. **Parallel PIN guesses**: 20 wrong logins sent at once must yield exactly 9 `401` and 11 `429`, never more than 10 checked tries. Test: Task 2 check "parallel guesses".
2. **A lock after hundreds of tries** must still be 168 hours, not 0 (SQLite `1 << 64` is 0). Test: Task 2 local check with `fails = 639`.
3. **Retries after a lost reply**: the same sign-up twice → both 201, one session; the same item twice → head unchanged; the login result read twice → same sealed `R`. Tests: Tasks 2, 3, 4.
4. **A body over 1 MB, sent chunked**, gets 413 and stores nothing; a body just under 1 MB succeeds on the live site (CPU budget). Tests: Task 3 local, Task 5 live.
5. **Another account's token** can't read, write, see devices or approve for someone else's account; a deleted account's tokens are dead and its username can be taken again. Tests: Tasks 2, 3.

---

### Task 1: Schema, helpers, local setup

**Files:**
- Create: `docs/share-site/cloudflare/migrate-002.sql`
- Modify: `docs/share-site/cloudflare/schema.sql` (append the same statements)
- Modify: `docs/share-site/cloudflare/.gitignore` (add `.dev.vars`)
- Create: `docs/share-site/cloudflare/functions/_id.js`
- Modify: `docs/share-site/cloudflare/functions/_groups.js` (`LIMITS` gains `idCreate: 20, idLogin: 60, idPin: 20, loginCreate: 20`)
- Create: `docs/share-site/cloudflare/test-id.py` (scaffold)

**Interfaces:**
- Produces (SQL):
  ```sql
  CREATE TABLE IF NOT EXISTS accounts (
    id INTEGER PRIMARY KEY, username TEXT UNIQUE, auth TEXT, wrapped TEXT, proof TEXT NOT NULL UNIQUE,
    fails INTEGER NOT NULL DEFAULT 0, locked_until INTEGER NOT NULL DEFAULT 0,
    day INTEGER NOT NULL DEFAULT 0, day_items INTEGER NOT NULL DEFAULT 0);
  CREATE TABLE IF NOT EXISTS sessions (
    id INTEGER PRIMARY KEY, hash TEXT NOT NULL UNIQUE, account INTEGER NOT NULL,
    name TEXT NOT NULL, seen INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS lib_items (
    account INTEGER NOT NULL, slot TEXT NOT NULL, seq INTEGER NOT NULL, op TEXT NOT NULL, blob TEXT NOT NULL,
    PRIMARY KEY (account, slot)) WITHOUT ROWID;
  CREATE UNIQUE INDEX IF NOT EXISTS lib_items_seq ON lib_items (account, seq);
  CREATE TABLE IF NOT EXISTS budget (day INTEGER PRIMARY KEY, items INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS login_requests (
    code TEXT PRIMARY KEY, token TEXT NOT NULL, pub TEXT NOT NULL, name TEXT NOT NULL,
    expires INTEGER NOT NULL, account INTEGER, sealed TEXT);
  ```
  `username`, `auth`, `wrapped` stay NULL until the person picks a username and PIN: an updated phone makes its Mero ID on its own. No index on `sessions.account` or `login_requests.expires`: both tables stay tiny, and every index is a row write.
- Produces (JS, `_id.js`):
  - `USERNAME`, `KEY = /^[A-Za-z0-9_-]{43}$/`, `HASH = /^[0-9a-f]{64}$/`, `SLOT = /^[A-Za-z0-9_-]{22}$/`, `B64URL = /^[A-Za-z0-9_-]+$/`, `PUB`, `MAX_WRAPPED = 200`, `MAX_SEALED = 300`, `MAX_BLOB = 400_000`, `MAX_ITEMS = 1000`, `MAX_LIB_BODY = 1_000_000`, `PAGE_CHARS = 1_000_000`, `DAY_ITEMS = 10_000`, `SITE_DAY_ITEMS = 30_000`, `MAX_ID_BODY = 4096`
  - `normUser(raw: unknown): string | null` (lower-case + `USERNAME`)
  - `deviceName(raw: unknown): string`
  - `sha256hex(text: string): Promise<string>`
  - `sameHex(a: string, b: string): boolean` (timingSafeEqual; false on length mismatch)
  - `pepperAuth(env, authKey: string): Promise<string>`
  - `seal(env, username: string, wrapped: string): Promise<string>` / `unseal(env, username: string, sealed: string): Promise<string>`
  - `authed(env, request): Promise<{ s: { id, account, username, day, day_items } } | { error: Response }>`: one `SELECT … FROM sessions JOIN accounts` by `sha256hex(bearer)`; updates `sessions.seen` only if it is more than a day old.
  - `unauthorised(): Response`

- [ ] **Step 1: Write `migrate-002.sql`** (header comment: how to run it, as `migrate-001.sql` does) and append it to `schema.sql`.
- [ ] **Step 2: Apply locally.** Run (in `docs/share-site/cloudflare`): `wrangler d1 execute mero --local --file schema.sql && wrangler d1 execute mero --local --command "SELECT name FROM sqlite_master WHERE type IN ('table','index') ORDER BY name"`. Expected: lists `accounts, lib_items, lib_items_seq, login_requests, sessions` alongside the group tables.
- [ ] **Step 3: Write `_id.js`** and extend `LIMITS`.
- [ ] **Step 4: Write `.dev.vars`** with `PEPPER=<openssl rand -base64 32>` and `LIMIT_SALT=dev` (local only; gitignored).
- [ ] **Step 5: Write the `test-id.py` scaffold**, modelled on `test-groups.sh`: `H` defaults to `http://localhost:8788`; `LOCAL=1` when `H` is localhost (then it first runs `wrangler d1 execute mero --local --command "DELETE FROM limits"`); helpers `rand` (32 random bytes → base64url, 43 chars), `hash` (`sha256sum` hex of a string), `post`/`get`/`del` taking an optional bearer token, `status`/`body`/`field`, `fail`; a cleanup trap that sends `DELETE /api/id` with every token in `$TOKENS` (works live, no wrangler needed); ends with `echo "all id checks passed"`. Run against `wrangler pages dev public` (second terminal). Expected: `all id checks passed`.
- [ ] **Step 6: Commit** `feat(share-site): Mero ID schema and helpers`.

---

### Task 2: Accounts, login, PIN, sessions

**Files:**
- Create: `functions/api/id.js` (POST sign up, GET me, DELETE account)
- Create: `functions/api/id/login.js` (POST)
- Create: `functions/api/id/pin.js` (POST)
- Create: `functions/api/id/sessions.js` (DELETE all but this one)
- Create: `functions/api/id/sessions/[id].js` (DELETE one)
- Modify: `test-id.py`

**Interfaces:**
- Consumes: Task 1 `_id.js`; `readJson`, `overLimit`, `busy` (`_groups.js`); `json` (`_lib.js`).
- Produces:
  - `POST /api/id` `{proof, session, name}` (`session` = `HASH`) → `201 {"username": string|null}`. Makes the account if no account has `SHA-256(proof)`, then adds the session (`ON CONFLICT(hash) DO NOTHING`). The same call is sign-up (an updated phone, silently), a retried sign-up, and "log in with the recovery code". `400 {"error":"bad"}`; `429` over `idCreate`.
  - `POST /api/id/login` `{username, auth, session, name}` → `200 {"wrapped"}` (unsealed, as the device sent it at sign-up or PIN change); `401 {"error":"wrong","left":n}` (no `left` for an unknown username); `429 {"error":"locked","retryAt":ms}`; `429 busy` over `idLogin`.
  - `POST /api/id/pin` `{proof, username, auth, wrapped}` → `204`: finds the account by `SHA-256(proof)`, sets username (normalised), auth, wrapped, `fails = 0, locked_until = 0`. Covers choosing a username and PIN, changing the PIN, renaming, and a forgotten PIN. `409 {"error":"taken"}` if another account has the username; `401 {"error":"wrong"}` for an unknown proof; `429` over `idPin`.
  - `GET /api/id` (bearer) → `200 {"username", "sessions":[{"id","name","seen","current"}]}`.
  - `DELETE /api/id/sessions/<id>` → `204`, only a session of the caller's account (else `404`); `DELETE /api/id/sessions` → `204`, deletes all the account's sessions but the caller's.
  - `DELETE /api/id` → `204`; one batch deleting `lib_items`, `login_requests` (by `account`), `sessions` and the `accounts` row.
- Login, in this order: `readJson`, `overLimit(idLogin)`, then the reserving update; `fails` and `locked_until` on the right of `SET` are the old values:
  ```sql
  UPDATE accounts SET fails = fails + 1,
    locked_until = CASE WHEN (fails + 1) % 10 = 0
      THEN ?2 + MIN(1 << MIN((fails + 1) / 10 - 1, 8), 168) * 3600000 ELSE locked_until END
  WHERE username = ?1 AND locked_until <= ?2
  RETURNING id, auth, wrapped, fails, locked_until
  ```
  No row → `SELECT locked_until` for the username: future → `429 locked`, else `401 wrong`. Row and `sameHex(pepperAuth(auth), row.auth)` → batch `UPDATE accounts SET fails = 0, locked_until = 0` + `INSERT INTO sessions … ON CONFLICT(hash) DO NOTHING`, reply with `unseal(row.wrapped)`. Row but wrong → `locked_until > now` ? `429 locked` : `401 {left: 10 - fails % 10}`.

- [ ] **Step 1: Write the failing checks in `test-id.py`:**
  1. sign up with a new proof → 201, `username` null; same body again → 201 and `GET /api/id` lists **one** session; same proof with a new `session` → 201 and two sessions (recovery-code login)
  2. bad → 400: proof 42 chars; `session` not hex. `POST /api/id/pin` with username `ab`, `a b`, `ünï`, `auth` 42 chars, `wrapped` 201 chars → 400; with `Test.<random 6>` → 204; a second account taking the same name → 409
  3. log in with the username upper-cased and the right auth → 200, `wrapped` equals what was sent; the new token works on `GET /api/id` (two sessions, one `current: true`, names as sent)
  4. wrong auth → 401 `left` 9; unknown username → 401 without `left`
  5. 8 more wrong → `left` 1; 10th wrong → 429 `locked`, `retryAt` within ±1 min of now + 1 h; right auth now → 429 (locked)
  6. `POST /api/id/pin` with a wrong proof → 401; with the right proof + new auth + new wrapped → 204; login with the **old** auth → 401 `left` 9 (lock cleared); with the new auth → 200 and the new `wrapped`
  7. **parallel guesses**: a fresh account, 20 wrong logins in the background at once (`&` + `wait`, each status to a file) → exactly 9 × `401` and 11 × `429`
  8. LOCAL only: `UPDATE accounts SET fails = 19` → one wrong try → `retryAt` ≈ now + 2 h; `fails = 639, locked_until = 0` → one wrong try → `retryAt` ≈ now + 168 h
  9. sessions: account A deletes one of B's session ids → 404; A `DELETE /api/id/sessions` → A's other token gets 401, A's current one still 200
  10. **401 sameness**: no header, `Bearer x`, a random 43-char token, a deleted session's token → byte-identical 401 bodies on `GET /api/id`
  11. `DELETE /api/id` → 204; its tokens → 401; signing up the same username again → 201
- [ ] **Step 2: Run, expect FAIL** (first check gets 404/405).
- [ ] **Step 3: Implement the five route files.**
- [ ] **Step 4: Run, expect PASS** (`all id checks passed`).
- [ ] **Step 5: Commit** `feat(share-site): Mero ID accounts, PIN lock and sessions`.

---

### Task 3: Library items

**Files:**
- Create: `functions/api/lib.js` (GET, POST)
- Modify: `test-id.py`

**Interfaces:**
- Consumes: `authed`, constants (Task 1); `readBody` (`_groups.js`).
- Produces:
  - `POST /api/lib` (bearer) `{"items":[{"slot","op","blob"}]}` (1..1,000; `slot` = `SLOT`, `op` = `/^[A-Za-z0-9_-]{1,64}$/`, `blob` = `B64URL` and ≤ `MAX_BLOB`) → `200 {"head"}`; `413` body > 1 MB; `400 {"error":"bad items"}`; `429 quota`.
  - `GET /api/lib?since=<n>` (bearer) → `200 {"head", "items":[{"seq","blob"}]}`, oldest first. The device repeats with `since` = the last `seq` until it reaches `head`. No `slot` in the reply: the blob names its own kind and key.
- Order in POST: `authed`, `readBody(MAX_LIB_BODY)`, parse and validate, quota check from `s.day`/`s.day_items` (UTC day = `floor(now / 86_400_000)`), then one batch:
  ```sql
  INSERT INTO lib_items (account, slot, seq, op, blob)
  SELECT ?1, json_extract(j.value, '$.slot'), base.m + j.key + 1, json_extract(j.value, '$.op'), json_extract(j.value, '$.blob')
  FROM json_each(?2) AS j, (SELECT COALESCE(MAX(seq), 0) AS m FROM lib_items WHERE account = ?1) AS base
  WHERE true
  ON CONFLICT(account, slot) DO UPDATE SET seq = excluded.seq, op = excluded.op, blob = excluded.blob
  WHERE lib_items.op <> excluded.op;
  UPDATE accounts SET day_items = CASE WHEN day = ?3 THEN day_items + ?4 ELSE ?4 END, day = ?3 WHERE id = ?1;
  SELECT COALESCE(MAX(seq), 0) AS head FROM lib_items WHERE account = ?1;
  ```
  `?2` is `JSON.stringify` of the validated items (never the raw body). Add `// ponytail:` above the upsert: a retry whose first try landed *and* was overwritten by another device before the retry arrives puts the older value back; fixing that needs conditional writes (send the last-seen seq), add if it is ever seen.
- GET:
  ```sql
  SELECT seq, blob FROM (
    SELECT seq, blob, SUM(length(blob)) OVER (ORDER BY seq) AS run
    FROM (SELECT seq, blob FROM lib_items WHERE account = ?1 AND seq > ?2 ORDER BY seq LIMIT 1000))
  WHERE run <= 1000000
  ```
  plus the head query, in one batch. A page always holds at least one item, because `MAX_BLOB` < `PAGE_CHARS`.

- [ ] **Step 1: Write the failing checks:**
  1. post `s1`,`s2` (ops `o1`,`o2`) → head 2; `GET since=0` → seq 1 and 2 with the blobs sent
  2. rewrite `s1` with op `o3` → head 3; `since=0` → **two** items: seq 2 (`s2`) and seq 3 (new `s1` blob); `since=2` → only seq 3
  3. **retry**: `s1` again with op `o3` → head 3
  4. one batch with `s4` twice (ops `o4`,`o5`) → `since=3` returns one item, the `o5` blob
  5. account B: `GET since=0` → head 0, no items; B's posts don't move A's head
  6. 400: 1,001 items; slot of 21 chars; op `a/b`; blob with `+`; empty blob; blob of 400,001 chars
  7. 413: a 1,000,100-byte body sent with `Transfer-Encoding: chunked` → 413, head unchanged
  8. paging by size: three items of 400,000 chars (two posts) → `since=<head before>` returns 2, the next call returns 1
  9. LOCAL only: paging by count: 1,500 tiny items → 1,000 then 500
  10. LOCAL only: `UPDATE accounts SET day = <today>, day_items = 9999` → post 2 items → `429 quota`, `retryAt` = next 00:00 UTC; post 1 → 200
  11. no/wrong token on GET and POST → the identical 401
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement `functions/api/lib.js`.**
- [ ] **Step 4: Run, expect PASS** (Task 2 checks still green).
- [ ] **Step 5: Commit** `feat(share-site): encrypted library items, newest per slot`.

---

### Task 4: Log in with your phone

**Files:**
- Create: `functions/api/login.js` (POST, the PC)
- Create: `functions/api/login/[code].js` (GET, the phone)
- Create: `functions/api/login/[code]/approve.js` (POST, the phone)
- Create: `functions/api/login/[code]/result.js` (GET, the PC)
- Create: `functions/login/[code].js` (HTML page)
- Modify: `test-id.py`

**Interfaces:**
- Consumes: `CODE`, `newCode`, `page`, `json` (`_lib.js`); `authed`, `PUB`, `HASH`, `deviceName`, `sha256hex` (Task 1); `overLimit` (`_groups.js`).
- Produces:
  - `POST /api/login` `{pub, token, name}` (`token` = `HASH` of the PC's future session token) → `201 {"code","expires"}`; `400`; `429` over `loginCreate`. One batch: `DELETE FROM login_requests WHERE expires <= now`, then the insert. (A code clash fails the insert with 500 and the PC retries: `ponytail:` 57⁸ codes, not worth a loop.)
  - `GET /api/login/<code>` (phone's bearer) → `200 {"name","pub"}` while not approved and not expired; else `404 {"error":"gone"}`.
  - `POST /api/login/<code>/approve` (phone's bearer) `{sealed}` → `204`; `404 gone` if unknown, expired or already approved. One batch:
    ```sql
    UPDATE login_requests SET account = ?2, sealed = ?3, expires = ?4 + 300000
      WHERE code = ?1 AND sealed IS NULL AND expires > ?4;
    INSERT INTO sessions (hash, account, name, seen)
      SELECT token, account, name, ?4 FROM login_requests WHERE code = ?1 AND account = ?2 AND sealed = ?3
      ON CONFLICT(hash) DO NOTHING;
    ```
    `204` only if the update changed one row.
  - `GET /api/login/<code>/result` with `Authorization: Bearer <the PC's token>` → `200 {"status":"waiting"}` or `200 {"sealed","username"}` (readable again until `expires`); `404 gone` when the code is unknown, expired or the token's hash doesn't match.
  - `GET /login/<code>` → `page()` with title "Log in to Mero", heading "Approve this login on your phone", line `Open Mero on your phone, go to Settings → Mero ID → Approve a login, and enter ${code}.`; a code failing `CODE` gets the same page without the code.

- [ ] **Step 1: Write the failing checks:** a valid `pub` is `B` + 86 base64url chars.
  1. PC creates → 201, code 8 chars, `expires` ≈ now + 10 min; result with its token → `waiting`; with another token → 404
  2. details without a bearer → 401; with the phone's → `name` (as sent, trimmed) and `pub`
  3. approve → 204; approve again → 404; details now → 404
  4. result → `sealed` and the phone account's `username`; **again** → same body
  5. the PC's token on `GET /api/id` → 200, same `username`, a session named as the PC sent
  6. 400: `pub` of 86 chars; `pub` starting `A`; `token` not hex; `sealed` of 301 chars
  7. LOCAL only: create X, `UPDATE login_requests SET expires = 0 WHERE code = 'X'` → details, approve and result all 404; creating Y deletes X's row (`SELECT COUNT(*) … WHERE code='X'` → 0)
  8. `GET /login/<code>` → 200, contains the code and "Approve a login"
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement the five route files.**
- [ ] **Step 4: Run, expect PASS** (all earlier checks still green).
- [ ] **Step 5: Commit** `feat(share-site): log in with your phone`.

---

### Task 5: Deploy, live checks, docs

**Files:**
- Modify: `docs/share-site/cloudflare/README.md` (routes, `migrate-002.sql`, `PEPPER`, `.dev.vars`, `test-id.py`)
- Modify: `SECURITY.md` ("What Mero's share site stores")

- [ ] **Step 1: The user creates the secret.** They generate it (`openssl rand -base64 32`), **save it in their password manager first**, then run `wrangler pages secret put PEPPER --project-name meroapp`. (If it is ever lost: logged-in devices keep working; everyone else gets in by phone approval or recovery code, which re-locks under the new secret.)
- [ ] **Step 2: Migrate.** Run: `wrangler d1 execute mero --remote -y --file migrate-002.sql`. Expected: success, then `SELECT name FROM sqlite_master WHERE type='table'` lists the four new tables.
- [ ] **Step 3: Deploy.** Run: `wrangler pages deploy public --project-name meroapp --branch main`. Expected: "Deployment complete".
- [ ] **Step 4: Live checks.** Run: `H=https://meroapp.pages.dev bash test-id.py` then `bash test-groups.sh`. Expected: `all id checks passed` and the group script's pass line. Also post one 999,000-byte body of items live → 200 (CPU budget). Afterwards `SELECT COUNT(*) FROM accounts` and `FROM lib_items` on the live database are 0 (the trap deleted the test accounts). One live run makes about 40 login tries and 6 sign-ups from one address, so a second live run within the hour hits `idLogin`/`idCreate`: wait, don't raise the limits.
- [ ] **Step 5: Docs.** README: the route table above, local dev (`.dev.vars`, `wrangler d1 execute mero --local --file schema.sql`, `wrangler pages dev public`), the 10,000-items/day quota and why. SECURITY.md: a Mero ID is a username and PIN or password; the site stores a peppered hash of a key derived from the PIN, never the PIN; the library is end-to-end encrypted, the site sees only slot names, sizes, times and counts; session tokens are stored only as hashes; login requests expire in 10 minutes and the code's key part never reaches the site.
- [ ] **Step 6: Commit** `docs(share-site): Mero ID and library sync backend`. Push only when the user asks.
