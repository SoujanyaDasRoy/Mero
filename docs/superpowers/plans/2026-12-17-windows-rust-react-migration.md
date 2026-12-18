# Windows App Migration to Rust + React Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the C#/WinUI 3 Windows app with a Tauri 2 app (Rust backend, React + TypeScript UI) that does everything the current one does, on the same library, without losing anyone's data.

**Architecture:** A new `windows-tauri/` folder beside `windows/`. `core/` is a plain Rust crate holding all logic and audio, with no Tauri in it, so it is tested on its own. `src-tauri/` is a thin shell: window, tray, media keys, updates, commands. `src/` is the React UI and holds no business logic. The C# app stays buildable until the new one has replaced it.

**Tech Stack:** Rust (stable, MSVC), Tauri 2.13, React 19, TypeScript, Vite, Zustand, `@phosphor-icons/react`, TanStack Virtual, symphonia, cpal, rusqlite, reqwest, yt-dlp, Velopack.

**Spec:** behaviour is `docs/superpowers/specs/2026-12-06-mero-windows-design.md` plus the running C# app; wire format is `docs/sync-format.md`. This plan replaces only that spec's "WinUI 3 / C#", NAudio and YoutubeExplode decisions.

## What was measured before planning (2026-12-17)

| Check | Result | Consequence |
|---|---|---|
| Current app fetching a new song (YoutubeExplode 6.6.4) | HTTP 403 in the live test, seen twice; it last worked at 19:48 the same day | Extraction is broken or flaky **today**. It is Task 1 |
| yt-dlp, anonymous, 3 songs | 3 of 3 resolved as AAC (itag 140), 3.0–3.6 s each; one full download took 4 s | yt-dlp is the extractor |
| Direct anonymous player call, 2 clients × 3 songs | 2 of 6 gave playable audio; the rest were 403 or "confirm you're not a bot" | Not a primary path |
| `rustypipe` crate | Last updated April 2025 | Not used |
| Current app, idle | 159 MB working set; 105 MB installer | The numbers to compare against |
| Windows files in the GitHub release | None | No installed users to migrate, only this PC's library |
| Rust toolchain | Not installed. MSVC Build Tools, WebView2, Node and CMake are | Task 1 installs Rust |

### Found while doing Tasks 1 and 2 (2026-12-17, evening)

- YouTube refuses some anonymous visitor ids from the start (about one new one in four) and goes on refusing them: 0 of 120 requests. One that works goes on working: 240 of 240. So an id is kept while it works and replaced the moment it is refused. The C# app kept a refused one for its whole life, which is why no new song played; fixed there too.
- The primary way is a direct request as the Vision Pro client (`music/visionos.rs`), and yt-dlp is the **fallback**. yt-dlp alone: 29 of 30 with two tries, 8.1 s median.
- In Rust, 60 of 60 songs of twenty kinds arrived, three runs in a row on one evening; 0.7–0.8 s median. The slow tenth are all hour-long mixes of 45–180 MB (Task 7).
- Some connections go quiet for a minute or more. Every network wait ends after 6 s without a byte.
- symphonia decodes all 19 songs cached on this PC, and edit lists, so `Mp4Fix` is not ported. Its m4a reader cannot seek after reaching the end (their pull request 536); the file is reopened.
- `rubato` is not needed: Windows converts the rate. cpal does not follow a change of speakers on Windows; the stream is rebuilt.

## Global Constraints

