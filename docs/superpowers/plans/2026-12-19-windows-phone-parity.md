# Windows: everything the phone has

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to
> implement this plan task by task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Mero for Windows does everything Mero for Android does, or the nearest thing a PC can.

**Architecture:** Logic goes in `windows-tauri/core` (tested there), a thin Tauri command in `src-tauri`, the screen in `src`.
The phone app is the spec: where a task names a Kotlin file, its values and formats are copied, not reinvented. Six phases;
each one ships on its own and can be released before the next starts.

**Tech Stack:** Rust (mero-core, cpal, symphonia, reqwest, rusqlite), Tauri 2, React 19 + TypeScript.

**Spec:** `app/src/main/java/com/mero/` (behaviour), `docs/superpowers/specs/2026-09-04-mero-v1-prd.md` (constraints).

## Global Constraints

- No Google sign-in, ever. InnerTube requests stay anonymous.
- Never persist a YouTube stream URL.
- Spotify is metadata only.
- GPL-3.0: every new dependency must be compatible.
- Now Playing covers pages; it is never a route.
- A failure is visible and can be retried. No silent hang, no endless spinner.
- Development runs set `MERO_DATA` to a scratch folder. Share-site tests use `MERO_SITE` pointing at a local copy, never
  `meroapp.pages.dev`.
- File formats and links stay interchangeable with the phone.
- A new setting key is added to `SETTINGS` in `src-tauri/src/commands.rs` and to `Settings` in `src/api.ts`.

**Every task ends with:** `cargo test` in `windows-tauri/core`, `npx tsc --noEmit -p .`, `npx tauri build --no-bundle --debug`,
a check in the running app, and one commit. UI has no test runner; do not add one.

## Review Focus

1. A shared playlist link older than 30 days: says it has expired (not "that isn't a YouTube address").
2. A backup that is corrupt, not Mero's, or from a newer version: refused, and the current library is untouched.
3. The chosen speaker or headphones unplugged mid-song: playback moves to the Windows default, no silence with a moving bar.
4. Speed 2x with skip silence on: timeline, resume point and play counts are still in song time.
5. EQ at +12 dB with crossfeed and even volume on: no clipping.

## What cannot be copied

| Phone | On a PC |
| --- | --- |
| Beat haptics | Nothing to vibrate. **Left out.** |
| Android Auto | No car screen. Media keys and the Windows media panel already work. **Left out.** |
| One-handed player layout | Made for thumbs. **Left out.** |
| Approving a computer's login | That is the phone's side of the PC's "log in with your phone". **Already covered.** |
| Material You | "Use my Windows accent colour" (task 6.2) |
| Custom app icon | Tray and taskbar icon choice (6.3). The Start menu shortcut keeps the normal one. |
| Battery optimisation exemption | Keep the PC awake while music plays (2.6), start with Windows (6.4) |
| Wi-Fi-only downloads | No downloads on a metered connection (3.3) |
| Song reminders | Windows notifications while Mero sits in the tray (6.5) |

---

## Phase 1 — Sharing and song actions (friends hit these today)

### 1.1 Open a shared playlist link (size S)

**Files:** create `core/src/social/share.rs`; modify `social/mod.rs`, `src-tauri/src/social.rs`, `src/Library.tsx` (`openPasted`),
`src/App.tsx` (paste pattern).
**Spec:** `data/ShareLink.kt`, `data/ShareApi.kt`.

**Produces:** `enum SharedLink { Short(String /*8-char code*/), Long { name: String, ids: Vec<String> } }`,
`fn parse_shared(text) -> Option<SharedLink>`, `async fn fetch_shared(code) -> Result<RemotePlaylist>` (GET `/api/p/<code>`,
cover from `/c/<code>.jpg`), command `open_shared(text) -> Option<String /*new playlist id*/>`.

