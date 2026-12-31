# Mero ID and library sync: wire format

The phone (Kotlin, `app/.../data/sync/`) and the Windows app (C#) must produce and read exactly the same
bytes. This file is the contract. The server (`docs/share-site/cloudflare/`) sees none of the readable
content: only opaque slots and encrypted blobs.

All "b64url" below is base64url (RFC 4648 §5) **without padding**. All text is UTF-8.

## 1. The recovery code R

24 characters from `ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789` (57 symbols), drawn unbiased:
take a random byte, discard it if ≥ 228 (256 − 256 mod 57), else `ALPHABET[byte mod 57]`.
It is made on a phone and never leaves a device except sealed (§5) or inside Mero's own backup file.

## 2. Keys from R

```
hkdf(ikm, info) = HMAC-SHA256( HMAC-SHA256(32 zero bytes, ikm), utf8(info) || 0x01 )   // one 32-byte block
ikm             = utf8(R)

encKey  = hkdf(R, "mero-enc")      // AES-256-GCM key for blobs
slotKey = hkdf(R, "mero-slot")     // HMAC key for slot names
proof   = b64url(hkdf(R, "mero-proof"))   // sent to the site to prove R is known; the site stores SHA-256 of it
```

`slot(kind, key) = b64url(HMAC-SHA256(slotKey, utf8(kind + "\n" + key)))` truncated to its first 22 chars.

**AES-GCM everywhere:** output = `nonce(12 random bytes) || ciphertext || tag(16)`; 128-bit tag.
`blob = b64url(AES-GCM(encKey, utf8(itemJson)))`, no AAD.

## 3. Items

Plain JSON before sealing: `{"k":kind,"key":key,"v":value|null,"at":epochMillis}`. `v` null = deleted
(tombstone). The newest item per slot wins; `at` is informational.

| kind | key | v |
|---|---|---|
| `like` | videoId | `{"t","a","al","d","th","at"}` song title/artist/album/duration seconds/thumbnail url\|null/liked-at ms |
| `dl` | videoId | song object as in `like` (without `at`): "this song is downloaded here" |
| `pl.meta` | playlistId | `{"name","desc"\|null,"created","group"\|null}` |
| `pl.song` | `playlistId + "\n" + videoId` | song object + `"pos"` (int position) |
| `pl.cover` | playlistId | `{"jpeg": b64url(jpeg bytes)}` |
| `smart` | smartPlaylistId | `{"name","rule","min","artist","created"}` |
| `plays` | `deviceId + "\n" + dayNumber` (dayNumber = floor(startedAtMs / 86400000)) | array of `[videoId, artistKey, startedAtMs, listenedMs, durationMs, origin, restarted(bool)]`, sorted by start; only the writing device writes its own keys |
| `pref` | `accent` \| `theme_mode` \| `display_name` \| `lyrics_scale` | `{"t":"b"\|"i"\|"l"\|"f"\|"s","v":…}` |
| `nope` | videoId | `{"at", "a"}`: when it was marked "not interested", and its artist key (spec v2: never suggested again; the artist counts 1.0 less) |
| `later` | videoId | `{"until"}`: "Not now", hidden from suggestions until that moment. Phones from 1.21.0; every other Mero ignores the kind and leaves it on the site |

Playlist ids are `"pl-" + millis(base36) + "-" + 6 random chars`. A group playlist (`group` set) syncs only its
`pl.meta`; its songs belong to the group's own log. Phone files and podcast episodes are never items.

Merge rule (what both apps implement): keep, per slot, the hash of what the site last agreed on (the baseline).
Pull items after `since`; apply a remote item only if the local value is unchanged since that baseline; then
push every slot whose local value differs from the baseline, and a tombstone for every baseline slot that is
gone locally. Baseline moves only after the site accepted the batch. Never replace the library from the site.
`plays` from other devices are always applied; each device owns only its own `plays` keys.

`hash(item) = hex(SHA-256(utf8(kind + "\n" + key + "\n" + (valueJson or "null"))))`. It is local bookkeeping
only (the phone compares the library against its baseline with it), so it need not match across apps.
`op` sent with a write = first 32 hex of that hash: the same content always has the same op, which makes a
retried batch a no-op on the site.

## 4. Username and PIN (optional)

```
d    = PBKDF2-HMAC-SHA256(password = utf8(pin), salt = utf8("mero-id:" + lowercase(username)), 310000 rounds, 64 bytes)
auth = b64url(d[0..32])        // what the site checks (it stores only a keyed hash of it)
wrap = d[32..64]               // AES-256-GCM key
wrapped = b64url(AES-GCM(wrap, utf8(R)))   // stored on the site; useless without the PIN
```

Username: 3–20 of `a-z 0-9 _ .`, lowercased. PIN: 6+ characters. A wrong try is counted by the site; the 10th
wrong try locks for an hour, doubling, capped at a week.

## 5. Log in with your phone

1. PC makes an ephemeral P-256 key pair. `pub = b64url(0x04 || X(32) || Y(32))` (87 chars, starts with `B`).
2. PC `POST /api/login {pub, token: tokenHash, name}` → `{code (8 chars), expires}`. It shows a QR of
   `https://meroapp.pages.dev/login/<code>#<pub>` and the code in words.
3. Phone opens the link (or the user types the code), `GET /api/login/<code>` → `{name, pub}`, compares `pub`
   with the QR's, asks the screen lock, then `POST /api/login/<code>/approve {sealed}`.
4. PC polls `GET /api/login/<code>/result` with `Authorization: Bearer <its token>` → `{status:"waiting"}` or
   `{sealed, username}` (readable until it expires, 10 min, +5 after approval).
5. PC opens `sealed`, now holds R, and its token works.

```
sealed = b64url( ephPub(65) || AES-GCM(k, utf8(R), aad = pcPubRaw(65)) )
k      = hkdf( ECDH-x(ephPriv, pcPub) (32 bytes), "mero-login" )
check  = String(u16be(SHA-256(pcPubRaw)[0..2]) % 10000).PadLeft(4,'0')   // shown on both screens when the code is typed
```

## 6. Sessions

A device makes its own token: `token = b64url(32 random bytes)`; it sends `tokenHash = hex(SHA-256(utf8(token)))`
when it creates or joins an account, then uses `Authorization: Bearer <token>` for everything. A 401
`{"error":"unauthorised"}` means "logged out or the Mero ID is gone": keep the library, stop syncing.

## 7. Routes

| | |
|---|---|
| `POST /api/id {proof, session, name, existing?}` | create (or join, if `proof` is known) → `{username: string|null}`; with `existing:true` an unknown `proof` is 404 `{error:"unknown"}`, never a new Mero ID (a typed recovery code must not make an empty one) |
| `GET /api/id` | `{username, sessions:[{id,name,seen,current}]}` |
| `DELETE /api/id` | delete the Mero ID and all its data |
| `POST /api/id/login {username, auth, session, name}` | → `{wrapped}`; 401 `{left}` wrong; 429 `{error:"locked", retryAt}` |
| `POST /api/id/pin {proof, username, auth, wrapped}` | set or change username/PIN; 409 if the name is taken |
| `DELETE /api/id/sessions/<id>`, `DELETE /api/id/sessions` | log out one device / all others |
| `GET /api/lib?since=<seq>` | `{head, items:[{seq, blob}]}`, at most 1000 items / 1 MB per page; repeat until `since >= head` |
| `POST /api/lib {items:[{slot, op, blob}]}` | ≤ 1000 items, body ≤ 1 MB, blob ≤ 400,000 chars → `{head}`; 429 `{error:"quota", retryAt}` once the day's allowance is used |
| `POST /api/login`, `GET /api/login/<code>`, `POST /api/login/<code>/approve`, `GET /api/login/<code>/result` | §5 |

Base URL `https://meroapp.pages.dev`.

## 8. Test vectors

For `R = "ABCDEFGHJKLMNPQRSTUVWXYZ"`:

- `proof` = `qkrRdOPVXUixDae-7fgNurQSPRTgfmZ2QVhJ2fiE3DY`
- `slot("like", "dQw4w9WgXcQ")` = `tuajHreRB8fWpD-Z71XY4O`
- PIN `123456`, username `sou.jan`: `auth` = `oHlZLOW73pr5wlQwCChtjHV47EZK-kagUuALN07ug2I`
- `check("B" + "A"×86)` = `3023`
- `tokenHash("test")` = `9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08`

The Kotlin tests (`SyncCryptoTest`) assert these; the C# app's tests must too.
