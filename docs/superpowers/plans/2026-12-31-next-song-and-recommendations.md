# Better recommendations and next songs: implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The songs Mero puts after yours fit what you are playing, change when you skip, and never run out; Home stops
showing what you turned down.

**Architecture:** The queue's suggestions move out of the screen into the playback service, which keeps a few ahead and
picks again when the listener reacts. Ranking stays the v2 engine (YouTube's radios blended with on-phone taste) with two new
signals: songs this person plays after one another, and songs they keep together in playlists. Each ranking change is kept
only if it does not lower the measured score.

**Tech stack:** Kotlin, Media3, Room (Android); Rust `mero-core` for the shared rules. No new libraries, no new server parts.

**Spec:** this document, on top of `docs/superpowers/specs/2026-12-18-recommendation-engine-v2.md`.

## What is wrong today (read in the code, 2026-12-31)

| | Where | What happens |
|---|---|---|
| Q1 | `MeroApp.kt` `refillInfinitePlayback`, run from a `LaunchedEffect` | More songs are fetched by the screen. With the screen off or Mero closed the effect most likely does not run, so music stops at the end of the queue. To confirm on a phone first. |
| Q2 | same | Fetched only when the last song starts, so "next up" is empty until then. |
| Q3 | same | The new songs follow the last song played, which Mero itself picked: each refill drifts further from what the person chose. After a playlist, only its last song counts. |
| Q4 | `PlayerConnection.addToQueue` | "Add to queue" goes behind up to 40 suggested songs. |
| Q5 | `playWithSimilar` | About 40 suggestions are fixed at the first tap. Skipping five of them changes nothing in the rest. |
| R1 | `LibraryRepository.taste`, `session` | A song skipped a minute ago still counts as "what this session is about". |
| R2 | `FollowPlayer.play` (1.19.0) | A friend's song heard along is logged as the person's own choice. |
| R3 | `HomeRepository.personalSections`, `rankForTaste` | "Discover", "More like" and artist shelves ignore "Not interested"; "More like" is built without taste. |
| R4 | `Recommender.blendRadios` | Skip counts never fade. |
| R5 | `LibraryRepository.taste(tauDays)` | Endless play asks for one week's taste; v2 ignores it. |
| R6 | `weigh` | Songs put in a playlist, or a whole imported playlist, say nothing about taste. |

## Global constraints

- No Google sign-in; every YouTube request anonymous. Never edit `innertube/`. Never persist a stream URL.
- Listening history stays on the listener's devices (synced only encrypted, as today).
- Songs the person queued are never moved, removed or put behind suggestions.
- While following a friend, this phone adds nothing to the queue.
- Rules in `docs/recommender-vectors/` are shared: a rule change edits the vector and passes in Kotlin and Rust in one commit. No Windows release is part of this plan.
- A ranking change is kept only if hit@50 and next@10 (Task 1) do not drop. With under 50 scorable plays the result is recorded as "not enough data", and the change needs the owner's yes.

## Review focus

1. A new listener with no history: suggestions still come, from the current song's radio alone.
2. No internet at refill: tried again at the next song change and when the network returns; the queue is never emptied first.
3. A queue of local files or podcast episodes: no request, no crash, playback ends as today.
4. Shuffle or repeat on: "ahead" is counted in play order; repeat-all means no refill.
5. Ten fast skips: one request at a time, and the next song is always already there.

---

### Task 1: Measure on the phone

**Files:** create `data/Replay.kt`, `ReplayTest.kt`; modify `ui/settings/PlayEventDebug.kt`.

**Produces:** `data class ReplayScore(val hitAt50: Double, val nextAt10: Double, val suggestionSkipShare: Double, val scored: Int)`;
`fun replay(plays: List<PlayRow>, pool: Map<String, List<Song>>, days: Int, rank: (Taste, List<Pair<Double, List<Song>>>) -> List<Song>): ReplayScore`.

- **hit@50** as in the v2 spec. **next@10:** for each song heard past 80%, is the next one heard past 80% within 30 minutes among the first 10 suggestions? **Skip share:** early skips out of all `AUTO_QUEUE` and `MIX` plays, last 28 days.
- [ ] Test first: three hand-made days with a known pool give 2 of 3 for hit@50 and 1 of 2 for next@10; plays after day *d* never reach the taste for day *d*.
- [ ] Implement; a "Score my suggestions" button on the existing debug page fetches at most 60 radios, one at a time, and shows numbers only (no titles).
- [ ] Run on the owner's phone and write the baseline into this file.

### Task 2: Fix the taste faults (R1 to R5)

**Files:** `domain/Model.kt`, `data/{Recommender,LibraryRepository,HomeRepository,RadioRepository,Taste}.kt`, vectors `play-weight.json`, `seeds.json`, new `skip-decay.json`; Rust `recommender.rs`.

- [ ] `Origin.LISTEN_ALONG`, used for a followed friend's songs; `playWeight` gives it **0** both ways. A like still counts.
- [ ] `session` holds only songs with a positive play weight, the person's own picks before suggestions.
- [ ] Skips fade: each counts `0.5^(age / 30 days)`, taken from the listening log. A song is dropped at 2 or more *faded* skips with a rate of at least 0.4.
- [ ] `taste(tauDays = 7.0)` really uses a 7-day half-life for endless play; mixes keep 30.
- [ ] Every shelf and mood goes through one filter, `fun wanted(songs: List<Song>, taste: Taste): List<Song>`; "More like" is given the taste.
- [ ] Tests: skipped song absent from `session`; year-old skips weigh nearly nothing; a "Not interested" song appears on no shelf.

### Task 3: A queue that keeps going, in the service (Q1, Q2, Q4)

**Files:** create `playback/QueueKeeper.kt`, `QueueKeeperTest.kt`; modify `MeroPlaybackService.kt`, `PlayerConnection.kt`; delete `refillInfinitePlayback` from `MeroApp.kt`.

**Produces:** `fun needed(ahead: List<Origin>): Int` (0 while 5 or more songs are ahead, else enough to reach 15) and
`fun ownSpot(ahead: List<Origin>): Int` (after the last song the person queued, before the first suggestion).

- [ ] First confirm Q1 on the test phone: a two-song queue, screen off, note what happens.
- [ ] Tests for both functions: empty, all own, mixed, all suggested.
- [ ] `QueueKeeper` runs on every song change: one request at a time, skips anything already in the queue or heard in the last 3 hours, does nothing while following a friend or with repeat on, retries when the network returns.
- [ ] "Add to queue" uses `ownSpot`.
- [ ] Check with the screen off: music carries on past the end of the queue.

### Task 4: Suggestions that listen (Q3, Q5)

**Files:** `playback/QueueKeeper.kt`, `data/RadioRepository.kt`; test `QueueKeeperTest.kt`.

**Produces:** `data class Mood(val anchors: List<Song>, val turnedDown: Set<String>)`;
`fun moodOf(sessionPlays: List<PlayRow>, list: List<Song>): Mood`.

- **Anchors:** up to 3 songs the person picked this session; for a playlist or album, 5 spread evenly through it; then suggestions heard past 80%, at half weight. Never a skipped one. This replaces "the last song played".
- **Replanning:** after an early skip, a like, or "Not interested", every suggestion except the very next one is chosen again from the cached radios (no waiting on the network). An artist skipped twice in a session gets no more slots in it.
- [ ] Tests: anchors ignore skips; a 60-song playlist gives 5 spread anchors; the next song and all own songs survive replanning; two skips of one artist remove them from the rest.
- [ ] Check by hand: skip three suggestions, then open the queue and see that it changed.

### Task 5: Learn what goes together (R6)

**Files:** create `data/Together.kt`, `TogetherTest.kt`; modify `Recommender.kt`, `LibraryRepository.kt`, `MeroDatabase.kt` (queries only, no migration); vector `together.json`; Rust `recommender.rs`.

**Produces:** `fun together(plays: List<PlayRow>, playlists: List<List<String>>, nowMs: Long): Map<String, Map<String, Double>>` (song, then song to 0..1).

- **After one another:** both heard past 80%, within 30 minutes: 1.0 × the 30-day decay. **Same playlist:** 0.5, for playlists of 200 songs or fewer. Strength = sum / (sum + 2).
- `blendRadios` adds `0.25 × strength` between a candidate and the current song. The strongest 10 partners join the candidates even if no radio brought them.
- **Playlists as taste:** each song in the person's own playlists adds 0.5, at most 3.0 per artist, so a 1,000-song import cannot drown real listening.
- [ ] Tests: A then B five times ranks B above an equal stranger; a skipped B adds nothing; a 1,000-song import changes no artist by more than 3.0.
- [ ] Run Task 1's score with and without it; keep or drop each half on its own.

### Task 6: Say what you want

**Files:** `data/Nopes.kt`, `ui/components/SongMenuSheet.kt`, `ui/player/PlayerSheets.kt` (`QueueSheet`), playlist menu, `SettingsScreen.kt`, `docs/sync-format.md`.

- **Not now** (song menu): hides a song from suggestions for 30 days; stored beside "Not interested" with an end date.
- **Don't use for my taste** (playlist menu): plays from it and its songs count 0. For sleep, kids or party lists.
- **Queue:** two headings, "From you" and "Suggested". Each suggestion says why in one line: "Because you played Kesariya", "Often after Pasoori", "New to you".
- **Languages you listen to** (Settings, chips; none chosen means all): Home's genre rows skip other languages. Asked rather than guessed, since a song carries no language.
- [ ] Tests: a "Not now" song returns on day 31; an older Mero that syncs the new fields ignores them safely.
- [ ] Draw the queue and the menus in Claude Design and show the owner before building this task.

### Task 7: Only if the score improves

- **Time of day:** a favourite's seed weight × (0.7 + 0.6 × the share of its plays in the current six-hour part), once it has 5 plays.
- **A little new in endless play:** one song by a new artist in every 10 suggestions, dropped for the session if skipped.
- [ ] Score each alone. Remove what does not help.

## Left out on purpose

Large models, audio analysis, a server that learns from everyone's listening (too few listeners, and it breaks "history
stays with you"), and a friends' mix until Listening together has shipped.

## Release

Tasks 1 to 4 make one Android release (queue and faults). Tasks 5 to 7 make the next, once there are two weeks of plays to
score. Success: skip share of suggestions falls against Task 1's baseline, and next@10 rises.
