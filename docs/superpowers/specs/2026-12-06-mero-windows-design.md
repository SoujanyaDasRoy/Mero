# Mero for Windows: design

**Status:** design v2 (after challenge), 2026-12-06 · **Builds on:** `2026-12-06-desktop-and-library-sync-design.md` (Mero ID and library sync, whose backend and phone side are done) · **Wire contract:** `docs/sync-format.md`

## Intent

Mero on a Windows PC that looks and feels like Mero on the phone, with the person's library already there
because they logged in to their Mero ID. Free, no ads, anonymous YouTube Music like the phone (no Google
sign-in, spec §3.1). Friends can install it.

## Decisions already made by the user

- **WinUI 3 / C#**: a native Windows 11 app in its own codebase; the UI is redrawn to match the phone, the
  logic is written again in C# (not shared with Kotlin).
- Mero ID: **no one loses data or reinstalls**; sync is on by default after a phone update; merging, never
  replacing (done on the phone, see the parent spec).

## Design v1 (first draft) and what challenging it changed

| v1 said | Challenge | v2 (final) |
|---|---|---|
| Play with Windows' `MediaPlayer` | It has **no equalizer**, and the phone's whole identity is sound. Opus-in-WebM needs an optional codec pack on some Windows installs. | **NAudio** (WASAPI out, Media Foundation decode) so a 10-band EQ + preamp is ours. Streams are chosen as **AAC/M4A** first (always decodable); Opus only if a codec is present. Phase 0 proves play + seek + EQ before anything else is built; if it fails, LibVLCSharp replaces it. |
| Find streams with YoutubeExplode and search with it | YoutubeExplode searches *YouTube*, not *YouTube Music*: wrong results (music videos, covers). | Streams: **YoutubeExplode** (MIT, anonymous). Catalogue (search, radio, artist, album, playlist, lyrics source, home): a **small InnerTube client** in C# (`WEB_REMIX`, anonymous, same endpoints and parsing as the vendored Kotlin one). Only what screens need. |
| Reuse the phone's Room schema and backups | Two schemas to keep identical for no gain: **sync already moves the library** between devices. | PC has its **own SQLite** (Microsoft.Data.Sqlite, plain SQL, no ORM). **No backup-file compatibility**; Mero ID is the way libraries travel. |
| Port the whole phone recommender ("Your Mix") | Big, and the PC needs history first. | Phase 7, after sync delivers the phone's play history: Home = YouTube Music home + "From your likes" + Your Mix built from the same taste maths, ported from `Recommender.kt`. |
| Package as MSIX | Needs a signing certificate to install. | **Velopack** (MIT): per-user `Setup.exe`, no admin, delta updates from the same GitHub release the APK is on. Unsigned (SmartScreen "More info → Run anyway"), as the phone's APK is unsigned by Play. |
| yt-dlp fallback like the phone | A second extractor to bundle and keep in step. | **Not at first** (YAGNI): YoutubeExplode is updated by bumping a NuGet version, the same way `innertube` is re-synced. Add `yt-dlp.exe` only if extraction breaks and stays broken. |
| Windows creates its own Mero ID only through the phone | A PC with no phone nearby could not start. | PC login screen offers: **Log in with your phone** (QR), **Username and PIN**, **Recovery code**, and **Start on this PC** (makes its own Mero ID silently, like an updated phone does; a phone can join it later with the recovery code). |
| One big `App` project | Hard to test crypto and sync without a UI. | Three projects: `Mero.Core` (all logic, no UI, xUnit-tested), `Mero.Core.Tests`, `Mero.App` (WinUI 3, thin). |

## Constraints (unchanged and new)

- Never persist a stream URL; resolve at play time. Cache and download keys use `videoId` (CLAUDE.md 2, 5).
- Never edit `innertube/`. The C# client is written against the same public endpoints, not the Kotlin code.
- No Google sign-in; every request anonymous.
- **The player is never a navigation destination** (CLAUDE.md 7): the mini-player and Now Playing live in a
  layer above the navigation `Frame`.
- Extraction failure is visible and retryable in the UI, never a silent hang (spec §9).
- Mero stays GPL-3.0; NAudio (MIT), YoutubeExplode (LGPL-3.0, linked as a NuGet DLL), QRCoder (MIT), Velopack (MIT), Microsoft.Data.Sqlite (MIT) are compatible. Licences ship in `LICENSES/`.
- The recovery code and session token are sealed with **DPAPI** (`ProtectedData`, current user), the Windows counterpart of the phone's Keystore box.
- Targets Windows 10 1809+ and Windows 11, x64 (arm64 later). .NET 9, Windows App SDK (self-contained, no runtime install).

## What the PC app is

Same screens, same names, same tab order as the phone, laid out for a wide window:

