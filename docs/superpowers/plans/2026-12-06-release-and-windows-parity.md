# Release plan and Windows parity

**Status:** plan, 2026-12-06 · **Builds on:** `2026-12-06-mero-windows-app.md` (phases 0–8 done) · **Spec:** `../specs/2026-12-06-mero-windows-design.md`

## Where things stand

- Android Mero ID, sync, "Previous goes back", Library opens on Playlists, the backend and the whole Windows app are on
  the local branch `mero-id` (nothing pushed, no PR). `main` is 3 doc commits ahead of `origin/main`. Latest release: v1.15.0.
- The backend with Mero ID is **not deployed** (needs the `PEPPER` secret, which only the owner creates).
- The Windows app plays, syncs, shows devices, can log them out. It is missing many phone features (matrix below).

## Release method

**One gate, one day: Android 1.16.0 and Windows 1.0.0 are published together, only when the gate is green.**
Why: the phone's silent Mero ID sign-up and the PC's login are two halves of one feature; releasing the phone first
makes every friend's phone try a backend that is not there, releasing the PC first has nothing to log in to.

Merging and releasing are separate things: merging puts the work on `main` (safe, friends only ever get GitHub
*releases*); releasing is a tag + assets. So work is pushed, reviewed and merged now, and the release waits.

### Steps

1. **Now:** push `mero-id`, open a PR into `main`, review it, merge. No tag, no APK, no installer.
2. **Backend live** (owner): create `PEPPER`, then I run the remote migration, deploy Pages, and run `test-id.py`
   and `test-groups.sh` against `https://meroapp.pages.dev`.
3. **Windows parity phases 9–13** (below), each committed and run in the real app.
4. **Gate checks** (all must hold):
   - [ ] Backend live and both test scripts pass against it.
   - [ ] A real phone and the PC share one Mero ID: like / playlist edit / group on one shows on the other (owner tests the phone side).
   - [ ] Devices list shows both; "log out this device" on one makes the other say it is logged out and keep its library.
   - [ ] Windows app used for a few days without a crash in `crash.log`.
   - [ ] All "Do" rows in the matrix below are done and run.
5. **Release** (owner approves each): bump Android to 1.16.0 (versionCode 22), `ship-release` skill builds the signed
   APKs (owner handles the keystore); Windows: `windows/pack.ps1 -Version 1.0.0`, upload `Releases/*` to the GitHub release.
6. **Where the Windows files go:** a *separate* GitHub release tagged `win-v1.0.0`, marked **pre-release**. Reason:
   Obtainium follows the latest non-pre-release; a Windows-only release must never become "latest" without an APK.
   The Windows updater therefore lists pre-releases (`GithubSource(..., prerelease: true)`) and skips releases that
   have no `releases.win.json`. Re-check this against the first real release before announcing.
7. Unsigned installer for now (SmartScreen: More info → Run anyway). SignPath Foundation (free for open source) is the
   upgrade path if wanted; owner applies.

**Hotfix caution:** once merged, `main` carries the silent Mero ID sign-up. A 1.15.x hotfix must be cut from the
`v1.15.0` tag (branch `release/1.15`), not from `main`, until the gate has passed.

## Parity matrix: every phone feature, what Windows does

**Do** = build it; **PC form** = built differently because a PC is not a phone; **No** = cannot or should not exist on a PC.

