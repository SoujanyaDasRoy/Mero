# Mero for Windows Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (inline). Steps use checkbox (`- [ ]`) syntax.

**Goal:** A WinUI 3 / C# Windows app that looks like the phone app, plays YouTube Music anonymously, and shares the library through the Mero ID.

**Architecture:** `windows/` holds `Mero.Core` (all logic, net9.0, xUnit-tested), `Mero.Core.Tests`, and `Mero.App` (WinUI 3, thin). Wire formats are fixed by `docs/sync-format.md`.

**Tech Stack:** .NET 9, Windows App SDK (self-contained), NAudio, YoutubeExplode, Microsoft.Data.Sqlite, QRCoder, Velopack, xUnit.

**Spec:** `docs/superpowers/specs/2026-12-06-mero-windows-design.md`

## Global Constraints

- Never persist a stream URL; resolve at play time; cache/download keys are `videoId`.
- Never edit `innertube/`; no Google sign-in; every request anonymous.
- The player is never a navigation destination: it lives above the navigation `Frame`.
- Extraction failure is visible and retryable in the UI.
- Crypto and item formats equal `docs/sync-format.md` byte for byte; its test vectors are tests.
- Logic with edge cases is test-first in `Mero.Core.Tests`; screens are verified by running them. No mocks asserting the player was called.
- Commits end with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`; stage specific files.
- Build/test: `dotnet test windows/Mero.Core.Tests`; app: `dotnet build windows/Mero.App -c Debug -p:Platform=x64`.

## Review Focus

- A song that has only Opus/WebM streams: falls back or shows a retryable error, never silence.
- Stream URL expiring mid-song (6 h): re-resolve at the failed position.
- Previous with an empty history / shuffle on: restarts the song / no history.
- Sync while offline, logged out elsewhere, over the daily quota: library untouched, status explains.
- Two PCs and a phone editing the same playlist: merged, none lost.
- Window narrower than 900 px: rail collapses, nothing clipped.

---

## Phase 0: Spike — decides the audio engine

### Task 0: Skeleton and a playing song

**Files:** Create `windows/Mero.sln`, `windows/Mero.Core/Mero.Core.csproj`, `windows/Mero.Core.Tests/…csproj`, `windows/Mero.App/Mero.App.csproj`, `windows/spike/` (throwaway console, deleted after).

**Interfaces:** Produces the three projects and the verdict in the spec's revisit trigger.

- [ ] Create the three projects (Core `net9.0`; App `net9.0-windows10.0.19041.0`, `WindowsAppSDKSelfContained`, `WindowsPackageType=None`, x64) and confirm `dotnet build` of Core and App passes.
- [ ] Spike console: resolve an audio-only AAC stream for a known video id with YoutubeExplode, open its seekable stream in `StreamMediaFoundationReader`, play with `WasapiOut`, seek, apply a 10-band `NAudio.Extras.Equalizer`. Run and listen/measure (position advances, seek works, no exception).
- [ ] Record the verdict in the spec's table; commit. If it fails, switch the engine to LibVLCSharp before Phase 4.

## Phase 1: Crypto and Mero ID client (`Mero.Core/Crypto`, `Mero.Core/Sync`)

### Task 1: SyncCrypto
**Files:** `Crypto/SyncCrypto.cs`, `Mero.Core.Tests/SyncCryptoTests.cs`
**Interfaces — Produces:** `SyncCrypto.NewRecoveryCode()`, `NewToken()`, `TokenHash(string)`, `Keys(string recovery)` → `{Proof, Slot(kind,key), Seal(json), Open(blob), OpenOrNull}`, `PinKeys(pin, username)` → `{Auth, Wrap(R), Unwrap(w)}`, `LoginKeys.Generate()` → `{PublicKey, Open(sealed)}`, `SealTo(pub, R)`, `Check(pub)`.
- [ ] Tests (the vectors in `docs/sync-format.md` §8 plus seal/open round trip, wrong-key open throws, `SealTo` ↔ `LoginKeys.Open`, `Check` of a `SealTo` pubkey, recovery code alphabet and length). Run: fail.
- [ ] Implement with `System.Security.Cryptography` (HMACSHA256, AesGcm, ECDiffieHellman P-256, Rfc2898DeriveBytes.Pbkdf2). Run: pass. Commit.

### Task 2: Items and Mero ID API
**Files:** `Sync/SyncItem.cs`, `Sync/MeroIdApi.cs`, tests.
**Interfaces — Produces:** `SyncItem(Kind, Key, Value?)` with `Hash`, `Json(at)`, `Parse`; `IMeroIdApi` (same operations as the phone's interface, `Result`-style returns or typed exceptions `LoggedOut`, `WrongPin`, `Locked`, `UsernameTaken`, `Quota`, `Gone`); `HttpMeroIdApi`.
- [ ] Tests: item JSON round trip, tombstone, hash stability; API error mapping with a stub `HttpMessageHandler` (401 unauthorised → LoggedOut, 401 with `left` → WrongPin, 409, 404, 429 locked/quota).
- [ ] Implement; commit.

## Phase 2: Library store and sync engine

### Task 3: SQLite store
**Files:** `Data/Db.cs`, `Data/Library.cs`, tests.
**Interfaces — Produces:** tables `songs, playlists, playlist_songs, smart_playlists, play_events, sync_state, settings`; `Library` methods mirroring the phone DAO queries the sync needs (`LikedNow`, `PlaylistsNow`, `PlaylistEntriesNow`, `OwnPlaysSince`, `SyncState`, `PutSyncState`, …) and the writes `LibraryState.Apply` needs.
- [ ] Tests on an in-memory database: like/unlike, playlist CRUD with ordering, play event insert/delete-by-device-day, migration from version 0 creates everything.
- [ ] Implement with `PRAGMA user_version` migrations; commit.

### Task 4: LibraryState + LibrarySync + MeroId + store
**Files:** `Sync/LibraryState.cs`, `Sync/LibrarySync.cs`, `Sync/MeroId.cs`, `Sync/MeroIdStore.cs` (DPAPI), tests with a `FakeSite`.
**Interfaces — Produces:** same behaviour as the phone's classes (see `app/.../data/sync/`): `Snapshot`, `Apply`, `IsOwn`, `Sync()` with baseline rules, `Ensure/EnsureAndSync/TurnOn/TurnOff/SetCredentials/LogIn/LogInWithRecoveryCode/StartHere/Me/LogOut*/LoginRequest`.
- [ ] Port the phone's 13 `LibrarySyncTest` cases (two devices converge, edit vs remote, deletes, partial push failure resends, quota, logged out keeps library, plays of other devices applied, own plays not duplicated, prefs, covers).
- [ ] Implement; run pass; commit.
- [ ] Live round trip against `wrangler pages dev` (local PEPPER): a PC library syncs with an account made by `test-id.py`'s proof. Record the result.

## Phase 3: Music client (`Mero.Core/Music`)

### Task 5: InnerTube client and parsers
**Files:** `Music/InnerTubeClient.cs`, `Music/Parsers/*.cs`, `Mero.Core.Tests/Fixtures/*.json`, tests.
**Interfaces — Produces:** `Song(Id, Title, Artist, ArtistId?, Album, AlbumId?, DurationSec, ThumbUrl?)`; `ISearch { Songs(q), Suggestions(q), Everything(q) }`; `Radio(videoId)`, `Artist(id)`, `Album(id)`, `Playlist(id)`, `Home()`, `Lyrics(song)`.
- [ ] Capture real responses (anonymous POSTs to `music.youtube.com/youtubei/v1/{search,next,browse}` with the `WEB_REMIX` context) into fixtures; write parser tests against them; implement parsers; commit.
- [ ] Lyrics: same source as `LyricsRepository.kt`; parse synced (LRC) and plain.

### Task 6: Stream resolver
**Files:** `Music/StreamResolver.cs`, tests for format choice.
**Interfaces — Produces:** `Resolve(videoId) → ResolvedStream(Stream, Format, Bitrate)`; `ChooseFormat(IEnumerable<AudioStreamInfo>)` (AAC/M4A highest bitrate preferred, Opus only if allowed).
- [ ] Tests for `ChooseFormat`; implement with retry and a typed `ExtractionFailed` error; commit.

## Phase 4: Playback

### Task 7: Queue with history
**Files:** `Playback/PlayQueue.cs`, tests (port `PlayHistoryTest`).
- [ ] Tests: history kept ≤ 50, songs before the tapped one dropped, no history when shuffle, Previous after the 3-second rule restarts, repeat modes. Implement; commit.

### Task 8: Engine, EQ, SMTC
**Files:** `Playback/PlayerEngine.cs`, `Playback/Equalizer.cs`, `Mero.App/Smtc.cs`.
- [ ] Engine on the Phase 0 result: `Play(song)`, `Pause`, `Seek`, `Volume`, `Position`, events `Ended/Failed/PositionChanged`; on `Failed` after expiry re-resolve at position once, then surface the error.
- [ ] EQ presets mapped from `EqPresets.kt` by frequency; preamp.
- [ ] SMTC (`SystemMediaTransportControlsInterop.GetForWindow`): metadata, buttons, media keys. Run and press the keys; commit.

## Phase 5: App shell and screens

### Task 9: Tokens, shell, player bar
- [ ] `Tokens.xaml` from `Theme.kt` values (12 accents, dark/light surface ramps); `MainWindow` with Mica, left rail (Home/Search/Library/Settings), content `Frame`, **player bar above the frame**, Now Playing overlay; run and screenshot against the phone design (`docs/design/Mero.dc.html`).
### Task 10: Search, Library, Playlist, Album, Artist
- [ ] Each page bound to `Mero.Core` view models; right-click song menu; keyboard (Enter plays, Space pauses, arrows move tabs); run each page; commit.
### Task 11: Now Playing, lyrics, queue
- [ ] Large cover with cover-derived tint, synced lyrics scrolling, queue list with drag reorder; commit.

## Phase 6: Mero ID in the app

### Task 12: First-run login and Settings → Mero ID
- [ ] Login page: QR (QRCoder) + code for "Log in with your phone", username/PIN, recovery code, "Start on this PC"; polls `/result`; shows the 4-digit check when relevant.
- [ ] Settings rows mirroring the phone (status, username/PIN, recovery code behind Windows Hello, devices, log out, turn off). First-run notice. Sync scheduler: on start, every 5 min while open, 45 s after local change.
- [ ] End-to-end with a real phone build: log in by QR, like on one, see it on the other.

## Phase 7: Remaining features

### Task 13: Group playlists (port `GroupSync`/`GroupMerge`), link handler.
### Task 14: Downloads (`%LOCALAPPDATA%\Mero\downloads`), `dl` items from the phone shown and fetchable.
### Task 15: Your Mix and Home (port taste maths from `Recommender.kt` with tests).
### Task 16: Equalizer screen, Settings (accent, theme, tray behaviour), tray icon, single instance.

## Phase 8: Ship

### Task 17: Velopack packaging and update check
- [ ] `vpk pack` to `Setup.exe` + release files; update source = the repo's GitHub releases; verify install, update, uninstall on this PC; README/privacy text; `LICENSES/`. Release only when the user asks (ship-release flow for the APK stays separate).
