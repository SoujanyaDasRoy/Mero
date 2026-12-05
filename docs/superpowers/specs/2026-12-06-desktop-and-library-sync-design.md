# Mero for Windows, and your library on every device: design

**Status:** proposed, awaiting approval · **Date:** 2026-12-06 · **Builds on:** 1.15.0 (group playlists, share site)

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
3. Linking a device needs no account, and happens once per device (it stays linked). Two ways: type your
   **sync code** on the new device (no other device needed), or scan a QR the new device shows with your
   phone's camera (no typing). Unlinking is one tap.
4. **What you listen to stays private.** The README promises nothing about listening leaves the phone;
   library sync keeps that promise by end-to-end encryption. The share site stores only ciphertext it cannot
   read.
5. Distribution like the phone: a Windows installer on the same GitHub release, and the app updates itself.

## Non-goals

- macOS and Linux (the code allows them later; not built or tested now).
- Playing on one device and controlling it from another (remote control, "play on PC").
- Copying downloaded audio files between devices (each device downloads its own).
- Phone files and podcast subscriptions in sync (phone files are device-only; podcasts aren't in the library
  model today).
- The phone-only sound features: DynamicsProcessing DSP suite, bass booster, reverb, spatial modes, beat
  haptics, Android Auto, battery settings. The PC gets VLC's 10-band equalizer and preamp.
- A website version (it would need ads or a server in the middle for audio; see Approaches).
- Mero accounts (email and password). Decided 2026-12-06: they would need a bought domain and an email
  service for sign-up and password resets, make Mero hold passwords, and force a choice between the server
  reading listening history and a forgotten password wiping the library. The sync code gives the same
  "log in from any device" without any of that.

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

**Library sync model:** reuse the group-playlist design (server keeps an ordered log, devices keep an outbox,
last step per item wins in server order), with every step encrypted on the device. Rejected alternatives:
whole-library snapshot upload (two devices editing lose each other's changes), peer-to-peer (both devices
must be online together; Android kills background connections).

## Design

### Stages (each ships on its own)

1. **Library sync on Android** (1.16): two phones of the same person stay in step. Server work, encryption,
   Android sync engine, linking by QR between two phones (one shows, the other's camera scans).
2. **Shared module** (1.17): move platform-independent code into `:shared` with no behaviour change on the
   phone. Verified by the existing 343+ tests passing unchanged and a phone smoke test.
3. **Windows app** (1.18): `:desktop` on Compose for Desktop + vlcj, linking to a phone by QR, MSI installer,
   self-update.

### Library sync

**Identity and keys (no account).** A *library* is created by the first device that turns sync on: a random
32-byte key `K`. The site addresses the library by `id = base64url(SHA-256("mero-lib" ‖ K))[0..22]`; `K` itself
never leaves devices except inside a pairing exchange that is itself encrypted. Each device also has a random
device id and its own long-term P-256 key pair (private key kept in Android Keystore / Windows DPAPI-protected
storage), announced to the others by a `device` step with its name ("Pixel", "Soujanya's PC") and public key.

**Turning it on.** Settings → **Sync & devices** → **Link a device**. The first time, this creates the
library (and uploads the snapshot, below) before showing the pairing screen.

**Steps.** Every change is a step `{kind, key, value, at}`, serialised to JSON, encrypted with AES-256-GCM
(key derived from `K` by HKDF, random 96-bit nonce), and stored by the site as `(id, seq, op_id, blob)`. The
site sees only sizes, times and counts. Kinds:

| Kind | key | value | Merge |
|---|---|---|---|
| `like` | video id | song metadata (title, artist, album, duration, thumbnail) or null to unlike | last step wins |
| `pl.meta` | playlist uid | name, description, created, group code (if a group) or null to delete | last wins |
| `pl.songs` | playlist uid | add/remove of one video id (same as group steps) | `mergeGroup` rules |
| `pl.cover` | playlist uid | cover JPEG (≤200 KB, inside the encrypted blob) | last wins |
| `smart` | smart playlist id | its rule fields, or null to delete | last wins |
| `play` | event id | one finished play event (track, artist key, listened ms, origin, skipped) | append-only, deduped by id |
| `dl` | video id | wanted / not wanted on all devices | last wins; each device then downloads or removes its own copy |
| `pref` | preference name | value | last wins; only the person-level keys listed in Goals 2 |
| `device` | device id | name and public key, or null when unlinked | last wins |
| `rekey` | new library id | the new key, boxed separately to each remaining device's public key | see Unlinking |

Phone files and podcast episodes never become steps (no YouTube id): in a synced playlist they stay on the
device that has them, as in group playlists.

Playlists get a sync-wide uid (random) mapped to each device's local id. Group playlists stay in their group
for their songs; the library only records that the playlist exists and its group code, so a newly linked
device joins the same group automatically.

**First link.** The device that already has data uploads a snapshot as steps (likes, playlists, smart
playlists, the last 6 months of play events, downloads list, prefs) in 1,000-step batches. A newly linked
device that already has its own library merges: both sides' items are kept (likes and playlists union; play
events union by id; prefs take the existing library's). Never "replace".

**Sync triggers.** As for groups: app start/foreground, a few seconds after a change (the `Debouncer`), every
6 hours in the background on Android (WorkManager), every 15 minutes while open on the PC. Failure is quiet
and retried; Settings shows "Last synced …" and "Not synced yet · Retry" (spec §9).

**Server** (extends `docs/share-site/cloudflare`): D1 tables `libraries(id, head, created_at)`,
`lib_steps(id, seq, op_id, blob, at)`, `pairings(code, pub, box, expires_at)`; `libraries.last_read` is
updated at most once a day per library. Endpoints: create library,
append steps (≤1,000), read steps since seq (paged 1,000), pairing (below), delete library (unlink-all). Same
validation and per-sender rate limits as groups; blob size cap 300 KB (a cover step). Libraries are kept
while any device syncs; a library no device has read for 365 days is deleted (it is ciphertext nobody can
read; this is storage hygiene, not a product rule).

**Linking a device (pairing).**
1. The new device (the PC, or a second phone) makes a P-256 key pair and asks the site for a pairing code
   (8 chars, expires in 10 minutes, one use). It shows a QR code of
   `https://meroapp.pages.dev/link/<code>#<its public key>` and the code in text.
2. On the phone that has the library, the camera app opens the link; App Links send it to Mero (verified
   host, `/link/` added to the manifest). Mero shows "Link *Soujanya's PC*? It will see your likes, playlists
   and listening." → **Link**. (No camera handy: Settings → Sync → **Link a device** → type the code; the
   public key is then fetched from the site, so both paths work.)
