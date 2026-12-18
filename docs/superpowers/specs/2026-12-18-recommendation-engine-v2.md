# Recommendation engine v2: spec

Asked for on 2026-12-17: recommendations and mixes "seriously better", better than Spotify or YouTube Music for this
listener. Both apps (Android and the Rust Windows app) must recommend the same way.

## What is wrong today (both apps run the same v1 algorithm)

1. **Candidates come only from YouTube radios of six seeds.** Everything Mero can suggest is whatever six radio pages
   return. Artists the person loves but has not played lately never seed anything.
2. **How a song was heard is thrown away.** A song picked by hand and heard to the end counts the same as an auto-queued
   song that ran in the background; a skip at 5 seconds counts the same as one at 2 minutes. `play_events` already stores
   `listened_ms`, `duration_ms`, `origin` and `restarted`.
3. **One number per artist.** Artist affinity is a play count with no decay, so an artist from last year outweighs this
   week's obsession.
4. **The same song in many versions.** "Song", "Song (Lyrics)", "Song (Slowed + Reverb)" and a live cut all compete for
   slots in one mix.
5. **No measurement.** Every change so far was judged by ear. There is no way to say v2 is better than v1.
6. **Mixes are one radio each.** "Made for you" is one mix per artist; nothing groups the person's taste into the few
   moods they actually listen in.

## What v2 does

- **Measured first.** An offline replay over the person's own history: for each of the last 28 days, build taste from
  the plays *before* that day, rank a fixed, cached candidate pool, and score it against what they then chose to play
  (hit rate in the top 50, and the share of auto-queued songs that were skipped). Candidates are cached to a file once, so
  a run is repeatable and offline. Every later change must not lower the hit rate; the report prints v1 and v2 side by side.
- **Listens weighted by how they were heard.** Per play: chosen and heard past 80% = +1.0; auto-queued or mix and heard
  past 80% = +0.6; skipped before 30 s or 25% = −1.0 for auto-queued or mix plays and −0.3 for chosen ones (a chosen song
  skipped is usually a wrong tap); a restart = +0.5 extra. Each play decays with a 30-day half-life.
- **Artist affinity** is the sum of its songs' decayed play weights (likes add +2.0), so it falls when the person moves on.
- **Wider candidates.** Up to 12 seeds from three sources: 6 by taste weight, 3 from the current session (the last songs
  played in the last hour), 3 from loved songs not played in 30+ days. Plus the top songs of up to 3 high-affinity artists
  who no radio returned.
- **One version per song.** Songs whose artist key and normalised title match are one song; the first-ranked wins.
  Normalising strips bracketed or dashed tags such as lyrics, official video, audio, slowed, reverb, sped up, remastered,
  live, and "feat." credits.
- **Diversity by re-ranking** (maximal marginal relevance, λ = 0.75) instead of simple artist spacing: a candidate's score
  is lowered by its similarity to songs already picked (same artist 1.0, a shared credited artist 0.5).
- **Some exploration.** 15% of a mix's slots (every 7th, from slot 4) go to the best-ranked songs by artists the person
  has never played. No randomness: the same candidates give the same mix, and the daily seeds already change it each day.
- **Not interested.** On a song Mero chose (autoplay or a mix), "Not interested" removes it from every future suggestion
  and lowers its artist by 1.0. It syncs as a `nope` item (docs/sync-format.md).
- **Mixes by taste cluster.** Seeds are grouped by how much their radios overlap (two seeds whose radios share 3+ songs are
  in one group). The four biggest groups become "Daily Mix 1..4", each named by its two top artists; then "Discover"
  (new to the person, close to their taste) as today.

## Android and Windows

One algorithm, written twice (Kotlin on the phone, Rust on Windows), held together by **shared test vectors**: JSON files
in `docs/recommender-vectors/` that both test suites read, the way `docs/sync-format.md`'s vectors keep sync identical. A
shared Rust core on Android (NDK + UniFFI) was considered and rejected for now: it adds a native build, ~3 MB per ABI and a
second toolchain to a Kotlin-only app for ~600 lines of pure functions. Revisit if the two copies drift in a way the vectors
did not catch, or the engine passes ~1,500 lines.

**People on Android get v2 only through an Android release**, which ships when the owner says so.

## Out of scope

Server-side models, collaborative filtering across friends (the server sees nothing readable, by design), audio analysis.

## Results

Replay: `cd windows-tauri/core && cargo run --example replay -- <copy of library.db> [--fetch] [--days N]`.

- **2026-12-18, v1 baseline on this PC's library:** nothing to score. 11 chosen plays, none heard past 80%; 2 listen-along
  plays; 6 likes. The phone holds the real history. It reaches this PC's library once the PC is signed in to the phone's
  Mero ID (sync carries `plays`), and the replay can then score it. Until then each change is held by the shared vectors
  and unit tests, not by the replay.
- **2026-12-18, v2 complete (Tasks 1-7) on the same library copy:** `days 28  chosen 0  hits 0  hit rate@50 0.000  auto-queue skip share 0.000  pool 6 radios`. Still nothing to score, for the
  same reason. What holds v2 to the spec today: 7 shared vector files (play weights, taste, versions, seeds, missing
  artists, re-ranking, clusters, not interested) passed by both apps, plus unit tests. Run the replay again once this PC
  is signed in to the phone's Mero ID and its play history has synced.