- **Left rail** replaces the bottom bar: Home · Search · Library · Settings. Collapses to icons under 900 px.
- **Bottom player bar** (the phone's mini-player, full width): cover, title/artist, like, previous/play/next,
  seek bar with times, queue, volume, expand. Clicking the cover or the expand button raises **Now Playing**
  over the whole window (large cover tinted from its colours as on the phone, synced lyrics, queue tab).
- **Home**: greeting, quick picks, shelves from YouTube Music, "Your Mix" (phase 7).
- **Search**: songs first, then artists/albums/playlists; suggestions as you type; Enter plays; right-click menu.
- **Library**: opens on **Playlists**; tabs Playlists · Songs · Liked · Downloads; **left/right arrow keys and a tab strip** move between tabs (the phone swipes). Smart playlists beside normal ones; group playlists marked as on the phone.
- **Playlist / Album / Artist** pages; **group playlist** join by pasting a link (and `meroapp.pages.dev/g/…` links via a registered URL handler).
- **Song menu** (right-click or `…`): play next, add to queue, add to playlist, like, download, go to artist/album, share link.
- **Queue and history**: everything played stays behind the current song; **Previous goes back through it** (same rule as the phone: `queueWithHistory`, up to 50 behind, none while shuffle is on).
- **Equalizer**: 10 bands + preamp, the phone's presets mapped by frequency; no spatial/DSP extras.
- **Downloads**: to `%LOCALAPPDATA%\Mero\downloads\<videoId>.m4a`; played from disk when present; the library's `dl` items from the phone show as "on your phone", fetchable here with one click.
- **Media keys and the Windows media overlay** through System Media Transport Controls; **tray icon** (play/pause/next/show/quit); single instance; closing the window keeps music playing in the tray (setting).
- **Mero ID**: login screen at first run (see table), Settings → Mero ID mirrors the phone (status, username/PIN, recovery code behind Windows Hello/PIN, devices, log out, approve nothing — approving is a phone act). Sync runs on start, every few minutes while open, and ~45 s after a local change.
- **Updates**: Velopack checks the GitHub release on start; "Update now" restarts into the new version.

Look: the phone's tokens, not Windows' defaults — same accent set (12 accents), same surface ramp
(`surfaceContainer…` as brushes), dark by default with light/system options, same type scale (Material 3
sizes), 20–28 px rounded cards. WinUI 3 provides Mica behind the rail and window caption; everything else is
Mero's own `ResourceDictionary` of those tokens (`Tokens.xaml` generated from the same values as `Theme.kt`).

## Architecture

```
windows/
  Mero.sln
  Mero.Core/            net9.0  — no UI
    Crypto/             SyncCrypto, LoginKeys                 (docs/sync-format.md, vectors)
    Sync/               MeroIdApi, MeroIdStore, LibraryState, LibrarySync, MeroId
    Data/               Db (SQLite), Library (songs, playlists, likes, plays, downloads, settings)
    Music/              InnerTubeClient, SearchRepository, HomeRepository, LyricsRepository, StreamResolver
    Playback/           PlayerEngine (NAudio), Queue (+history), Equalizer, Downloads
    Groups/             GroupApi, GroupSync (port of GroupSync.kt)
  Mero.Core.Tests/      xUnit — vectors, sync engine with a fake site, queue/history, parsers on saved JSON
  Mero.App/             WinUI 3 — pages, tokens, tray, SMTC, deep links, updater
```

Rules: logic with edge cases (crypto, sync merge, queue/history, response parsing, format choice) is built
test-first in `Mero.Core`; screens are verified by running them. No mocks that assert the player was called.

## Phases (each ends with something that runs and is committed)

0. **Spike (done 2026-12-06: NAudio chosen).** Result: YoutubeExplode resolves AAC/M4A (mp4a.40.2, ~128 kbit/s) and Opus/WebM in ~1 s; NAudio 3 `StreamMediaFoundationReader` plays the AAC with seek and a measurable non-silent signal; **it fails (0x8000FFFF) on YoutubeExplode's own streaming `Stream`, so a song is downloaded first (a 3.5 MB song took ~300 ms) into `%LOCALAPPDATA%Merocache<videoId>.m4a` and played from the file** (ceiling: very long tracks wait for the whole file; add progressive playback only if it is noticed). WinUI 3 unpackaged self-contained builds with `dotnet build` and launches. NAudio's own equalizer is gone in v3, so the 10-band EQ is Mero's own biquad chain (port of `Biquad.kt`). Original plan: solution skeleton builds; WinUI window opens; resolve one song with
   YoutubeExplode and play it with NAudio, seek, and apply a 10-band EQ. Output: yes/no on the engine.
1. **Crypto and Mero ID client** in `Mero.Core`, against the vectors in `docs/sync-format.md`.
2. **Library store and sync engine**: SQLite schema, LibraryState snapshot/apply, LibrarySync with the fake site (port of the phone's 13 tests), DPAPI store. A live round trip against a local `wrangler pages dev` with the phone's test script's account.
3. **Music client**: search, suggestions, song info, radio/next, artist, album, playlist, lyrics; saved-JSON fixtures.
4. **Playback**: engine, queue with history, resolver with retry and visible failure, EQ, SMTC, media keys.
5. **App shell and screens**: tokens, rail, player bar, Home, Search, Library, Playlist/Album/Artist, Now Playing + lyrics + queue, song menu.
6. **Mero ID in the app**: first-run login (QR / username+PIN / recovery / start here), Settings → Mero ID, sync status, first-run notice.
7. **Group playlists, downloads, Your Mix, equalizer screen, tray, settings.**
8. **Installer and updates:** Velopack, GitHub release asset, README/privacy text, licences.

## Known ceilings

- Extraction breaks when YouTube changes: bump YoutubeExplode; consider `yt-dlp.exe` later.
- Phone-only sound features (DSP suite, spatial, beat haptics, Android Auto) stay phone-only.
- Installer unsigned: SmartScreen warning on first install.
- x64 only until someone asks for arm64.

## Revisit triggers

- Phase 0 fails to play AAC/M4A, seek, or apply EQ → LibVLCSharp (LGPL, +70 MB) as the engine.
- YoutubeExplode lags YouTube by more than a few days → bundle yt-dlp as the phone does.
- Friends hit SmartScreen as a blocker → buy a code-signing certificate.