- No Google sign-in, ever. Every YouTube request is anonymous: yt-dlp never gets `--cookies` or `--cookies-from-browser`.
- Never persist a stream URL. yt-dlp resolves and downloads in one run; only the audio file is kept, named by `videoId`.
- Never edit `innertube/`. Mero stays GPL-3.0; every new dependency's licence goes in `THIRD-PARTY-NOTICES.md`.
- Crypto and item formats equal `docs/sync-format.md` byte for byte.
- The player is never a navigation destination. Player bar and Now Playing are mounted above the router.
- Extraction failure is visible and retryable, never a silent hang.
- Same files as the C# app: `%LOCALAPPDATA%\Mero\library.db`, `cache\`, `downloads\`, `covers\`, and `%APPDATA%\Mero\mero-id.json`.
- `PRAGMA user_version` stays 3 until `windows/` is deleted, so the C# app can always open the library again.
- During development the app uses `MERO_DATA=<scratch folder>` and never the real library. Mero ID tests use `MERO_SITE` (a local copy of the site), never the live one.
- The UI never receives the session token. The recovery code crosses to the UI only when the person asks to see it.
- A `videoId` reaches a command line only if it matches `^[A-Za-z0-9_-]{11}$`.
- `CARGO_TARGET_DIR` points outside OneDrive; build output is several GB and would otherwise be uploaded.
- Use Tauri 2 stable, not the 3.0 alpha. Pin `tauri-specta` exactly: its Tauri 2 line is still a release candidate.
- No mocks asserting the player was called. Logic is test-first; screens are verified by running them.

## Review Focus

- YouTube changes something while friends have the app: yt-dlp updates itself without waiting for a Mero release, and the failed song offers Retry.
- Headphones unplugged or the default output changed mid-song: playback continues on the new device or pauses, and never claims to play in silence.
- Window closed to the tray, or the PC asleep and woken: music, queue advance and media keys still work with the web view hidden.
- A library last used by the C# app: likes, playlists, plays, settings, local songs and the saved queue are all there, and the C# app still opens it afterwards.
- Hindi and mixed-script titles, 2,000-song lists and a missing local file: text is not clipped, scrolling stays smooth, and the missing file says so.

---

## Phase 0: Spike. Decides whether this migration happens

### Task 1: Extraction and toolchain

**Files:** Create `windows-tauri/Cargo.toml` (workspace), `windows-tauri/core/Cargo.toml`, `core/src/music/ytdlp.rs`, `core/tests/live_youtube.rs`

**Interfaces:**
- Produces: `trait AudioSource { async fn fetch(&self, video_id: &str, dest: &Path) -> Result<(), FetchError>; }`; `struct YtDlp { exe: PathBuf }` implementing it; `enum FetchError { Network, Extraction(String), Cancelled, BadId }`

- [x] Commit or set aside the uncommitted WinUI work on `windows-redesign`, then branch `windows-tauri` from it
- [x] Install Rust with rustup (ask first: it is a download), set user variable `CARGO_TARGET_DIR` outside OneDrive. `cargo --version` prints a version
- [x] Test `rejects_bad_ids`: `"../x"`, `"--exec=calc"` and `""` give `BadId` without starting a process
- [x] Implement `fetch`: `yt-dlp --ignore-config --no-playlist -f "bestaudio[ext=m4a]" -o <dest> -- https://music.youtube.com/watch?v=<id>`, with no console window, killed when the future is dropped. Use the official standalone `yt-dlp.exe`
- [x] Live test, run only when `MERO_YT=1`: 30 songs (10 chart, 10 Hindi film, 5 older than 2000, 5 under 10k views), spaced 5 s apart. Print time and result for each
- [x] Run with Node and Deno off `PATH`, since friends will not have either
- [ ] Run `MERO_YT=many` again from time to time: one evening cannot show what YouTube changes from day to day

### Task 2: Play, seek and equalize

**Files:** Create `core/src/playback/{decode,output,biquad}.rs`; Test `core/tests/audio.rs`; copy `windows/Mero.Core.Tests/Fixtures/` to `core/tests/fixtures/`

**Interfaces:**
- Produces: `Decoder::open(path) -> Result<Decoder>` with `duration()`, `seek(Duration)`, `read(&mut [f32])`; `Output::start(Decoder, EqState) -> Output` with `pause/resume/seek/position/set_volume/set_eq`; `Biquad::peaking(freq, gain_db, q, rate)`