- [ ] Tests: `/p/Ab12Cd34` parses; other hosts, `http`, 7-char codes do not; `/playlist/?n=Road%20trip&s=<22 chars>` gives two
  ids; a length not divisible by 11 is refused; a taken name becomes `Road trip (2)`; a 404 becomes "That link has expired."
- [ ] Implement; ids without details are saved as placeholders and filled the way group sync fills them.
- [ ] Paste a link made by a phone against a local share site.

### 1.2 Share a playlist, and playlist files (size M)

**Files:** `core/src/social/share.rs`, create `core/src/data/playlist_file.rs`; `src-tauri/src/library.rs`, `src/Library.tsx`.
**Spec:** `data/PlaylistFile.kt`, `ShareApi.createPlaylist`.

**Produces:** `async fn publish(name, ids, cover: Option<&[u8]>) -> Result<String /*link*/>` (POST `/api/p`, at most 500 ids),
`fn encode(name, description, &[Song]) -> String`, `fn decode(&str) -> Option<SharedPlaylist>`; menu items "Copy link",
"Save as a file…", and "Open a playlist file…".

- [ ] Tests: round trip; `"mero":"playlist","version":1`; version 2 refused; over 2000 songs cut; a non-11-character id
  dropped; `http` thumbnail dropped; file name `AC/DC: live` → `ACDC live.mero`; local files are left out of a link.

### 1.3 Go to artist and Start radio in the song menu (size S)

**Files:** `src/parts.tsx` (`MenuItems`). No Rust: the phone searches the artist by name and opens the first hit, else opens
the search page (`ui/MeroApp.kt` `onGoToArtist`); radio is `api.radio(id)` then `api.play([song, ...more])`.

- [ ] Both hidden for local files. A radio failure is a toast with the reason.
- [ ] Make the artist name in the player bar and Now Playing open the artist the same way.

### 1.4 Share a song or playlist as a picture (size M)

**Files:** create `src/share-card.ts` (canvas); `src/parts.tsx`, `src/Library.tsx`.
**Spec:** `ui/components/ShareCards.kt` (layout), `data/Captions.kt` (text).

- [ ] "Copy as picture" puts the card PNG on the clipboard; "Copy link" stays. The caption goes with it where the clipboard
  target accepts both.

### 1.5 "Open in Mero" from the share page (size M, needs a site deploy)

**Files:** `src-tauri/tauri.conf.json` (`tauri-plugin-single-instance`, `tauri-plugin-deep-link`, scheme `mero`),
`docs/share-site/cloudflare/` (button shown on Windows).

- [ ] `mero://s/<id>`, `mero://p/<code>`, `mero://g/<code>`, `mero://f/<code>` go to the running window.
- [ ] **Deploy only with the owner's yes.**

---

## Phase 2 — Everyday playback

### 2.1 Sleep timer (size S)

