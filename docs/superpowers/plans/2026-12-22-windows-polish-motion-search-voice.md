# Windows polish: lightweight first, then motion, resizing, search and voice

> Written from the owner's notes. Spec for behaviour is the phone where it has one. Order matters: the weight budget
> (section 0) comes first because motion and Whisper both spend it.

**Goal:** a window that is fluid at any size, finds what is said and typed, and stays out of the way: small to install, small in
memory, almost free while music plays in the background, and invisible to a game running next to it.

## 0. Weight budget (measured first, then enforced)

### Baseline, 2026-12-22 (dev machine, debug build, DevTools attached, so these are upper bounds)

| What | Now |
|---|---|
| Release exe | 11.6 MB (installer not yet built) |
| Memory, playing, Home | about 570 MB webview (6 processes, main renderer about 240 MB) + 67 MB app |
| CPU, playing, Home visible | about 40% of one core; with the glow, blur and animations switched off, about 22% (Rust debug engine 7%, webview 17%) |

The webview number is the problem, not the Rust one. A second measurement with a release build and no DevTools comes before
any fix, so the fixes are aimed at what is really there.

### Budgets (a release build, nothing else running)

| State | CPU (of one core) | Memory (app + webview) |
|---|---|---|
| Music playing, window minimized or in the tray | at most 1% | at most 120 MB (webview suspended) |
| Music playing, Home or a list on screen | at most 4% | at most 300 MB |
| Now Playing open with lyrics | at most 8% | at most 320 MB |
| A full-screen game is in front | at most 0.5%, no GPU use | unchanged |
| Installer / installed size | at most 15 MB / 35 MB, and the speech model is never part of either | |

### Tasks

- [x] **0.1 Measure.** `windows-tauri/scripts/measure.ps1`: starts the release build on a scratch `MERO_DATA`, plays a local
  tone, and prints CPU seconds per 10 s and working set for each state in the table, for the app and only the webview
  processes started with that scratch profile. Run before and after every task below; paste the table in the ledger.
- [x] **0.2 Find the 17%.** Record a DevTools Performance trace on Home while playing. Suspects: the 250 ms position timer
  re-rendering more than the timeline, eight `backdrop-filter` layers (about 1 s of CPU per 10 s on their own), the glow canvas.
  Fix what the trace shows, smallest first.
- [x] **0.3 Quiet when unseen.** One `data-quiet` flag on `<html>`, set when the window is hidden, minimized or unfocused for
  more than 2 s, or a full-screen app is in front. Under it: all CSS animation and transitions off, the glow frozen, timers
  stopped, the spectrum and position polling off. Rust side stops emitting `player` ticks that nobody renders.