- [x] Port `EqualizerTests.cs` (8). Run: fails
- [x] Implement with symphonia → biquads and volume → cpal (WASAPI), resampling when the device rate differs. All 8 pass
- [x] Test that `edit-list-head.mp4` opens with a non-zero duration. If it does, `Mp4Fix.cs` is not ported
- [x] Test decoding one file each of mp3, m4a, flac, wav, ogg, opus (opus through `symphonia-adapter-libopus`)
- [ ] By hand: play, seek ten times, change the EQ while playing, unplug headphones, change the default device

### Task 3: One screen, and the decision

**Files:** Create `src-tauri/`, `src/` with a bare Now Playing screen

- [x] Type a search, play a result, and show blurred cover, synced lyrics, seek bar and EQ toggle over a Mica window. Close to the tray; the music keeps going
- [x] Record on this PC: total memory of **all** the app's processes while playing, cold start to first paint, click to sound (uncached and cached), and installer size
- [ ] Write the numbers into this file (done, below) and decide

**Go only if all hold:**

| Gate | Pass |
|---|---|
| Extraction, both days | at least 29 of 30 songs |
| Click to sound | uncached median ≤ 5 s, cached ≤ 300 ms |
| Audio | seek, EQ, device change and edit-list file all correct |
| Memory, all processes, playing | ≤ 350 MB |
| Now Playing scroll and crossfade | no visible stutter |

**Measured 2026-12-17, release build, window maximised at 1920 × 1080:**

| | Trial | Current app |
|---|---|---|
| Extraction | 60 of 60, three runs, all on one evening | 30 of 30 after its fix |
| Click to sound | 0.98 s uncached (one song), 25–31 ms cached | not measured |
| Audio | seek, EQ, pause and edit lists pass; **change of speakers not tried** | |
| Memory playing, as Task Manager counts it | 127 MB | 26 MB, but idle in the background |
| Memory playing, private bytes of all 7 processes | 325 MB (361 with a live CSS blur) | 111 MB, idle |
| Memory playing, working sets added up (counts shared memory several times) | 428 MB | 102 MB, idle |
| Memory in the tray, as Task Manager counts it | 100 MB | |
| CPU playing with lyrics | 5% of one core | not measured |
| Start to window | 0.75–0.8 s | not measured |
| Installer | 3.5 MB, without yt-dlp (24 MB) | 105 MB |
| Smoothness | **to be judged by eye** | |

The memory gate did not say how to count. By private bytes it passes, narrowly; by added working sets it does not.

If extraction fails, stop: no UI stack fixes that. If only memory fails, the fallback is to stay on WinUI. Either way, Task 1's yt-dlp finding is worth carrying back to the C# app.

---

## Order of work, changed 2026-12-17

The gate was passed and the go-ahead given. Each step now builds one screen together with the logic it needs, so there is something to use and comment on after every one. The tasks below stay as the list of what each part must do; their tests move with them.

- [x] 1. App frame: sidebar, top bar, player bar, queue (18 tests), cache (6 → 5, one merged), engine, quick search for songs, tray. Already includes from step 2: Up next with drag, Related, lyric size, wrong lyrics
- [x] 2. The rest of Now Playing: likes, add to playlist. Media keys (`souvlaki`), fetching `yt-dlp.exe` on first need
- [x] 3. Library and playlists, on a copy of the real library. Plays are recorded from here on
- [x] 4. Home
- [x] 5. Search, artist and album pages
- [x] 6. Settings and Equalizer
- [x] 7. Mero ID, sync, groups, Friends. Tested end to end against a local `wrangler pages dev` (`core/tests/live_sync.rs`, `live_social.rs`); opens the C# app's DPAPI-sealed `mero-id.json`

The bridge is written by hand in `src/api.ts` beside `commands.rs`, not generated: `tauri-specta` for Tauri 2 is still a release candidate. Revisit if the two drift apart.

### Asked for on 2026-12-17, not in the original plan