**Files:** create `core/src/playback/sleep.rs`; `engine.rs`, `commands.rs`, `src/Frame.tsx` (button in the bar's right group),
`NowPlaying.tsx`.
**Spec:** `playback/SleepTimer.kt`, `ui/player/SleepTimerSheet.kt`.

**Produces:** `struct SleepTimer` with `start(minutes, now_ms)`, `stop_after_track()`, `tick(now_ms) -> bool`,
`track_ended() -> bool`, `cancel()`, `remaining_ms(now_ms) -> Option<u64>`; presets 15, 30, 45, 60, 90.

- [ ] Tests: expires once; starting one mode cancels the other; "end of track" fires on track end only, not on skip; a PC that
  slept past the deadline pauses on waking.

### 2.2 Endless play, pause when idle, pause for other sound (size M)

**Files:** `src-tauri/src/main.rs` (`extend_queue`), create `src-tauri/src/idle.rs`, `core/src/playback/interrupt.rs`,
`src/Settings.tsx` (Playback tab).
**Spec:** `ui/MeroApp.kt` (the two toggles exclude each other), `playback/ResumeAfterInterruption.kt`.

- [ ] `infinite` (default on) gates `extend_queue`.
- [ ] `autopause`: pause after 60 minutes without keyboard or mouse (`GetLastInputInfo`); disabled and off while `infinite` is on.
- [ ] `resumeafter` (default off): Windows does not pause players for each other, so Mero watches other audio sessions'
  levels, pauses, and resumes. `should_resume(since_loss_ms, quiet_ms, heard_other) -> bool` with 3 s quiet, 8 s silent
  takeover, give up after 10 minutes; tests copy the phone's cases.

### 2.3 Clear the queue, save it as a playlist (size S)

**Files:** `queue.rs`, `engine.rs`, `commands.rs`, `NowPlaying.tsx`.

- [ ] Test: `clear_upcoming()` keeps the current song. "Save queue" = `create_playlist(name, queue songs)`.

### 2.4 Playback speed (size M)

**Files:** create `core/src/playback/stretch.rs` (WSOLA, pitch unchanged, no new dependency); `output.rs`, `engine.rs`.
**Spec:** speeds 0.75, 1, 1.25, 1.5, 2 (`ui/equalizer/EqualizerScreen.kt`).

**Produces:** `Stretch::new(rate, channels)`, `set_speed(f32)`, `process(&mut self, input: &[f32], out: &mut Vec<f32>)`.

- [ ] Tests: 10 s at 2x gives 5 s ±1%; a 440 Hz tone stays 440 Hz ±1%; 1x is bit-for-bit the input.
- [ ] Position counts input (song) time, not output time.

### 2.5 Choose the output device (size M)

**Files:** `output.rs` (`fn devices() -> Vec<String>`, `start(..., device: Option<&str>)`), `commands.rs`, `Frame.tsx`
("Play on" menu next to volume).

- [ ] Saved as `output_device`; a missing device falls back to the default and says so once. Unplug test by hand.

### 2.6 Keep the PC awake while playing (size S)

**Files:** create `src-tauri/src/awake.rs` (`SetThreadExecutionState`, one owning thread).

- [ ] Awake while playing, released on pause and quit. The screen may still turn off.

---

## Phase 3 — Library and your data

### 3.1 Add songs from inside a playlist; full smart-playlist rules (size S)

**Files:** `src/Library.tsx`. **Spec:** `ui/playlist/AddSongsScreen.kt`, `PlaylistScreens.kt`.

- [ ] "Add songs" dialog: search, Recently played, This PC.
- [ ] Smart playlist: rule (Liked, Recent, Most played, Downloads, Custom), minimum plays, artist contains. The core already
  takes all of them.
- [ ] "Use the first song's cover" clears a chosen cover.

### 3.2 Search, sort and view in Library (size S)

**Files:** `src/Library.tsx`, `src/Panels.tsx`.
**Spec:** `PlaylistSort` (Recently added, Name A–Z, Most songs), list/covers view (`ui/library/LibraryOverview.kt`).

- [ ] Search box filters playlists and saved songs; choice of sort and view is remembered.

### 3.3 Downloads and storage (size M)

**Files:** `core/src/music/audio_cache.rs`, `src-tauri/src/library.rs`, `Settings.tsx` (Library tab).
**Spec:** `playback/MediaCache.kt`.

**Produces:** `AudioCache::sizes() -> (streaming: u64, kept: u64)`, `clear_streaming()`, `clear_kept()`,
`export(id, folder, "Artist - Title")`.

- [ ] Tests: clearing streaming keeps downloads; export never leaves the chosen folder; a song playing now is not deleted.
- [ ] Settings show both sizes, "Clear cache", "Remove all downloads" (asks first), "Download folder" (copies downloads there),
  "Don't download on a metered connection".

### 3.4 Backup and restore (size L)

**Files:** create `core/src/data/backup.rs`; `src-tauri/src/library.rs`, `Settings.tsx`.
**Spec:** `data/Backup.kt`, `data/AutoBackup.kt`.

**Produces:** zip with `mero.db`, `covers/*`, optional `meroid/recovery.txt`; `write(..)`, `restore(..) -> Result<Restored>`;
automatic copy `mero-backup.zip` to a chosen folder, at most hourly.

- [ ] First step: list the phone's and Windows' table columns side by side. Read a phone zip by column name into the Windows
  library; write the fixture from a real phone backup of test data.
- [ ] Tests: round trip; non-SQLite, newer `user_version` and `../` cover names refused with the library unchanged; phone
  fixture restores playlists, likes and plays.
- [ ] Including the recovery code is off by default; the screen says the file can then log in as you.

### 3.5 Spotify import (size M)

**Files:** create `core/src/music/spotify.rs`; `Settings.tsx`, `Library.tsx`.
**Spec:** `data/ImportRepository.kt`. **Before coding:** check Spotify's current rules for client-credentials playlist access.

- [ ] Client id and secret entered by the user, stored DPAPI-encrypted, never synced or backed up.
- [ ] Up to 500 tracks, 4 searches at once, first song hit; progress shown; unmatched tracks listed.
- [ ] Tests: link and URI parsing; paging stops at 10 pages; fake search gives the right found/missing split.

### 3.6 Open audio and playlist files from Explorer (size S, after 1.5's single instance)

**Files:** `tauri.conf.json` (`fileAssociations`: mp3, m4a, flac, wav, ogg, opus, mero), `main.rs`.

- [ ] A double-clicked file plays in the running window; `.mero` imports. Mero never takes over a default on its own.

---

## Phase 4 — Sound

Chain order: decode → speed → skip silence → EQ → crossfeed → even volume and limiter → volume.

### 4.1 Parametric EQ and a curve you can drag (size M)

**Files:** `equalizer.rs`, `eq_design.rs`, `Settings.tsx` (`Equalizer`).
**Spec:** `playback/EqBand.kt`, `ui/equalizer/EqCurve.kt`, `data/EqPresets.kt`.

**Produces:** `EqSettings { bands: [EqBand { freq, gain_db, q }; 10], preamp_db }`; stored as `eq_bands` = `freq:gain:q,…`
(phone format); 20–20000 Hz, ±12 dB, Q 0.3–6.

- [ ] Tests: old `eq_gains` still loads; out-of-range values clamped; flat is bit-transparent.
- [ ] Drag a point for frequency and gain, wheel for width; spectrum drawn behind (event from the output thread, only while
  the page is open).

### 4.2 A profile for each speaker or headphone (size M, after 2.5)

**Spec:** `playback/OutputRoute.kt`.

- [ ] Keys `eq_bands_<device>`, `eq_preset_<device>`, `eq_preamp_<device>`; "Tuned for: Auto / a device". Test the fallback to
  the shared profile.

### 4.3 Crossfeed, even volume, match level, skip silence (size L)

**Files:** create `core/src/playback/{crossfeed,loudness,silence}.rs`; `output.rs`, `Settings.tsx`.
**Spec:** `CrossfeedAudioProcessor.kt`, `Loudness.kt`, `DynamicsAudioProcessor.kt`, `AudioEffects.kt` (match level).

- [ ] Crossfeed: 0.27 ms delay, 700 Hz low-pass, cross gain up to 0.5, divide by `1 + gain`. Tests: mono input unchanged in
  level; strength 0 is bit-transparent.
- [ ] Even volume: BS.1770 weighting, 0.4 s windows, gate −70 LUFS, target −14, boost or cut at most 12 dB, limiter ceiling
  0.98, release 0.25 s. Test: a −26 LUFS tone settles at −14 ±1 and nothing exceeds 0.98.
- [ ] Match level: port the phone's rule; test that EQ on and off measure within 1 LU.
- [ ] Skip silence: below 1024/32768 for more than 150 ms is cut to 20 ms (our values; the phone uses ExoPlayer's).
  Test: at 2x with silence skipped, the position still matches song time (Review Focus 4).
- [ ] Test the whole chain with EQ at +12 dB, crossfeed full and even volume: no sample over 1.0 (Review Focus 5).

### 4.4 Streaming and download quality (size M)

**Files:** `visionos.rs`, `ytdlp.rs`, `audio_cache.rs`, `core/Cargo.toml` (symphonia `mkv` for Opus in WebM), `Settings.tsx`.
**Spec:** `data/FormatSelection.kt` (`Quality`, `CodecPreference`).

- [ ] `stream_codec`, `download_codec`, quality. Tests port the phone's format-selection cases. One Opus song must decode and
  seek before the setting is shown.

---

## Phase 5 — Discovery and the player

### 5.1 Search's front page (size M)

**Files:** `src/SearchBox.tsx`, `src/Browse.tsx`. **Spec:** `ui/search/SearchExtras.kt`, `SearchScreen.kt`.

- [ ] Recent searches: the last 15 things opened from search, this PC only, clearable. "Artists you play", "Pick up where you
  left off", and Browse categories (8 shown, then "Show all").

### 5.2 Podcasts (size L)

**Files:** create `core/src/music/podcast.rs`; `Browse.tsx`, `audio_cache.rs`.
**Spec:** `data/PodcastRepository.kt` (Apple directory search, the show's own RSS, 6 redirects, 300 episodes, https upgrade,
18 categories).

- [ ] Tests port the phone's feed, date and duration parsing.
- [ ] Episodes are long. The cache downloads a whole file before playing, so first: play while it downloads (a reader that
  waits for more bytes), and keep episodes out of the song cache's eviction. Test on a 2-hour episode: sound within 5 s.

### 5.3 Player touches (size M)

**Files:** `NowPlaying.tsx`, `parts.tsx`. **Spec:** `CoverGestures.kt`, `LyricsScreen.kt`, `NowPlaying.kt`.

- [ ] Double-click the cover likes (never unlikes); dragging it sideways 160 px skips.
- [ ] Lyrics stop following when scrolled by hand, with "Back to current line".
- [ ] "Playing from <playlist, album, artist, search>": `play` takes an optional source name, kept with the resume point.

### 5.4 Now Playing layouts (size M)

- [ ] Classic (today's), Immersive (cover fills the top), Up Next (queue under the controls). Saved as `player_variant`.

---

## Phase 6 — The app itself

### 6.1 Updates (size M, needs the owner)

**Files:** `tauri-plugin-updater`, `tauri.conf.json`, `Settings.tsx` (About), release steps.
**Spec:** `data/UpdateRepository.kt` (GitHub latest release, "Check for updates", notify once per version).

- [ ] Owner generates the signing key (`npx tauri signer generate`); the private key never enters the repo.
- [ ] Each release carries the Windows installer and `latest.json`, beside the APKs. Publishing needs the owner's yes.

### 6.2 Pure black and the Windows accent (size S)

- [ ] `amoled` in dark theme makes backgrounds `#000`; "Use my Windows accent colour" sits with the 14 swatches.

### 6.3 App icon choice (size S)

**Spec:** `ui/settings/AppIcon.kt`.

- [ ] Choose from the phone's icons for tray and window.

### 6.4 Start with Windows (size S)

- [ ] `tauri-plugin-autostart`, off by default, starts hidden in the tray.

### 6.5 Song reminders (size M)

**Spec:** `data/SongReminders.kt`.

- [ ] Off / Now and then (3 days apart, unopened 2) / Daily (20 h apart, unopened 12 h), daytime only; clicking plays the
  song. Port `shouldRemind` and its tests.

---

## Order

1 → 2 → 3 → 4 → 5 → 6. Phase 1 first because friends hit it today. 4.2 needs 2.5; 3.6 needs 1.5.

## Needs a yes from the owner

1. The "What cannot be copied" table.
2. Deploying the share site change (1.5).
3. Updater signing key and publishing Windows releases (6.1).