| Phone feature | Windows today | Decision |
|---|---|---|
| Stream YouTube Music, controls, media keys | yes | done |
| Queue reorder, shuffle, repeat, Play next / Add to queue | yes | done |
| Taste-based queue, keeps playing when queue ends | yes | done |
| Resume where you were after reopening | no | **Do** (phase 9) |
| Playback speed 0.75–2× | no | **Do** (phase 13; pitch-corrected, approximate) |
| Choose where it plays (output device) | no | **Do** (phase 13) |
| Four Now Playing layouts | one | **Do** two: Classic and Immersive (phase 13); others **No** |
| Podcasts: search, categories, episodes, play from feed | no | **Do** (phase 12) |
| Local music ("On this phone") | no | **Do** as "On this PC": add files/folders, played in place (phase 9) |
| Open an audio file with Mero | no | **Do** (command-line argument, file association optional) |
| Search: songs/albums/artists/playlists | yes | done |
| Search: podcasts, find a song from lyrics, endless results, history of opened items | no | **Do** (phase 9/12) |
| Voice search, "Hey Google" | no | **No** |
| Paste a YouTube link and it plays | no | **Do** (phase 9) |
| Library: liked, downloads | yes | done |
| Library: recently played, most played | no | **Do** (phase 9) |
| Playlist description; own cover | cover yes | **Do** description (phase 9) |
| Smart playlists | no | **Do** (phase 9; sync already carries them) |
| Import YouTube Music / Spotify playlist | no | **Do** (phase 10) |
| Home: moods, Made for you, Jump back in, On repeat, More like…, artist shelves | Your Mix, likes, YouTube shelves | **Do** (phase 11) |
| Lyrics: synced, tap a line to jump, pinch resize, search with own words | synced only | **Do** (phase 9) |
| EQ: 10 bands, presets, preamp | yes | done |
| EQ: drag frequency and width; profiles for headphones / speaker; crossfeed; loudness matching | no | **Do** (phase 13) |
| Beat haptics, Android Auto, Material You, home-screen icon | n/a | **No** |
| Twelve accents, system/light/dark | yes | done |
| Pure black theme | no | **Do** (phase 13) |
| Gestures (swipes, double-tap, pinch) | n/a | **PC form**: right-click menu, keyboard (Space, arrows, Ctrl+L like), double-click cover |
| Backup (auto, manual) | no | **PC form**: Mero ID is the backup; add manual "Export library to a file / Import" (phase 10) |
| Share a song / playlist as card + link | copy link only | **Do** copy link for songs, playlists, groups (phase 10); picture card **No** |
| Group playlists | yes | done |
| Song reminders, battery exemption | n/a | **No** |
| Resilience: recover from dropped connection, resume after other audio | partial | **Do** (phase 9) |
| Updates banner | Settings button | **Do** banner on Home + startup check (phase 13) |
| **Mero ID: devices listed, log out one / others, turn off** | yes | done; verify end to end (gate) |

## Phases

Each phase ends with something running, tested where logic has edge cases, and committed.

- **9 Everyday library and listening (done, branch `windows-parity`):** resume; recently/most played; playlist description; smart playlists (rules
  from `SmartPlaylistRow`); On this PC; paste-a-link; lyrics tap/zoom/search; reconnect on network loss; keyboard shortcuts.
  Built: Recent / Most played tabs, smart playlists (create, open, delete), playlist description + rename + remove-song, resume
  (queue and spot, saved every 5 s), paste a YouTube link in Search, lyrics A−/A+/Ctrl+wheel and search with your own words,
  On this PC (add files/folder, play in place, never synced), Open-with-Mero for audio files, Space / Ctrl+←→ / Ctrl+L / Ctrl+F,
  retry when the network returns. "Resume after other audio" is **PC form**: WASAPI shared mode mixes with other apps, nothing pauses us.
  Not done: file association registration (Open with works; double-click default does not).
- **10 Import, share, export:** YouTube Music playlist import; Spotify import (own client id in Settings, like the phone);
  copy links; library export/import file.
- **11 Home like the phone:** port the shelf builders from `HomeRepository`/`Recommender.kt`.
- **12 Podcasts:** Apple directory search/categories, RSS episodes, play, resume per episode.
- **13 Sound and polish:** speed, output device, EQ profiles and draggable bands, crossfeed, loudness matching, pure
  black, two Now Playing layouts, update banner.
- **14 Gate and release** (above).