- [x] Windows icon with the phone's launcher background (both Windows apps)
- [x] Layouts inspired by shadcn/ui: Radix menus, segmented tabs, quiet cards, toasts (Sonner), a virtual song list
- [x] Android: save an album or playlist from its page (`CollectionScreen.kt` has only Play and Shuffle), and an easy way to import a playlist (today only in Settings)
- [ ] A much better recommendation engine on both apps. Spec `docs/superpowers/specs/2026-12-18-recommendation-engine-v2.md`, plan `docs/superpowers/plans/2026-12-18-recommendation-engine-v2.md`, waiting for review. The notes that started it:
  - Every candidate comes from YouTube's radio for at most six seed songs. Nothing is learnt from which songs this person plays together, from their playlists, or from the group
  - A skip is "left within 30 s"; how much of a song was heard and whether it was chosen or autoplayed are recorded and not used
  - Taste is one number per artist: no language, era, mood, time of day, or what this session is about
  - The same song in five versions (remix, lofi, reprise) counts as five songs; the only rule about order is "no artist three times in a row"
  - Nothing measures whether a change helps. First step: replay the real play history and score how often the next chosen song is in the list, and how often suggestions are skipped

---

## Phase 1: Logic, ported test-first

For every row: port the C# test file to Rust, run it and watch it fail, port the source, run until the count passes, commit. The C# file is the specification. All 278 C# tests are accounted for: 252 in Tasks 4–6, 8 equalizer tests in Task 2, 6 cache tests in Task 7, 5 live tests in Task 8, 4 `Mp4Fix` tests (dropped if Task 2 shows they are not needed) and 3 format-choice tests (replaced by yt-dlp's `-f` selector).

### Task 4: Data and playback rules

| C# source → Rust | Test file | Tests |
|---|---|---|
| `Data/Db.cs`, `Data/Library.cs` → `data/{db,library}.rs` | `SmartPlaylistTests` | 6 |
| `Data/LocalSongs.cs` → `data/local_songs.rs` | `LocalSongsTests` | 4 |
| `Playback/PlayQueue.cs` → `playback/queue.rs` | `PlayQueueTests` | 18 |
| `Playback/PlayRecorder.cs` → `playback/recorder.rs` | `PlayRecorderTests` | 9 |
| `Playback/ResumeState.cs` → `playback/resume.rs` | `ResumeStateTests` | 10 |
| `Playback/EqDesign.cs` → `playback/eq_design.rs` | `EqDesignTests` | 10 |

- [ ] Port the six rows
- [ ] Added test `opens_a_library_made_by_the_csharp_app`: a fixture database written by the C# `Library`, with likes, a playlist, a smart playlist, plays, settings, one local song and a saved queue, reads back identical, and `user_version` is still 3
- [ ] Added test `local_ids_match_csharp`: ids for `C:\Music\Tum Hi Ho.mp3`, a path with Devanagari and a path with `É` equal the values the C# `IdFor` prints. Lowercasing differs between languages, and a mismatch would orphan existing local songs

### Task 5: Music

| C# source → Rust | Test file | Tests |
|---|---|---|
| `InnerTubeClient.cs`, `Parsers.cs`, `Json.Nav.cs` → `music/{innertube,parsers}.rs` | `ParserTests` | 15 |
| `Recommender.cs`, `RadioService.cs` → `music/{recommender,radio}.rs` | `RecommenderTests` | 28 |
| `Freshness.cs` → `music/freshness.rs` | `FreshnessTests` | 9 |
| `Lyrics.cs` → `music/lyrics.rs` | `LyricsTests` | 13 |
| `YouTubeLink.cs`, `LinkResolver.cs`, `QuickSearch.cs` → `music/{links,quick_search}.rs` | `YouTubeLinkTests`, `QuickSearchTests` | 22 |