- [x] **0.4 Suspend the webview.** After 30 s hidden or minimized (or in the tray), call WebView2 `TrySuspend`
  (`ICoreWebView2_3`, through Tauri's `with_webview`); `Resume` on show. The Rust engine keeps playing, and the media keys and
  the system media overlay stay Rust-driven, so nothing needs the page. This is the single biggest background saving.
- [~] **0.5 Be polite to games.** `SHQueryUserNotificationState` every 5 s while playing (cheap): when it reports a D3D
  full-screen app or presentation mode, enter quiet mode (0.3), pause every background job (sync, recommendations, update check,
  cache sweep, downloads), and drop the process to `BELOW_NORMAL_PRIORITY_CLASS` with EcoQoS on. The audio thread alone stays
  time-critical, which costs nothing. Leave quiet mode when the game closes. A setting, "Stay out of the way of games", on by default.
- [ ] **0.6 Audio that sleeps.** WASAPI shared mode only (never exclusive), a 100 ms buffer when the window is quiet
  (10 ms is for the visible window's spectrum), no busy waiting; verify the audio thread wakes about 10 times a second in the
  background.
- [~] **0.7 Memory.** WebView2 launched with `--enable-low-end-device-mode --disable-features=...` (via `additional_browser_args`),
  page code split so Settings, Equalizer and Friends load only when opened, cover images decoded at the size shown (the art
  helper already asks for it) and the in-memory cover cache capped at 64 MB, long lists virtualised, `kept` result cache capped.
- [~] **0.8 Size.** `panic = "abort"`, `opt-level = "s"` for everything except the DSP and decoder modules (profile override),
  drop unused tokio features, fonts subset to what is used, build the NSIS installer with LZMA and record its size. Anything over budget is
  named in the ledger with what it would take to fix.

### Results, 2026-12-22 (release build, `scripts/measure.ps1`, scratch profile, no debugger attached while sampling)

| State | Before | After | Budget |
|---|---|---|---|
| Idle, nothing playing | 4.1% | 0.4 to 1% | |
| Playing, Home visible | 35% | 4 to 6% | 4% |
| Playing, Now Playing open | 29% | 14 to 16% | 8% |
| Playing, window minimized | 1.4%, 73 MB | 1 to 2%, 72 to 76 MB | 1%, 120 MB |
| Memory, window visible (sum of working sets) | 485 to 503 MB | 395 to 470 MB (about 340 MB private) | 300 MB |
| Installer / exe | | 6.3 MB / 20.8 MB | 15 MB / 35 MB |

(An earlier set of numbers was taken with the first-run screen still covering the window, whose blur distorted them; the harness
now reloads past it. The "before" build is the same code before the CSS fixes, run through the same script.)

What the 17% was: not script (the page's main thread used under 2% of a core) but the graphics process. Three things kept it
redrawing: always-on `backdrop-filter` blur on the panels and the player bar (re-blurred every frame whenever anything moved
under it), the glow's endless 48 s drift, and endless animations (the title slide, the "live" dot, the equalizer bars). All
three are gone: the chrome is not blurred, the glow is still, titles slide twice and rest, the dot and bars are static.
Smaller: the bar's clock ticks once a second unless Now Playing is open, and the lyric lines no longer re-render four times a second.

What is done: the page stops animating when hidden or a game has the screen (`data-quiet`); after 20 s out of sight the web view
is suspended (72 MB total); the web view's whole process family drops to below-normal priority with efficiency-core power
throttling while quiet, the Rust engine (the music) keeps its priority; friend and sync polling slow down while quiet.

Not met, and why: Now Playing still costs about 15% (no single cause found: shadows, filters, masks, glow and lyrics were each
switched off in turn with no effect, so it is the size of what changes on a big surface); memory with the window visible is above
budget, 214 MB of it is the graphics process's surfaces. Game detection (`SHQueryUserNotificationState`) is written and
compiled but has not been tried against a real full-screen game. 0.6 (audio buffer when quiet) is not done; the engine uses
0.5% of a core, so there is little to win.

## 1. Motion (CSS first; one vocabulary)

**enter** (rise 14 px, fade, 360 ms), **press** (scale 0.9, spring back), **hover** (lift 3 px / slide 2 px), **change**
(cross-fade 200 to 500 ms). All off under `prefers-reduced-motion` and under `data-quiet` (0.3).

- [x] Press, hover, staggered rise, Now Playing rising from the bar, liking pops the heart.
- [x] Cover cross-fades when the song changes (Cover keyed by song).
- [x] Play and pause glyph turns into the other one (spring, rotate and scale).
- [x] Search offers open with a short drop and fade.
- [x] Queue reorder: rows slide into place (motion `layout`, only while the queue tab is open so it costs nothing elsewhere).
- [-] Shared-element move of the cover from the bar to Now Playing (`layoutId`), only if it does not flicker on mount.
  Not done, on purpose: Now Playing already rises from the bar; a cover flying on top of that would be two motions fighting.
  Done: rows are wrapped in a motion element keyed by song and the n-th time it is queued; checked live: a row moved from 4th to 1st is mid-slide at 70 ms and settled by 670 ms. Off under reduced motion.

## 2. Resizing (minimum window 760 x 560)

- [x] The Now panel floats over the page below 1200 px, so it starts folded there and returns to the saved choice when the
  window widens; it never sits over Now Playing.
- [x] The rail sidebar has no scrollbars; Settings tabs stay on one row; the player bar gives up extras in order.
- [x] **Screenshot pass:** every page (Home, Search results, Library, a playlist, Artist, Podcast, Friends, Equalizer, each
  Settings tab, Now Playing in its three layouts, the onboarding) at 760, 1000, 1280 and 1920 wide, driven by one script
  (`scripts/shots.mjs`) so it can be rerun. Fix what overlaps, clips or scrolls sideways.
  Done: `scripts/shots.mjs` drives the running test app and lists anything wider than the window; pages at 760, 1000, 1280, 1920 were clean (only horizontally scrolling shelves are listed). Looked at Home, Now Playing, Settings, Friends by eye.
- [x] **Scaling:** repeat at 125% and 150% Windows scaling (effective width 608 and 506 CSS px at the minimum window). Either
  raise the minimum window to 900 x 600 or add a one-column Now Playing under 700 px. Decide by looking at both.
  Done: at 125% and 150% the minimum window is 608 and 506 CSS px. It broke there (top bar 5 px over at 608, player bar cut off, the Library title broke as "Libra/ry"). Fixed with container rules: under 700 the logo, the right-hand pill and the bar's share, menu and extras go, under 560 only previous, play and next stay. The minimum window stays 760 x 560.

## 3. Search and discovery

- [x] Search offers redesigned: what is typed stays quiet and what it adds is bold, songs below, a sticky "See all results"
  footer with the key hints; "Ctrl K" is plain faint text, not a box.
- [x] Top result: the artist the search is most likely after, shown above the songs, found by name with a slip-of-the-finger
  allowance (edit distance, one in five letters), so "dafft punk" still gets Daft Punk.
- [x] Come back to where you were: scroll position kept per page.
- [ ] "Showing results for ..." when the search engine itself corrected the spelling, with "Search instead for ..." to undo it.
- [x] Results that were scrolled past come back too (keep the loaded pages, not only the first).
- [x] Discovery on Home, each shelf hidden until there is enough history: "Because you played X", new releases from your most
  played artists, a mix per mood from your library. Built on the recommender that already exists; no new network calls at
  start-up (they run when Home is open and the window is not quiet).
  Done: already so: the loaded pages are kept in `kept` with their continuation, not only the first.
  Done: already on Home: Made for you (daily mixes and artist mixes), On repeat, More like, Top picks, Rediscover, Moods. "New releases from your most played artists" is not built: it needs a new network call per artist.
- [x] Playlist results show the owner and song count and open without saving.

## 4. Voice search (the owner decides: Whisper yes or no)
  Done: the result rows already carry "owner · N songs" from the search response (checked live: "YouTube Music · 87 songs"); they open on their page without saving.

Now: Windows' own recognizer, then the words are snapped to an artist when they are a slip away from one (done). It is free and
instant, but built for sentences, mishears names, and does poorly on Hindi and mixed titles.

### Option A (recommended): Whisper on this PC, downloaded once, used only while listening

Nothing is bundled, so the installer stays at its budget. Needs the owner's explicit yes before anything is downloaded.

- **Model:** `ggml-base-q5_1.bin`, about 60 MB, from the whisper.cpp model repository on Hugging Face (multilingual, so Hindi and
  English with automatic language choice). Smaller: tiny q5_1 about 31 MB (worse with names). Larger: small q5_1 about 190 MB
  (best, slower). One setting, "Voice model: Small / Better / Best", download shown with progress and a cancel, hash checked,
  stored under `MERO_DATA/models`, removable from Settings with one click.
- **Engine:** whisper.cpp through the `whisper-rs` crate, CPU only (never the GPU, so a game never loses frames to it),
  4 bit-quantised weights, 2 threads, thread priority below normal.
- **Only while listening:** the model is loaded when the microphone is tapped (about 0.3 s from the disk cache) and dropped
  about 5 s after the answer, so the steady memory cost is zero. While it is loaded: about 150 MB for base.
- **Listening:** `cpal` input at 16 kHz mono, an energy gate to end the phrase (about 1.2 s of quiet), at most 12 s. The live
  words still come from Windows' recognizer while speaking (they appear as you talk); Whisper's answer replaces them when you stop.
- **Names:** Whisper's `initial_prompt` is set to the person's own artists and the last searches, which is what makes it hear
  "Arijit Singh" and not "a rigid sing". The result is then snapped to the catalogue as above.
- **Polite:** refused while a full-screen game is in front (0.5); falls back to Windows' recognizer, which is quiet. Never runs
  on battery saver.
- **Tests:** the energy gate and the prompt builder are pure and get tests; the model runs once against a recorded
  phrase fixture (a 3 s WAV committed under `core/tests/fixtures`, about 100 KB) behind `MERO_WHISPER=1` like the audio tests.
- **Cost if wrong:** the build needs CMake and a C++ toolchain on the build machine; the binary grows about 3 MB.

### Option B: no download

Windows' recognizer plus the artist snap and the person's artists as a phrase list. Free, but it will keep mishearing less
common names and Hindi.

## 5. Order of work

1. 0.1 and 0.2 (measure, find the 17%), then 0.3 to 0.6 (quiet, suspend, games, audio), then 0.7 and 0.8.
2. Section 2 screenshot pass and fixes (cheap, visible, and the budget measurements run on the same script harness).
3. Section 3 remaining items.
4. Section 4 after the owner picks A or B; A last because it adds weight, and is measured against section 0 before it ships.
5. Queue and shared-element motion last; they are nice, not load-bearing.

Every task ends with the measurement table in the ledger. A task that makes a budget worse is not done.
