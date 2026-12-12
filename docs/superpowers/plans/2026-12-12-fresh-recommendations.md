# Fresh recommendations: mixes and Home that change every day

**Status:** plan, 2026-12-12 · Android first, then the same on Windows (`Mero.Core/Music/Recommender.cs`).

## Why Made for you never changes (found in the code)

- `mixSeeds()` takes the **top 4 artists** (stable for weeks) and starts each mix from that artist's **single most-played
  song** (stable). Same seed → YouTube returns the same radio → the same mix every day.
- `Your Mix` = `mixFor(taste)` over `tasteSeeds` (top 6 by love × freshness): changes only when the favourites change.
- The radio cache is 20 min and only page 1 of YouTube's radio is ever read.
- Nothing remembers what was already shown, so yesterday's mix songs are as likely as new ones.
- Home's genre shelves are a big seed pool, but the first batch is the same order each launch.

## What the big apps do (research)

- Spotify Daily Mix: mostly familiar music grouped by your top artists, "a small amount of discovery", refreshed daily;
  Discover Weekly: new tracks, anchored by artists you love so discovery feels safe
  ([Spotify newsroom](https://newsroom.spotify.com/tag/discover-weekly/), [Quartz](https://qz.com/571007/the-magic-that-makes-spotifys-discover-weekly-playlists-so-damn-good/)).
- Deezer frames Home carousels as a bandit: show what is known to work, but sample so new options get a chance
  ([Bendada et al., RecSys 2020](https://arxiv.org/pdf/2009.06546)); exploration vs exploitation in music recommendation
  ([Wang et al.](https://arxiv.org/pdf/1311.6355)). Users judge freshness across lists (inter-list diversity), not only
  inside one ([longitudinal study](https://arxiv.org/pdf/2212.00592)).

## Design (all on the device, no account, nothing new sent anywhere)

1. **Day-seeded sampling instead of top-N.** `dailyPick(items, weight, day, n)`: weighted sampling without replacement
   with a random generator seeded by (day, slot). Same answer all day (the Home doesn't jump while you use it),
   different tomorrow; strong favourites still come up most days. Used for: which artists get a mix (from the top 8),
   which of the artist's songs seeds it (from their top 5 + liked), Your Mix's seeds (from the top 15).
2. **Deeper radios.** A mix reads YouTube radio page 1 plus a day-chosen continuation page (1–2), so the pool is wider.
3. **Shown-recently memory.** A small table `served(song_id, day)`: songs put in Made for you mixes. Blending subtracts
   a penalty that fades over 7 days (familiar mixes mild, Discover strong). Kept 14 days.
4. **New shelves**, each ≥ 4 songs or hidden:
   - **Discover**: only songs never played, from the radios of 3 day-sampled favourites, known artists capped at 1/3.
   - **Rediscover**: liked or played ≥ 3 times, not heard for 30+ days, day-sampled.
   - **Right now** (time of day): songs played mostly in this 3-hour window over the last 60 days.
   - **More like {song}** keeps the latest song but rotates through the last 5 distinct ones.
5. **Home genre feed**: the seed pool is shuffled by day and ranked by taste; refresh button gives the next batch.
6. Plays from other devices (sync) already count in taste on both apps.

## Tests (strict TDD, pure functions)

`dailyPick` (stable in a day, differs across days, honours weights statistically, never repeats), `servedPenalty`
(fades, 0 after 7 days), `rediscover` (window and liked rules), `rightNow` (hour window wraps midnight),
`discoverFilter` (no played songs, artist cap), mix seeds differ on consecutive days for a fixed library.

## Done when

On the emulator with a seeded library, Made for you and Discover show different songs on two consecutive "days"
(clock moved), while staying on the listener's artists; unit tests green; then the same functions on Windows with the
same test cases.
