# Recommendation engine v2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Recommendations and mixes that measurably beat today's, identical on Android and Windows.

**Architecture:** Measure first (an offline replay over the person's own history with a cached candidate pool), then change
one part of the ranking at a time, keeping each change only if the replay's hit rate does not drop. The algorithm lives in
Rust (`windows-tauri/core/src/music/`) and Kotlin (`app/.../data/`), held identical by JSON vectors both test suites read.

**Tech Stack:** Rust 1.100 (mero-core), Kotlin 2 / JUnit 4 (Android), serde_json and org.json for the vectors.

**Spec:** `docs/superpowers/specs/2026-12-18-recommendation-engine-v2.md`

## Global Constraints

- No Google sign-in; all YouTube calls anonymous. Never edit `innertube/`. Never persist a stream URL.
- Every number the spec fixes is copied exactly: weights +1.0 / +0.6 / −1.0 / −0.3 / +0.5 restart / +2.0 like; skip = before 30 s or 25%; heard = past 80%; half-life 30 days; seeds 6 + 3 + 3; MMR λ = 0.75; exploration every 7th slot from slot 4; clusters share 3+ songs; up to 4 daily mixes; replay over 28 days, hit rate in top 50.
- A vector file is the contract: Rust and Kotlin must both pass every file in `docs/recommender-vectors/`. A behaviour change edits the vector first.
- Play origins are the phone's names: `USER_CHOSE`, `AUTO_QUEUE`, `MIX`, `LISTEN_ALONG` (Windows only, treated as `AUTO_QUEUE`).
- Pure functions get strict TDD (CLAUDE.md, Testing). No mock-heavy tests.
- Android ships only in a release the owner approves.

## Review Focus

1. A brand-new listener (no plays, no likes): every function returns an empty or neutral result, no division by zero, mixes fall back to "play or like a few songs".
2. Titles in Hindi, Bengali or other non-Latin scripts: version normalising must not empty them (only strip known tags); two different Devanagari titles must stay two songs.
3. A play whose `duration_ms` is 0 or unknown: weight uses the 30 s rule only, never divides by zero.
4. Local files (`local-` ids) and listen-along plays: local ones are never seeds or candidates; `LISTEN_ALONG` never counts as the person's own choice.
5. The same song arriving from several seeds: it is ranked once, with credit from each, and appears once in a mix.

---

### Task 1: Vectors and the replay harness

**Files:**
- Create: `docs/recommender-vectors/README.md`, `docs/recommender-vectors/play-weight.json`
- Create: `windows-tauri/core/src/music/evaluate.rs`, `windows-tauri/core/examples/replay.rs`
- Create: `windows-tauri/core/tests/vectors.rs`, `app/src/test/java/com/mero/data/RecommenderVectorsTest.kt`

**Interfaces:**
- Produces: `evaluate::replay(library: &Library, candidates: &CandidatePool, days: u32, rank: &dyn Fn(&Taste, &[Song], i64) -> Vec<Song>) -> Report`;
  `Report { hit_rate_at_50: f64, auto_skip_share: f64, days: u32, hits: u32, chosen: u32 }`;
  `CandidatePool = HashMap<String /*seed video id*/, Vec<Song>>`, saved as JSON at `%TEMP%/mero-candidates.json`.
- Produces: vector file shape `{ "name": str, "cases": [ { "in": {...}, "out": ... } ] }`; both test files load every `*.json` in the folder and dispatch on `name`.

- [ ] **Step 1:** Write `play-weight.json` with the spec's table as cases: `{"origin":"USER_CHOSE","listened_ms":200000,"duration_ms":210000,"restarted":false,"age_days":0}` → `1.0`; same with `AUTO_QUEUE` → `0.6`; `AUTO_QUEUE` heard 10 s → `-1.0`; `USER_CHOSE` heard 10 s → `-0.3`; `USER_CHOSE`, heard to end, restarted → `1.5`; heard to end, age 30 days → `0.5`; duration 0 and heard 40 s → `0.6` for `AUTO_QUEUE` (heard counts once past 30 s when the length is unknown); `LISTEN_ALONG` heard to end → `0.6`.
- [ ] **Step 2:** Write both vector test files so they fail: Rust `vectors::all_files_pass()` and Kotlin `RecommenderVectorsTest.allFilesPass()` read `../../docs/recommender-vectors` (Rust: relative to `CARGO_MANIFEST_DIR`; Kotlin: `File("../docs/recommender-vectors")` from the `app` working directory) and call `play_weight` / `playWeight`, which do not exist yet.
- [ ] **Step 3:** Run `cargo test --test vectors` and `./gradlew :app:testDebugUnitTest --tests "*RecommenderVectorsTest*"`; both fail to compile.
- [ ] **Step 4:** Implement `pub fn play_weight(origin: &str, listened_ms: i64, duration_ms: i64, restarted: bool, age_days: f64) -> f64` in `recommender.rs` and `fun playWeight(origin: String, listenedMs: Long, durationMs: Long, restarted: Boolean, ageDays: Double): Double` in `Recommender.kt`. Decay is `0.5.powf(age_days / 30.0)`.
- [ ] **Step 5:** Both suites pass.
- [ ] **Step 6:** Implement `evaluate::replay` and `examples/replay.rs` (`cargo run --example replay -- <library.db> [--fetch]`): `--fetch` fills the pool from `Radio::similar` for every seed v1 or v2 would use on any of the 28 days and writes the JSON; without it, the run is offline. A "chosen" play is `USER_CHOSE` heard past 80% on day d; a hit is when that song is in the top 50 ranked for day d. It prints v1 and v2 rows. Unit-test `replay` with an in-memory library of 3 days and a hand-made pool: the expected hits are 2 of 3.
- [ ] **Step 7:** Run it on a copy of the real library (back up `%LOCALAPPDATA%\Mero` first; never the original) and paste the v1 baseline into the spec's "Results" section.
- [ ] **Step 8:** Commit `feat(recommender): shared vectors, play weights, offline replay`.

### Task 2: Weighted taste and decaying artist affinity

**Files:** Modify `windows-tauri/core/src/music/recommender.rs` (`stats_from`, `taste_from`), `app/src/main/java/com/mero/data/Recommender.kt`, `Taste.kt`. Create `docs/recommender-vectors/taste.json`.

**Interfaces:**
- Consumes: `play_weight` (Task 1).
- Produces: `Taste.song_weight: HashMap<String, f64>` / `songWeight: Map<String, Double>`; `Taste.artist_affinity: HashMap<String, f64>` (was `u32`; callers that compared counts compare weights).

- [ ] **Step 1:** `taste.json`: a library of 5 plays and 1 like → expected `song_weight` and `artist_affinity` (likes +2.0, sums of decayed weights; an artist only skipped has negative affinity).
- [ ] **Step 2:** Both suites fail on the new case.
- [ ] **Step 3:** Change `taste_from` / `tasteFrom` to fill both maps from `plays_since(now − 180 days)`; seeds take the top 6 by `song_weight`. `LISTEN_ALONG` plays use the `AUTO_QUEUE` weight.
- [ ] **Step 4:** Both suites pass; run the replay; v2 hit rate ≥ v1. If lower, keep the change behind `Blend::v2 = false` and note why in the spec.
- [ ] **Step 5:** Commit.

### Task 3: One version per song

**Files:** Create `windows-tauri/core/src/music/versions.rs`, `app/src/main/java/com/mero/data/Versions.kt`, `docs/recommender-vectors/versions.json`. Modify `blend_radios` / `blendRadios` to dedupe.

**Interfaces:** Produces `pub fn version_key(s: &Song) -> String` = `artist_key() + "\n" + normalised title`; `fun versionKey(song: Song): String`.

- [ ] **Step 1:** `versions.json` cases, each `{title, artist}` → key: "Kesariya (Lyrics)" and "Kesariya - Official Video" → same; "Kesariya (Slowed + Reverb)" → same; "Tum Hi Ho (feat. X)" and "Tum Hi Ho" → same; "केसरिया" and "केसरिया (Lyrics)" → same; "केसरिया" and "तुम ही हो" → different; "Live Forever" → keeps "live forever" (only a bracketed or dashed "live" is a tag).
- [ ] **Step 2–4:** Fail, implement (lowercase, strip `(…)`/`[…]`/` - …` segments containing a known tag from the spec's list, strip `feat.`/`ft.` credits, collapse spaces; never return an empty title: fall back to the original lowercased), pass.
- [ ] **Step 5:** `blend_radios` keeps the first-ranked song per `version_key`. Rust unit test `blend_keeps_one_version`. Replay; commit.

### Task 4: Wider candidates (session and rediscover seeds, artist tops)

**Files:** Modify `windows-tauri/core/src/music/radio.rs` (`after`, `mix`), `freshness.rs`; Android `RadioRepository.kt`, `Freshness.kt`. Create `docs/recommender-vectors/seeds.json`.

**Interfaces:** Produces `pub fn pick_seeds(taste: &Taste, session: &[Song], now: i64) -> Vec<(f64, Song)>` / `fun pickSeeds(...)`: 6 by taste, 3 session (played in the last hour, newest first), 3 rediscover (weight > 0, not played in 30+ days), deduped by id, weights 1.0 / 1.5 / 0.7.

- [ ] **Step 1–4:** Vector with a 10-song taste, 2 session songs, 1 stale favourite → the expected 9 seeds in order; fail, implement, pass.
- [ ] **Step 5:** `Radio::mix` and `after` use `pick_seeds`; for up to 3 artists in the top 10 by affinity with no song in any fetched radio, add `InnerTube::artist(id).top_songs` with weight 0.5 (the artist id comes from the first search hit for the artist name; skip on any error).
- [ ] **Step 6:** Replay with `--fetch` again (the pool grew); commit.

### Task 5: MMR re-rank and exploration slots

**Files:** Modify `recommender.rs` (`spread_artists` → `rerank`), `Recommender.kt`. Create `docs/recommender-vectors/rerank.json`.

**Interfaces:** Produces `pub fn rerank(scored: &[(Song, f64)], known_artists: &HashSet<String>, len: usize) -> Vec<Song>` / `fun rerank(scored: List<Pair<Song, Double>>, knownArtists: Set<String>, len: Int): List<Song>`.

- [ ] **Step 1:** Vector: 8 scored songs, 3 by one artist → expected order with λ = 0.75 (similarity: same `artist_key` 1.0, any shared credited artist 0.5); a second case where slots 4 and 11 (1-based, every 7th from 4) hold the two best-ranked songs by artists not in `known_artists`, and the rest follow MMR.
- [ ] **Step 2–4:** Fail, implement, pass. Replace `spread_artists` calls.
- [ ] **Step 5:** Replay; commit.

### Task 6: Daily mixes by taste cluster

**Files:** Modify `radio.rs` (new `daily_mixes`), `freshness.rs`; Windows `src-tauri/src/home.rs` and `src/Home.tsx` ("Made for you" shows Daily Mix 1..4); Android `MeroApp.kt` mixes and `HomeScreen.kt` `MadeForYou`. Create `docs/recommender-vectors/clusters.json`.

**Interfaces:** Produces `pub fn clusters(radios: &[(Song, Vec<Song>)]) -> Vec<Vec<Song>>` (seeds grouped where radios share 3+ song ids, union-find, biggest first, at most 4) and `pub async fn daily_mixes(&self, yt, taste, served) -> Vec<DailyMix>` with `DailyMix { name: String /* "Daily Mix 1" */, artists: Vec<String> /* top 2 */, covers: Vec<String>, seeds: Vec<Song> }`.

- [ ] **Step 1–4:** Vector: 6 seeds whose radios overlap as two groups of 3 → two clusters, in size order; fail, implement, pass.
- [ ] **Step 5:** Home shows the mixes (Windows: `home::taste` returns them; playing one calls `play_daily_mix(index)`). Run both apps and look.
- [ ] **Step 6:** Commit.

### Task 7: Not interested

**Files:** Modify `docs/sync-format.md` (new item kind `nope`, key videoId, `v` = `{"at": ms}`), both sync states (`state.rs`, Android `LibraryState`), both blends (a `nope` song scores 0 and never appears; its artist's affinity −1.0 each); song menus on both apps for auto-queued and mix songs.

- [ ] **Step 1:** Add the kind to the spec table and a vector in `play-weight.json`'s sibling `nope.json`; both sync tests round-trip a `nope` item.
- [ ] **Step 2–4:** Fail, implement, pass; menu item "Not interested" shows only where `origin` is `AUTO_QUEUE` or `MIX`.
- [ ] **Step 5:** Commit; final replay; write the results table into the spec.

## Execution notes

- Each task is one commit and leaves both apps building. Run `cargo test` in `windows-tauri/core` and `./gradlew :app:testDebugUnitTest` (JAVA_HOME = `~/.jdks/jbr-21.0.11`) before each commit.
- Android users get v2 only from an Android release; prepare it with the `ship-release` skill once the owner approves.
