# Mero for Windows, and your library on every device: design

**Status:** approved 2026-12-06 (Mero ID revision; backend revised the same day) · **Date:** 2026-12-06 · **Builds on:** 1.15.0 (group playlists, share site)

## Intent

Mero on a Windows PC, with your library already there: open it on the PC and find your likes, playlists,
listening taste and downloads list exactly as on your phone, and the other way round. The PC can also join
friends' group playlists like a phone. Friends can install it too.

## Goals

1. A Windows app: search, play, queue, library, playlists, group playlists, likes, lyrics, downloads, an
   equalizer, "Your Mix" and radio, built from the same code as the phone app wherever the platform allows.
2. **Library sync** between all of one person's devices (phones and PCs): likes, every playlist (songs,
   names, descriptions, covers, which ones are group playlists), smart playlists, listening history (so
   recommendations learn from both), which songs are downloaded (each device downloads its own copy), and
   preferences that belong to the person (theme, accent, EQ presets and bands, lyrics size, display name).
3. A **Mero ID** (username + 6-digit PIN, optional full password) with **no email and no OTP**. Log in once
   per device and stay logged in. On a new PC the quickest way is **"Log in with your phone"**: scan a QR,
   tap Approve, no typing. A forgotten PIN is reset from any logged-in device (screen lock) or with the
   recovery code that Mero keeps inside its own backups.
4. **What is already on a phone moves into the Mero ID automatically** when you sign up or log in, and two
   devices' libraries are merged, never replaced. Mero keeps working exactly as today without a Mero ID.
5. **What you listen to stays private.** The README promises nothing about listening leaves the phone;
   library sync keeps that promise by end-to-end encryption. The share site stores only ciphertext it cannot
   read.
6. Distribution like the phone: a Windows installer on the same GitHub release, and the app updates itself.

## Non-goals

- macOS and Linux (the code allows them later; not built or tested now).
- Playing on one device and controlling it from another (remote control, "play on PC").
- Copying downloaded audio files between devices (each device downloads its own).
- Phone files and podcast subscriptions in sync (phone files are device-only; podcasts aren't in the library
  model today).
- The phone-only sound features: DynamicsProcessing DSP suite, bass booster, reverb, spatial modes, beat
  haptics, Android Auto, battery settings. The PC gets VLC's 10-band equalizer and preamp.