3. The phone encrypts `K` to the new device's public key (ECDH P-256 + HKDF + AES-GCM) and posts the box to
   the pairing. The site never sees `K`.
4. The new device collects the box, decrypts `K`, deletes the pairing, and syncs.

The URL fragment (`#…`) is never sent to the site by browsers; Mero reads it from the intent. The code alone
is useless without the phone's confirmation.

**Unlinking.** Settings → Sync & devices → a device → **Unlink** rotates the key so that device is locked out:
1. The unlinking device makes a new key `K'` and uploads a fresh snapshot under the new library id.
2. It appends a `rekey` step to the old library: `K'` boxed separately to the public key of each device that
   stays (from their `device` steps). The unlinked device can read that the step exists, but none of the
   boxes are for its key, so it cannot open `K'`.
3. Each remaining device, on its next sync of the old library, opens its box, switches to the new library,
   and stops reading the old one. The old library is deleted after 30 days (time for every remaining device
   to switch; one that was off longer re-links by QR).
An unlinked device keeps its own copy of the library but receives nothing new. "Unlink this device" on the
device itself just forgets `K` locally and posts a `device` step with null.

**Sync code (the "password", with no account).** Shown once when sync is turned on, and any time later in
Settings → Sync & devices → **Show sync code** (behind the phone's screen lock). It is the library key `K`
written for people: 52 characters in groups of four from the same unambiguous alphabet as share codes
(`MERO-K7P4-…`), with a 2-character checksum so a typo is caught before anything is sent. Typing it on a new
device (Settings → Sync & devices → **I have a sync code**) derives the library id and token and syncs: the
site needs nothing new. Mero asks the person to save it (password manager, note, screenshot) and says
plainly: anyone with this code can see and change your library; if you lose it and every device, synced data
cannot be recovered (backups still work). Unlinking a device rotates the key and so shows a new sync code.

**Backups.** The library key is not put in backup files (like the Spotify secret): a backup restored on a new
phone brings the data back but not the link; link it again by QR. That keeps a backup file from being a key
to someone's listening history.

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

README, SECURITY.md and release notes say plainly: library sync is end-to-end encrypted; Mero's share site
stores only data it cannot read, plus when and how much; group playlists remain readable to anyone with the
link, as now.

## Calls made without asking (check these)

1. **End-to-end encryption** for library sync, so the README's "nothing about what you listen to leaves the
   phone" stays true in spirit (the site can't read it).
2. **Pairing by the PC showing a QR** that the phone's own camera app opens (no scanner built into Mero; no
   camera permission), with typing the code as the fallback.
3. **Unlinking rotates the key**, so a lost or sold device stops receiving your library.
4. **A library no device has read for a year is deleted** from the site (unreadable ciphertext; storage
   hygiene). Group playlists are still never deleted.
5. **Stage order:** phone-to-phone sync first (1.16), shared module (1.17), Windows app (1.18).
6. **Windows only** for now; installer unsigned at first.
7. **Phone-only sound features stay phone-only**; the PC gets VLC's equalizer.
8. **What syncs** is the list in Goals 2; device settings (download folders, codecs, battery, update state,
   resume position, playback speed) stay per device.
9. **Play history syncs the last 6 months** on first link (the same window the phone keeps).
10. **Backups don't contain the sync key**; after restoring on a new phone you link it again (sync code or QR).
11. **No Mero accounts**: a sync code instead (see Non-goals for why). Revisit if friends keep losing codes.

## Left to the builder

- Exact HKDF info strings, JSON field names, and step batching sizes inside the stated limits.
- How screens split into shared and platform parts beyond the list above.
- Window sizes, keyboard shortcuts, tray menu wording.
- vlcj/libVLC versions and how libVLC is bundled (plugins subset to keep size down).
- WorkManager constraints; the desktop timer's exact interval within "about 15 minutes".

## Revisit triggers

- D1/KV storage past half the free tier: shorten the history window synced on first link, or compact steps.
- Friends ask for macOS: add the `jvm("desktop")` macOS packaging (the code already allows it).
- SmartScreen stops friends installing: buy a code-signing certificate.
- A phone-only sound feature is the top desktop request: port it to VLC's audio filter chain.