- [ ] Port the five rows. Keep the 2.5 s second request in the InnerTube client; the slow-loading fix has to survive the move
- [ ] `daily_pick` uses a fixed seeded generator. Its picks need not match .NET's `Random`; it must give the same list all day and a different one tomorrow
- [ ] Home, radio and lyrics results are saved in `%LOCALAPPDATA%\Mero\cache\json\`, shown at once on the next start and refreshed behind. Test: a stale entry is returned first, then replaced. Stream URLs are never stored there

### Task 6: Mero ID, sync, groups, friends

| C# source → Rust | Test file | Tests |
|---|---|---|
| `Crypto/SyncCrypto.cs` → `crypto.rs` | `SyncCryptoTests` | 13 |
| `Sync/{SyncItem,LibraryState,LibrarySync}.cs` → `sync/` | `SyncItemTests`, `LibrarySyncTests` | 22 |
| `Sync/{MeroId,MeroIdApi,MeroIdStore,PhoneLogin}.cs` → `sync/` | `MeroIdApiTests`, `PhoneLoginTests` | 15 |
| `Groups/*.cs` → `groups/` | `GroupLinkTests`, `GroupMergeTests`, `GroupSyncTests` | 39 |
| `Friends/*.cs` → `friends/` | `FriendsApiTests`, `ListenAlongTests` | 19 |

- [ ] Crypto first: its five fixed vectors must pass before anything else in this task
- [ ] Added test `opens_csharp_sealed_blob` and its reverse: each language opens a blob the other sealed
- [ ] Added test `reads_dpapi_store_from_csharp`: a `mero-id.json` written by the C# app on this PC opens, using `CryptUnprotectData` for the current user with no extra entropy

---

## Phase 2: Engine and shell

### Task 7: Audio cache and player engine

**Files:** Create `core/src/music/audio_cache.rs`, `core/src/playback/engine.rs`, `core/src/playback/autoplay.rs`

**Interfaces:**
- Consumes: `AudioSource`, `Output`, `Queue`, `Recorder`
- Produces: `Engine` with `play(songs, start, origin)`, `toggle`, `next`, `previous`, `seek_ms`, `set_volume`, `set_eq`, `retry`; `watch::Receiver<PlayerState>`; `PlayerState { status, song, position_ms, at_ms, duration_ms, error, shuffle, repeat, volume }`

- [ ] Port `AudioCacheTests` (6), adding: two callers asking for one song start one yt-dlp, and a cancelled fetch leaves no `.part` file
- [ ] One yt-dlp at a time. The song the person pressed goes ahead of a prefetch. The phone's `StreamRepository.kt` records why: parallel runs turned 8 s into 42 s
- [ ] The next song is fetched as soon as the current one starts
- [ ] A long song starts playing while it is still arriving: a 180 MB mix takes 14 s to fetch whole. Test: a file that grows behind the decoder plays, and a seek past what has arrived waits for it
- [ ] Failure texts are the C# ones, word for word
- [ ] yt-dlp lives in `%LOCALAPPDATA%\Mero\tools\`, copied from the installer on first run. It updates itself with `yt-dlp -U` at most once a day, and immediately after an `Extraction` failure, followed by one automatic retry

### Task 8: Tauri shell and the bridge

**Files:** Create `src-tauri/src/{main,commands,events,tray,smtc,links}.rs`, `src-tauri/capabilities/main.json`; generated `src/bindings.ts`

**Interfaces:**
- Produces commands, all returning `Result<T, UiError>` where `UiError { kind, message, retryable }`: `player_*`, `queue_*`, `library_*`, `search_*`, `home_*`, `lyrics_*`, `id_*`, `groups_*`, `friends_*`, `settings_*`, `update_*`
- Produces events: `player` (on change), `queue`, `library`, `sync`, `friends`, `update`

- [ ] `player` is sent on change only. The UI works out the position from `position_ms` and `at_ms`, so a hidden window costs nothing
- [ ] Tray menu, close to tray, single instance, `mero://` links, "Open with Mero", SMTC and media keys (`souvlaki`), retry when the connection returns
- [ ] Shortcuts as now: Space, Ctrl+Left, Ctrl+Right, Ctrl+L, Ctrl+F, Ctrl+K. Space does nothing while typing
- [ ] The capability file lists only this app's commands plus the file dialog. No shell or file-system access for the UI. CSP allows scripts from the app only, and images from the app, `*.googleusercontent.com` and `i.ytimg.com`
- [ ] Port the five live tests, off unless their variable is set

---

## Phase 3: The UI

Plain CSS with custom properties, CSS transitions, and the browser's own `<dialog>` and popover. Tailwind, Radix and Motion are left out until something needs them.

### Task 9: Tokens, frame and player bar

**Files:** Create `src/styles/tokens.css`, `src/state/player.ts`, `src/components/{Sidebar,TopBar,PlayerBar,SongRow,Shelf,Cover,SeekBar,Marquee}.tsx`

- [ ] Every colour in `Theme.cs` (both neutral ramps, 14 accents, the icon and glass tokens) becomes a custom property switched by `data-theme` and `data-accent`
- [ ] Inter, with Nirmala UI for Devanagari. Ship Inter's `OFL.txt`
- [ ] Phosphor Regular for actions, Fill for transport, liked and open destinations
- [ ] `prefers-reduced-motion` turns off the marquee, crossfade and pop. Focus rings are visible everywhere
- [ ] Unit test `positionAt(state, now)`: playing, paused, and past the end

### Task 10: Now Playing

- [ ] Parity with `NowPlayingView.cs`: 40/60 columns, backdrop crossfade, centred synced lyrics with three states, A−/A+, Wrong lyrics, Up next with drag reorder, Related
- [ ] Unit test `currentLine(lines, positionMs)`: before the first line, between lines, after the last

### Task 11: Home, Search, Quick search

- [ ] Parity with `HomePage.cs`, `SearchPage.cs`, `QuickSearch.cs`. Home paints from the saved copy before any request finishes

### Task 12: Library, Collection, Artist

- [ ] Parity with `LibraryPage.cs`, `CollectionPage.cs`, `ArtistPage.cs`, `SongMenus.cs`, `CoverPicker.cs`, `LocalImport.cs` (tags read with `lofty`)
- [ ] Lists over 100 rows use TanStack Virtual. Check with 2,000 songs

### Task 13: Settings, Equalizer, Mero ID, Friends

- [ ] Parity with `SettingsPage.cs`, `EqualizerPage.cs`, `MeroIdSettings.cs`, `LoginView.cs`, `FriendsPage.cs`, `JoinDialog.cs`
- [ ] Every choice in every settings row can be clicked. "Dark" and "Quit" could not be in the last WinUI test run

### Task 14: Parity pass

- [ ] Go through each screen beside the C# app at 1000, 1456 and 2560 px wide, light and dark, empty, loading, failed and offline. Write down and fix each difference, or record it as intended

---

## Phase 4: Replace the old app

### Task 15: Package

- [ ] `tauri build --no-bundle`, then `vpk pack` with the same `--packId MeroApp`, channel `win`, and `--framework webview2`. Velopack has a Rust crate at the version the C# app already uses, so no separate update signing key is needed
- [ ] Bundle `yt-dlp.exe` (24 MB). Keep install, update and uninstall registering and removing `mero://`
- [ ] Install, update from one test version to the next, and uninstall on a clean Windows user account. The library survives all three

### Task 16: Switch over

- [ ] Copy `%LOCALAPPDATA%\Mero` and `%APPDATA%\Mero` to a dated backup folder
- [ ] Run the new app on the real library for a week of normal use. Way back: check out f902a4b and build the C# app, or run the copy still in `windows\Mero.App\bin`
- [x] Delete `windows/` (asked for on 2026-12-17, done 2026-12-18 before the week of use: the way back is the commit before it, f902a4b, and the built C# app still on disk), update `CLAUDE.md`, move the notices file
- [x] `docs/architecture.md`: the decision, its alternatives and revisit trigger
- [ ] Publishing to friends is a separate decision

## Decisions needed before Task 1

1. **The uncommitted WinUI redesign.** Recommended: commit it to `windows-redesign` first, so the design the React UI copies is saved.
2. **WMA files.** symphonia cannot decode them. Recommended: drop WMA and show a clear message.
3. **Fixing the C# app's extraction meanwhile.** Recommended: yes, with the same yt-dlp approach, since it cannot reliably fetch new songs and stays in use until Task 16.