- A website version (it would need ads or a server in the middle for audio; see Approaches).
- Email or phone-number accounts, one-time codes, "email me a reset link" (decided 2026-12-06: they need a
  bought domain, an email or SMS service, and India's DLT registration for SMS; the user asked for another way).
- Passkeys (on Android they mostly go through Google Password Manager; the Windows app couldn't use them
  easily). Revisit later.

## Anti-goals

- Anything the share site could read about what a person listens to.
- Any Google account, sign-in, or personal data (spec §3.1 stands).
- The phone app getting worse, slower, or behaving differently because code moved into a shared module.
- Sync that loses a like, a playlist edit or a play from either device.

## Constraints

- Every device talks to YouTube itself (spec §3.2). The PC resolves streams on its own; no server in the middle.
- Never persist a stream URL; media cache keys use the video id (CLAUDE.md 2, 5).
- Never edit `innertube/` (plain Kotlin/JVM already, usable on desktop as is).
- Mero stays GPL-3.0; libVLC (LGPL-2.1) and vlcj (GPL-3.0) are compatible. Licences shipped in `LICENSES/`.
- Share site on Cloudflare's free tier (Pages Functions, D1, KV), per-sender rate limits as in 1.15.
- minSdk 28 stays. Room schema migrations follow the existing chain and tests.
- Hand-written DI (`AppContainer`) stays; the shared module gets its own small container.

## Approaches considered

| | How | Verdict |
|---|---|---|
| **Kotlin Multiplatform + Compose for Desktop** | Move shared Kotlin (domain, data, sync, recommender, most screens) into a `:shared` module; `:app` (Android) and `:desktop` (Windows) depend on it | **Chosen**: one codebase, both stay in step |
| Separate desktop app (Electron/Tauri/C#) | Rebuild UI, library, sync and YouTube client in another stack | Rejected: everything twice, drifts from the phone |
| Run the Android app on Windows | Windows Subsystem for Android | Rejected: Microsoft ended it in March 2025 |
| Website / PWA | Browser app | Rejected: audio needs YouTube's player (ads) or a proxy server |

**Desktop audio engine:** **VLC (vlcj + bundled libVLC)** chosen by the user: plays every format YouTube
serves (Opus/WebM and AAC/M4A), has a 10-band equalizer, local-file playback for downloads. Costs ~70 MB of
installer. JavaFX Media rejected: no Opus, no equalizer.

**Library sync model:** the server keeps the newest encrypted version of each item under an opaque slot name,
numbered in server order; devices keep an outbox and ask for "everything after N" (the shape Firefox Sync
uses). Chosen over the group playlists' append-only log, which grows with every edit and makes a new device
download the whole history. Rejected alternatives:
whole-library snapshot upload (two devices editing lose each other's changes), peer-to-peer (both devices
must be online together; Android kills background connections).

## Design

### Stages (each ships on its own)

1. **Shared module** (1.16): move platform-independent code into `:shared` with no behaviour change on the
   phone. Verified by the existing 343+ tests passing unchanged and a phone smoke test. First, so the sync
   engine is written once, in shared code, for both platforms.
2. **Mero ID and library sync** (1.17): the share-site backend, the sync engine in `:shared`, and the phone's
   screens (sign up, log in, approve a login, change PIN, recovery). Two phones stay in step.
3. **Windows app** (1.18): `:desktop` on Compose for Desktop + vlcj, Mero ID login (phone approval or
   username + PIN), MSI installer, self-update.

### Library sync

**Mero ID.** A username (3–20 characters `a–z 0–9 _ .`, case-insensitive, unique) and a secret: a 6-digit
**PIN** by default, or a password (Settings → Mero ID → **Use a password instead**). No email, no phone number.

**Keys (the server never reads your library).** One secret is the root of everything: the **recovery code**
`R`, 24 characters from the unambiguous share-code alphabet (140 bits), made on the device at sign-up. Every
key comes from `R` by HKDF: the library encryption key, the slot key (below) and a **proof** that this device
knows `R`. Each logged-in device holds `R` (Android Keystore / Windows DPAPI), so any of them can show the
recovery code again and write it into Mero's backups.

The PIN (or password) never leaves the device. It is stretched there (PBKDF2-SHA256, 310,000 rounds, salt
`"mero-id:" + username`, so no round trip to fetch a salt) into an **auth key**, which the site checks, and a
**wrap key**, which locks `R`. The site stores:
- `HMAC(pepper, auth key)`, never the auth key itself,
- the PIN-locked `R`, sealed again with the site's own secret (Cloudflare secret `PEPPER`, AES-GCM with the
  username as associated data), and
- `SHA-256(proof)`.
A stolen copy of the database is useless without `PEPPER`: a 6-digit PIN can only be tried online, against
the lock. Losing `PEPPER` locks nobody out for good: logged-in devices keep working, and new devices get in
with a phone approval or the recovery code, which resets the PIN under the new secret.

**Logging in** is one request: username + auth key → the PIN-locked `R`, which the device unlocks. **Every
try counts against the account before it is checked** (so parallel guesses can't slip past); 10 wrong tries
lock new PIN logins for an hour, doubling each time up to a week. A correct PIN resets the count. The lock
never touches devices already logged in, "Log in with your phone" or the recovery code, so a friend
mistyping someone's username on purpose can't lock them out of anything that matters.

**Sessions.** The device makes its own session token (32 random bytes) and sends only its SHA-256 when it
signs up, logs in or asks for a phone approval; the site never holds a usable token, and a request retried
after a lost reply makes no second session.

**Recovery code.** Shown at sign-up and any time later from a logged-in device (Settings → Mero ID →
**Recovery code**, behind screen lock). Mero also writes it **into its own backups** (the automatic
Drive/folder backup and "Back up your library"), so restoring a backup gets you back in without having saved
anything yourself.

**Forgot or change the PIN** are the same thing to the site: proof of `R` + the new auth key + `R` locked
under the new PIN.
1. On any device still logged in: Settings → Mero ID → **Change PIN**, confirmed by the phone's screen lock /
   Windows Hello. The device already holds `R`.
2. On a new device: **Forgot PIN?** → recovery code (typed, or read from a restored backup) → new PIN.
3. The login fields allow Android and Windows password managers to save the PIN or password.
Changing the PIN also clears a lock. If every device, backup and the code are gone, the synced copy can't be
unlocked; every device keeps its own library and backups.

**Log in with your phone** (the quickest way on a PC).
1. The PC makes a P-256 key pair and a session token, and asks the site for a login request (8-character
   code, 10 minutes). It shows a QR of `https://meroapp.pages.dev/login/<code>#<its public key>` and the
   code in text. The part after `#` never reaches the site.
2. The phone's camera opens it; App Links send it to Mero (`/login/` added to the manifest). Mero, logged in,
   fetches the request's device name and public key, **refuses if the key differs from the one in the QR**,
   and asks "Log in *Soujanya's PC* to your Mero ID? Only approve a computer you are sitting at." →
   **Approve** (with screen lock).
3. The phone posts `R` sealed to the PC's public key (ECDH P-256 + HKDF + AES-GCM); the site turns the PC's
   session hash into a session in the same step. The PC collects the sealed `R` (it stays collectable until
   the request expires, so a lost reply is retried) and is logged in. The site never sees `R`.
No camera handy: Mero on the phone → Settings → Mero ID → **Approve a login** → type the code. Both screens
then show a 4-digit check made from the PC's public key, and the phone asks "Does the PC show 4821?", so a
substituted key is caught here too.

**Devices and logging out.** Settings → Mero ID → **Devices** lists each session (name, last seen). **Log
out** ends a session; **Log out everywhere else** ends all but this one. A logged-out device can't fetch or
send anything more (the site refuses its token); it keeps its own copy of the library. **Delete my Mero ID**
deletes the account, its library and every session from the site.

**Items.** The synced library is a set of encrypted **items**, one per thing that can change. Each has a
**slot**, `HMAC(slot key, kind + key)` cut to 22 characters, so the site can keep only the newest version of
each thing without knowing what it is. Writing a slot replaces it and gives it the account's next sequence
number; a device asks for "everything after number N" and gets each changed thing once, however often it
changed. So the store never grows with edits (an old cover is replaced, not kept), and a new device downloads
the library as it is now, not its history. Deleting is writing a tombstone (encrypted `null`). The value is
`{kind, key, value, at}` as JSON, encrypted with AES-256-GCM (random 96-bit nonce). The site sees only slot
names, sizes, times and counts. Kinds:

| Kind | key | value | Merge |
|---|---|---|---|
| `like` | video id | song metadata (title, artist, album, duration, thumbnail) or null to unlike | newest wins |
| `pl.meta` | playlist uid | name, description, created, group code (if a group) or null to delete | newest wins |
| `pl.song` | playlist uid + video id | in or out (same as a group step) | `mergeGroup` rules; order is sequence order |
| `pl.cover` | playlist uid | cover JPEG (≤200 KB, inside the encrypted value) or null | newest wins |
| `smart` | smart playlist id | its rule fields, or null to delete | newest wins |
| `plays` | device id + day | that device's finished plays that day (track, artist key, listened ms, origin, skipped), rewritten as the day goes on | only its own device writes it, so nothing to merge; union of all days |
| `dl` | video id | wanted / not wanted on all devices | newest wins; each device then downloads or removes its own copy |
| `pref` | preference name | value | newest wins; only the person-level keys listed in Goals 2 |

Plays are packed per device per day because the free database allows 100,000 row writes a day for the whole
site: one item per play would make moving in a year of listening cost tens of thousands of writes.

Phone files and podcast episodes never become items (no YouTube id): in a synced playlist they stay on the
device that has them, as in group playlists.

Playlists get a sync-wide uid (random) mapped to each device's local id. Group playlists stay in their group
for their songs; the library only records that the playlist exists and its group code, so a newly linked
device joins the same group automatically.

**Moving in what's already there.** On sign-up, the device uploads what it has as items (likes, playlists
with covers, smart playlists, the last 6 months of plays, downloads list, prefs) in batches of at most 1,000
items or 1 MB, showing "Copying your library to your Mero ID… 1,240 of 3,100" and resuming where it stopped
if interrupted. A device logging in **downloads the account's items first**, then uploads only what the
account lacks, and merges: likes and playlists union (same-named playlists from different devices are both
kept), plays union, prefs take the account's. Never "replace"; nothing on the device is deleted. The site
accepts at most 10,000 items per account per day (about 3,000 is a typical library); a bigger library
finishes the next day ("Copying continues tomorrow"). Phone files and podcasts stay on the device.

**Sync triggers.** As for groups: app start/foreground, a few seconds after a change (the `Debouncer`), every
6 hours in the background on Android (WorkManager), every 15 minutes while open on the PC. Failure is quiet
and retried; Settings shows "Last synced …" and "Not synced yet · Retry" (spec §9).

**Server** (extends `docs/share-site/cloudflare`; plan: `docs/superpowers/plans/2026-12-06-library-sync-backend.md`):
D1 tables `accounts` (username, peppered auth hash, sealed PIN-locked `R`, proof hash, try count, lock,
today's item count), `sessions` (token hash, account, device name, last seen), `lib_items` (account, slot,
seq, op id, blob) and `login_requests` (code, PC's token hash, public key, device name, expiry, sealed `R`).
Expired login requests are deleted when the next one is made; accounts are kept until their owner deletes
them; no scheduled job. Unauthenticated routes have per-sender rate limits as in 1.15; library writes are
limited per account per day instead, which costs no extra database write.

### Shared module (`:shared`)

Kotlin Multiplatform with `androidTarget()` and `jvm("desktop")`. Moves: `domain/`, Room database and DAO
(Room KMP, bundled SQLite driver on desktop), repositories, recommender, group and library sync, share links,
lyrics, `innertube` dependency, and Compose screens that use no Android APIs (Material 3 Compose Multiplatform).
Stays in `:app`: Media3 playback service, DSP suite, notifications, WorkManager workers, Android Auto,
photo/file pickers, App Links intake, battery/OEM handling. Platform seams are small `expect`/`actual` or
interfaces passed in: `Player` (play, pause, seek, queue events), `Downloads`, `Files` (covers dir, backups),
`Settings` storage, `Http` (Ktor engine). DI: a `SharedContainer` built by each platform's container.

Phone behaviour must not change. The Room schema version and migrations are unchanged by the move.

### Windows app (`:desktop`)

- **UI:** the shared screens in a resizable window, left navigation rail instead of the bottom bar on wide
  windows, the same Now Playing sheet over it (CLAUDE.md 7: the player is never a navigation destination).
- **Playback:** vlcj `MediaListPlayer` behind the shared `Player` seam. Streams resolved by the existing
  `ResolvingDataSource` equivalent: the shared stream resolver turns `videoId` into a fresh URL at play time;
  yt-dlp fallback uses a bundled `yt-dlp.exe`. Equalizer: VLC 10-band + preamp, presets shared with the phone
  (bands mapped by frequency).
- **Downloads:** to `%LOCALAPPDATA%\Mero\downloads`, keyed by video id; played from disk when present.
- **Media keys and the Windows media overlay** (System Media Transport Controls) through JNA; tray icon with
  play/pause/next; one instance at a time.
- **Data:** `%APPDATA%\Mero` for the database, covers and settings; backups use the same zip format as the
  phone, so a phone backup restores on the PC and back.
- **Installer and updates:** Compose Desktop `jpackage` MSI (per-user, no admin), bundled Java runtime and
  libVLC, ~150 MB. Published on the same GitHub release as `mero-<version>-windows-x64.msi`. On start the app
  checks the latest release (as `UpdateRepository` does) and offers "Update now"; it downloads the MSI and runs
  it. Unsigned for now: Windows SmartScreen shows "unrecognised app" on first install (release notes explain
  "More info → Run anyway").
- **Signing note:** code-signing certificates cost money; revisit if friends find SmartScreen too scary.

### Privacy text

README, SECURITY.md and release notes say plainly: a Mero ID is a username and PIN or password, nothing
else; the synced library is end-to-end encrypted, so Mero's share site stores only data it cannot read (plus
when and how much); group playlists remain readable to anyone with the link, as now.

## Calls made without asking (check these)

1. **End-to-end encryption** even with a Mero ID, so the README's privacy promise stays true.
2. **PIN by default, password optional**; 10 wrong tries lock new PIN logins for an hour, doubling up to a week.
3. **The recovery code lives inside Mero's backups** automatically, as well as being shown once.
4. **"Log in with your phone"** goes through the phone's own camera app (no scanner in Mero, no camera permission).
5. **Stage order:** shared module (1.16), Mero ID and sync (1.17), Windows app (1.18).
6. **Windows only** for now; installer unsigned at first.
7. **Phone-only sound features stay phone-only**; the PC gets VLC's equalizer.
8. **What syncs** is the list in Goals 2; device settings (download folders, codecs, battery, update state,
   resume position, playback speed) stay per device.
9. **Play history syncs the last 6 months** when moving a library in (the same window the phone keeps).
10. **Mero keeps working without a Mero ID**, exactly as today.

## Left to the builder

- Exact HKDF info strings, JSON field names, and item batching sizes inside the stated limits.
- How screens split into shared and platform parts beyond the list above.
- Window sizes, keyboard shortcuts, tray menu wording.
- vlcj/libVLC versions and how libVLC is bundled (plugins subset to keep size down).
- WorkManager constraints; the desktop timer's exact interval within "about 15 minutes".

## Revisit triggers

- D1/KV storage past half the free tier: shorten the play history synced on moving in, or move covers to KV.
- Friends ask for macOS: add the `jvm("desktop")` macOS packaging (the code already allows it).
- SmartScreen stops friends installing: buy a code-signing certificate.
- A phone-only sound feature is the top desktop request: port it to VLC's audio filter chain.
