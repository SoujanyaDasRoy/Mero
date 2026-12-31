//! The phone's Recommender.kt (the 1.14 ranker): same maths, same constants, same tests. Its replacement is planned in
//! `docs/superpowers/plans/2026-12-17-windows-rust-react-migration.md`; until then both apps must agree.

use std::collections::{HashMap, HashSet};

use crate::{
    data::{library::{Library, Play, now_ms}, local_songs},
    music::models::Song,
};

const DAY_MS: f64 = 86_400_000.;
const HOUR_MS: f64 = 3_600_000.;
const RANK_K: f64 = 8.;
/// Leaving this early counts as a skip, once it has actually played a second (the phone's rule).
const SKIP_WINDOW_MS: i64 = 30_000;
const SKIP_MIN_MS: i64 = 1_000;
const RECENT_WINDOW: usize = 25;
const HALF_LIFE_DAYS: f64 = 30.;
/// Two songs started within this of each other were heard together.
const TOGETHER_MS: i64 = 30 * 60_000;
/// How many of the songs that go with the one playing join the candidates, though no radio brought them.
const PARTNERS: usize = 10;

/// What the library knows about one song's place in this listener's life.
#[derive(Debug, Clone)]
pub struct SongStats {
    pub song: Song,
    pub liked: bool,
    pub plays: u32,
    pub last_played_at: Option<i64>,
    pub skips: u32,
}

/// A song to build recommendations from, and how strongly this listener feels about it.
#[derive(Debug, Clone)]
pub struct Seed {
    pub song: Song,
    pub weight: f64,
}

#[derive(Debug, Clone, Default)]
pub struct Taste {
    pub liked: HashSet<String>,
    /// Artist (small letters) to how strongly they are liked and played.
    pub artist_affinity: HashMap<String, f64>,
    /// Each song's decayed play weights plus 2.0 for a like (spec v2): what seeds are chosen by.
    pub song_weight: HashMap<String, f64>,
    /// The songs behind `song_weight`, by id: where rediscover seeds come from.
    pub known: HashMap<String, Song>,
    /// Songs played in the hour before this taste was taken, newest first: what this session is about.
    pub session: Vec<Song>,
    /// Songs marked "not interested": never suggested again.
    pub nope: HashSet<String>,
    pub recent: HashSet<String>,
    /// Song id, and artist, to their early skips, each counting less as it ages (`faded_skips`).
    pub skips: HashMap<String, f64>,
    pub artist_skips: HashMap<String, f64>,
    /// The play log and the song ids of each playlist: what `together` reads.
    pub log: Vec<Play>,
    pub playlists: Vec<Vec<String>>,
    pub seeds: Vec<Seed>,
    pub plays: HashMap<String, u32>,
    pub last_played_at: HashMap<String, i64>,
}

/// How much one play says about this listener's taste (spec v2): chosen and heard past 80% = 1.0, auto-queued or a mix = 0.6;
/// left before min(30 s, 25% of the song) = -0.3 when chosen (usually a wrong tap), -1.0 otherwise; anything in between half
/// the heard weight; a restart adds 0.5; the whole halves every `half_life_days`. A friend's song, heard along, says nothing.
pub fn play_weight(origin: &str, listened_ms: i64, duration_ms: i64, restarted: bool, age_days: f64, half_life_days: f64) -> f64 {
    if origin == "LISTEN_ALONG" {
        return 0.;
    }
    let chosen = is_own(origin);
    let heard_weight = if chosen { 1.0 } else { 0.6 };
    let skip_line = if duration_ms > 0 { 30_000.min(duration_ms / 4) } else { 30_000 };
    let base = if listened_ms < skip_line {
        if chosen { -0.3 } else { -1.0 }
    } else if duration_ms <= 0 || listened_ms * 5 >= duration_ms * 4 {
        heard_weight
    } else {
        heard_weight / 2.0
    };
    (base + if restarted { 0.5 } else { 0.0 }) * 0.5f64.powf(age_days.max(0.0) / half_life_days)
}

/// Picked by the person rather than by Mero (or by a friend).
fn is_own(origin: &str) -> bool {
    !matches!(origin, "AUTO_QUEUE" | "MIX" | "LISTEN_ALONG")
}

/// Left in its first half minute, once it had played a second. A friend's song is theirs to skip.
fn is_skip(p: &Play) -> bool {
    p.origin != "LISTEN_ALONG" && (SKIP_MIN_MS..SKIP_WINDOW_MS).contains(&p.listened_ms) && p.duration_ms > SKIP_WINDOW_MS + 5_000
}

fn is_heard(p: &Play) -> bool {
    p.duration_ms > 0 && p.listened_ms * 5 >= p.duration_ms * 4
}

fn faded(p: &Play, now: i64) -> f64 {
    0.5f64.powf((now - p.started_at_ms).max(0) as f64 / DAY_MS / HALF_LIFE_DAYS)
}

/// Early skips per song and per artist, each halving in weight every 30 days (skip-decay.json).
pub fn faded_skips(plays: &[Play], now: i64) -> (HashMap<String, f64>, HashMap<String, f64>) {
    let (mut songs, mut artists): (HashMap<String, f64>, HashMap<String, f64>) = Default::default();
    for p in plays.iter().filter(|p| is_skip(p)) {
        *songs.entry(p.track_id.clone()).or_default() += faded(p, now);
        *artists.entry(p.artist_key.clone()).or_default() += faded(p, now);
    }
    (songs, artists)
}

/// What the last hour was about: songs whose latest play was not left early, own picks before suggestions, newest first
/// (session.json).
pub fn session_of(plays: &[Play], now: i64) -> Vec<String> {
    let mut recent: Vec<&Play> = plays.iter().filter(|p| (0..=HOUR_MS as i64).contains(&(now - p.started_at_ms))).collect();
    recent.sort_by_key(|p| std::cmp::Reverse(p.started_at_ms));
    let mut seen = HashSet::new();
    recent.retain(|p| seen.insert(&p.track_id) && play_weight(&p.origin, p.listened_ms, p.duration_ms, p.restarted, 0., HALF_LIFE_DAYS) > 0.);
    recent.sort_by_key(|p| !is_own(&p.origin)); // stable: newest first within each
    recent.into_iter().map(|p| p.track_id.clone()).collect()
}

/// How strongly each song goes with `of`, 0 to 1 (together.json): heard right after it, within half an hour, counts 1.0,
/// halving every 30 days; kept in the same playlist (200 songs at most) counts 0.5. Strength is sum / (sum + 2).
pub fn together(of: &str, plays: &[Play], playlists: &[Vec<String>], now: i64) -> HashMap<String, f64> {
    let mut sum: HashMap<String, f64> = HashMap::new();
    let mut heard: Vec<&Play> = plays.iter().filter(|p| p.origin != "LISTEN_ALONG" && is_heard(p)).collect();
    heard.sort_by_key(|p| p.started_at_ms);
    for pair in heard.windows(2) {
        if pair[0].track_id == of && pair[1].track_id != of && pair[1].started_at_ms - pair[0].started_at_ms <= TOGETHER_MS {
            *sum.entry(pair[1].track_id.clone()).or_default() += faded(pair[1], now);
        }
    }
    for list in playlists.iter().filter(|l| l.len() <= 200 && l.iter().any(|id| id == of)) {
        for id in list.iter().filter(|id| *id != of).collect::<HashSet<_>>() {
            *sum.entry(id.clone()).or_default() += 0.5;
        }
    }
    sum.into_iter().map(|(id, s)| (id, s / (s + 2.))).collect()
}

/// Songs kept in playlists as taste (kept.json): 0.5 each, once, and at most 3.0 for one artist, so a big import cannot
/// drown real listening. Kept are (song id, artist key).
pub fn weigh_kept(songs: &mut HashMap<String, f64>, artists: &mut HashMap<String, f64>, kept: &[(String, String)]) {
    let mut seen = HashSet::new();
    let mut given: HashMap<&str, f64> = HashMap::new();
    for (id, artist) in kept.iter().filter(|(id, _)| seen.insert(id)) {
        let sum = given.entry(artist).or_default();
        if *sum < 3. {
            *sum += 0.5;
            *songs.entry(id.clone()).or_default() += 0.5;
            *artists.entry(artist.clone()).or_default() += 0.5;
        }
    }
}

/// Song weights and artist affinity from plays and likes (spec v2): each play's `play_weight` at its age, plus 2.0 for a like,
/// summed per song and per artist. Likes are (song id, artist key).
pub fn weigh(plays: &[Play], likes: &[(String, String)], now: i64, half_life_days: f64) -> (HashMap<String, f64>, HashMap<String, f64>) {
    let (mut songs, mut artists): (HashMap<String, f64>, HashMap<String, f64>) = Default::default();
    for p in plays {
        let w = play_weight(&p.origin, p.listened_ms, p.duration_ms, p.restarted, (now - p.started_at_ms).max(0) as f64 / DAY_MS, half_life_days);
        *songs.entry(p.track_id.clone()).or_default() += w;
        *artists.entry(p.artist_key.clone()).or_default() += w;
    }
    for (id, artist) in likes {
        *songs.entry(id.clone()).or_default() += 2.0;
        *artists.entry(artist.clone()).or_default() += 2.0;
    }
    (songs, artists)
}

/// The seeds: songs with a positive weight, heaviest first (ties by id, so both apps agree), at most two per artist, never a
/// file on this PC.
pub fn seeds_by_weight(weights: &HashMap<String, f64>, songs: &HashMap<String, Song>, limit: usize) -> Vec<Seed> {
    let mut ranked: Vec<(&String, f64)> = weights.iter().filter(|(id, w)| **w > 0. && seedable(id) && songs.contains_key(*id)).map(|(id, w)| (id, *w)).collect();
    ranked.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.cmp(b.0)));
    let mut per_artist: HashMap<String, usize> = HashMap::new();
    ranked
        .into_iter()
        .filter_map(|(id, weight)| {
            let song = songs[id].clone();
            let n = per_artist.entry(song.artist_key()).or_default();
            *n += 1;
            (*n <= 2).then_some(Seed { song, weight })
        })
        .take(limit)
        .collect()
}

/// Never a file on a device: Windows' ids start "local-", the phone's carry a colon (both apps use the same rule).
fn seedable(id: &str) -> bool {
    !local_songs::is_local(id) && !id.contains(':')
}

pub const SESSION_SEEDS: usize = 3;
pub const TASTE_SEEDS: usize = 6;
pub const REDISCOVER_SEEDS: usize = 3;
const STALE_DAYS: f64 = 30.;

/// The songs recommendations grow from, each with the weight of its radio (spec v2): up to 3 from this session (1.5), the top
/// 6 favourites (1.0), and up to 3 loved songs not heard for 30+ days (0.7). A song in two groups keeps its first. Never a file
/// on this PC.
pub fn pick_seeds(taste: &Taste, session: &[Song], now: i64) -> Vec<(f64, Song)> {
    let mut seen = HashSet::new();
    let mut out: Vec<(f64, Song)> = Vec::new();
    for s in session.iter().filter(|s| seedable(&s.id)) {
        if out.len() == SESSION_SEEDS {
            break;
        }
        if seen.insert(s.id.clone()) {
            out.push((1.5, s.clone()));
        }
    }
    for s in taste.seeds.iter().take(TASTE_SEEDS) {
        if seen.insert(s.song.id.clone()) {
            out.push((1.0, s.song.clone()));
        }
    }
    let stale = |id: &str| taste.last_played_at.get(id).is_none_or(|at| (now - at) as f64 / DAY_MS >= STALE_DAYS);
    let mut old: Vec<(&String, f64)> = taste.song_weight.iter().filter(|(id, w)| **w > 0. && seedable(id) && taste.known.contains_key(*id) && !seen.contains(*id) && stale(id)).map(|(id, w)| (id, *w)).collect();
    old.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.cmp(b.0)));
    out.extend(old.into_iter().take(REDISCOVER_SEEDS).map(|(id, _)| (0.7, taste.known[id].clone())));
    out
}

/// Favourite artists no radio brought (spec v2): of the 10 with the highest positive affinity (ties by name), the first `n`
/// whose key is not among `present`.
pub fn artists_missing(affinity: &HashMap<String, f64>, present: &HashSet<String>, n: usize) -> Vec<String> {
    let mut top: Vec<(&String, f64)> = affinity.iter().filter(|(_, a)| **a > 0.).map(|(k, a)| (k, *a)).collect();
    top.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.cmp(b.0)));
    top.into_iter().take(10).map(|(k, _)| k.clone()).filter(|k| !present.contains(k)).take(n).collect()
}

pub const MMR_LAMBDA: f64 = 0.75;

/// Every credited artist, lowercased: the artist field split the way `artist_key` splits it.
fn credits(s: &Song) -> Vec<String> {
    let mut parts = vec![s.artist.to_lowercase()];
    for by in [",", "&", " x ", " feat", " ft."] {
        parts = parts.iter().flat_map(|p| p.split(by).map(str::to_owned).collect::<Vec<_>>()).collect();
    }
    parts.into_iter().map(|p| p.trim().trim_start_matches('.').trim().to_owned()).filter(|p| !p.is_empty()).collect()
}

/// A candidate's artist key and credits, worked out once.
struct Who {
    key: String,
    credits: Vec<String>,
}

impl Who {
    fn of(s: &Song) -> Self {
        Self { key: s.artist_key(), credits: credits(s) }
    }

    /// 1.0 for the same artist, 0.5 for a shared credited artist, else 0.
    fn similarity(&self, other: &Who) -> f64 {
        if self.key == other.key {
            1.
        } else if self.credits.iter().any(|c| other.credits.contains(c)) {
            0.5
        } else {
            0.
        }
    }
}

/// The final order (spec v2): maximal marginal relevance, λ = 0.75, so a song close to those already picked waits; and every
/// 7th slot from the 4th goes to the best-ranked song by an artist not in `known_artists` (exploration). `scored` is in score
/// order; ties keep it. Each candidate's closeness to the picked songs is kept up to date as songs are picked, so the cost is
/// one comparison per candidate per pick.
pub fn rerank(scored: &[(Song, f64)], known_artists: &HashSet<String>, len: usize) -> Vec<Song> {
    let who: Vec<Who> = scored.iter().map(|(s, _)| Who::of(s)).collect();
    let mut left: Vec<usize> = (0..scored.len()).collect();
    let mut closest = vec![0f64; scored.len()];
    let mut out: Vec<Song> = Vec::new();
    while out.len() < len && !left.is_empty() {
        let slot = out.len() + 1;
        let explore = slot >= 4 && (slot - 4).is_multiple_of(7);
        let new_artist = explore.then(|| left.iter().position(|&i| !known_artists.contains(&who[i].key))).flatten();
        let pick = new_artist.unwrap_or_else(|| {
            let value = |i: usize| MMR_LAMBDA * scored[i].1 - (1. - MMR_LAMBDA) * closest[i];
            let mut best = 0;
            for p in 1..left.len() {
                if value(left[p]) > value(left[best]) {
                    best = p;
                }
            }
            best
        });
        let chosen = left.remove(pick);
        for &i in &left {
            closest[i] = closest[i].max(who[i].similarity(&who[chosen]));
        }
        out.push(scored[chosen].0.clone());
    }
    out
}



/// Each song marked "not interested" lowers its artist's affinity by 1.0 (spec v2). Nopes are (song id, artist key).
pub fn nope_affinity(affinity: &mut HashMap<String, f64>, nopes: &[(String, String)]) {
    for (_, artist) in nopes {
        *affinity.entry(artist.clone()).or_default() -= 1.;
    }
}

/// Skips as a rate, not a count; the +3 is a prior so one data point proves little.
pub fn skip_rate(skips: f64, plays: u32) -> f64 {
    (skips / (plays as f64 + 3.)).clamp(0., 1.)
}

pub fn rank_credit(index: usize) -> f64 {
    (RANK_K + 1.) / (RANK_K + 1. + index as f64)
}

pub fn taste_seeds(stats: &[SongStats], now: i64, limit: usize, tau_days: f64) -> Vec<Seed> {
    let mut seeds: Vec<Seed> = stats
        .iter()
        .filter(|s| s.liked || skip_rate(s.skips as f64, s.plays) < 0.5)
        .map(|s| {
            let age_days = s.last_played_at.map_or(90., |at| ((now - at) as f64 / DAY_MS).max(0.));
            let fresh = (-age_days / tau_days).exp().max(0.25);
            let completed = s.plays.saturating_sub(s.skips) as f64;
            let love = if s.liked { 3. } else { 0. } + 1.5 * (1. + completed).ln();
            let trust = 1. - (1.5 * skip_rate(s.skips as f64, s.plays)).min(0.9);
            Seed { song: s.song.clone(), weight: love * fresh * trust }
        })
        .filter(|s| s.weight > 0.)
        .collect();
    seeds.sort_by(|a, b| b.weight.total_cmp(&a.weight));
    let mut per_artist: HashMap<String, usize> = HashMap::new();
    seeds.retain(|s| {
        let n = per_artist.entry(s.song.artist_key()).or_default();
        *n += 1;
        *n <= 2
    });
    seeds.truncate(limit);
    seeds
}

/// How much a song a mix showed this many days back is held back today: 0.6 today, gone after a week.
pub fn served_penalty(days_ago: Option<i64>) -> f64 {
    match days_ago {
        Some(d) if (0..7).contains(&d) => 0.6 * (1. - d as f64 / 7.),
        _ => 0.,
    }
}

#[derive(Default)]
pub struct Blend<'a> {
    pub exclude: Option<&'a HashSet<String>>,
    pub now: Option<i64>,
    /// How long a song heard lately is held back, in hours; 12 unless said.
    pub recent_tau_hours: Option<f64>,
    /// Songs mixes showed lately, with the day they were shown.
    pub served: Option<&'a HashMap<String, i64>>,
    pub day: Option<i64>,
    /// A mix: every 7th slot from the 4th goes to an artist this listener has never played (spec v2).
    pub explore: bool,
    /// How strongly songs go with the one playing (`together`): up to +0.25, and the strongest join the candidates.
    pub together: Option<&'a HashMap<String, f64>>,
}

/// Several radios mixed into one list, ranked for this listener. The weight of each radio says how much it decides.
pub fn blend_radios(radios: &[(f64, Vec<Song>)], taste: &Taste, o: Blend) -> Vec<Song> {
    let (now, tau, today) = (o.now.unwrap_or_else(now_ms), o.recent_tau_hours.unwrap_or(12.), o.day.unwrap_or_else(crate::music::freshness::today));
    let total = radios.iter().map(|r| r.0).sum::<f64>().max(1e-9);
    let mut order: Vec<&Song> = Vec::new();
    let mut mass: HashMap<&str, f64> = HashMap::new();
    for (weight, list) in radios {
        for (i, s) in list.iter().enumerate() {
            let m = mass.entry(&s.id).or_insert_with(|| {
                order.push(s);
                0.
            });
            *m += weight * rank_credit(i);
        }
    }
    if let Some(together) = o.together {
        let mut partners: Vec<(&String, &f64)> = together.iter().filter(|(id, _)| seedable(id) && taste.known.contains_key(*id)).collect();
        partners.sort_by(|a, b| b.1.total_cmp(a.1).then_with(|| a.0.cmp(b.0)));
        for (id, _) in partners.into_iter().take(PARTNERS) {
            let song = &taste.known[id];
            mass.entry(&song.id).or_insert_with(|| {
                order.push(song);
                0.
            });
        }
    }
    let mut scored: Vec<(&Song, f64)> = Vec::new();
    for s in order {
        if o.exclude.is_some_and(|x| x.contains(&s.id)) || taste.nope.contains(&s.id) {
            continue;
        }
        let liked = taste.liked.contains(&s.id);
        let skips = taste.skips.get(&s.id).copied().unwrap_or(0.);
        let rate = skip_rate(skips, taste.plays.get(&s.id).copied().unwrap_or(0));
        if !liked && skips >= 2. && rate >= 0.4 {
            continue;
        }
        let artist = s.artist_key();
        let love = taste.artist_affinity.get(&artist).copied().unwrap_or(0.);
        let mut score = mass[&*s.id] / total + if liked { 0.3 } else { 0. } + 0.15 * (love / 3.).min(1.) + 0.25 * o.together.and_then(|t| t.get(&s.id)).copied().unwrap_or(0.);
        score -= match taste.last_played_at.get(&s.id) {
            Some(&last) => 0.8 * (-((now - last).max(0) as f64 / HOUR_MS) / tau).exp(),
            None if taste.recent.contains(&s.id) => 0.8,
            None => 0.,
        };
        score -= 1.2 * rate;
        // shown by a mix this week: held back so mixes change from day to day
        score -= served_penalty(o.served.and_then(|m| m.get(&s.id)).map(|shown| today - shown));
        let artist_skips = taste.artist_skips.get(&artist).copied().unwrap_or(0.);
        // an artist skipped often, for how much they are played, is held back
        if !liked && artist_skips >= 3. && artist_skips / (artist_skips + love.max(0.) + 3.) > 0.3 {
            score -= 0.4;
        }
        scored.push((s, score));
    }
    scored.sort_by(|a, b| b.1.total_cmp(&a.1)); // stable: equal scores keep YouTube's order
    // one version per song: the first-ranked of "Kesariya", "Kesariya (Lyrics)", "Kesariya (Slowed + Reverb)"
    let mut versions = HashSet::new();
    scored.retain(|(s, _)| versions.insert(crate::music::versions::version_key(s)));
    let scored: Vec<(Song, f64)> = scored.into_iter().map(|(s, v)| (s.clone(), v)).collect();
    // not a mix: every artist counts as known, so no slot is set aside for a new one
    let known: HashSet<String> = if o.explore { taste.artist_affinity.keys().cloned().collect() } else { scored.iter().map(|(s, _)| s.artist_key()).collect() };
    rerank(&scored, &known, 40)
}


/// Per-song numbers from the play log (every device's) and likes, 180 days back.
pub fn stats_from(library: &Library, now: i64) -> Vec<SongStats> {
    // only what had happened by `now`, so a replay of a past day sees that day's taste
    let plays: Vec<_> = library.plays_since(now - 180 * DAY_MS as i64).unwrap_or_default().into_iter().filter(|p| p.started_at_ms < now).collect();
    let mut by_song: HashMap<String, (u32, i64, u32)> = HashMap::new();
    for p in &plays {
        let e = by_song.entry(p.track_id.clone()).or_default();
        e.0 += 1;
        e.1 = e.1.max(p.started_at_ms);
        if is_skip(p) {
            e.2 += 1;
        }
    }
    let liked: HashMap<String, Song> = library.liked_at().unwrap_or_default().into_iter().filter(|(_, at)| *at < now).map(|(s, _)| (s.id.clone(), s)).collect();
    let ids: HashSet<&String> = by_song.keys().chain(liked.keys()).collect();
    ids.into_iter()
        .filter_map(|id| {
            let song = liked.get(id).cloned().or_else(|| library.song(id).ok().flatten())?;
            let (plays, last, skips) = by_song.get(id).copied().unwrap_or_default();
            Some(SongStats { song, liked: liked.contains_key(id), plays, last_played_at: (plays > 0).then_some(last), skips })
        })
        .filter(|s| !local_songs::is_not_youtube(&s.song.id))
        .collect()
}

/// Everything the queue needs to know about this listener's taste.
pub fn taste_from(library: &Library, tau_days: f64, seeds: usize) -> Taste {
    taste_at(library, now_ms(), tau_days, seeds)
}

/// Taste as it was at `now`: only the plays and likes from before then. Plays halve every `tau_days`, 30 at most: endless play
/// asks for a week.
pub fn taste_at(library: &Library, now: i64, tau_days: f64, seeds: usize) -> Taste {
    let stats = stats_from(library, now);
    let mut t = Taste::default();
    let plays: Vec<Play> = library.plays_since(now - 180 * DAY_MS as i64).unwrap_or_default().into_iter().filter(|p| p.started_at_ms < now).collect();
    let likes: Vec<(String, String)> = stats.iter().filter(|s| s.liked).map(|s| (s.song.id.clone(), s.song.artist_key())).collect();
    (t.song_weight, t.artist_affinity) = weigh(&plays, &likes, now, tau_days.min(HALF_LIFE_DAYS));
    // ponytail: a playlist does not say when a song joined it, so a replay of a past day sees today's playlists
    let entries: Vec<_> = library.playlist_entries().unwrap_or_default().into_iter().filter(|e| !local_songs::is_not_youtube(&e.song.id)).collect();
    let kept: Vec<(String, String)> = entries.iter().map(|e| (e.song.id.clone(), e.song.artist_key())).collect();
    weigh_kept(&mut t.song_weight, &mut t.artist_affinity, &kept);
    (t.skips, t.artist_skips) = faded_skips(&plays, now);
    let nopes: Vec<(String, String)> = library.nopes().into_iter().filter(|n| n.1 < now).map(|(id, _, a)| (id, a)).collect();
    nope_affinity(&mut t.artist_affinity, &nopes);
    t.nope = nopes.into_iter().map(|n| n.0).collect();
    for s in &stats {
        if s.liked {
            t.liked.insert(s.song.id.clone());
        }
        if s.plays > 0 {
            t.plays.insert(s.song.id.clone(), s.plays);
        }
        if let Some(at) = s.last_played_at {
            t.last_played_at.insert(s.song.id.clone(), at);
        }
    }
    t.recent = library.plays_since(0).unwrap_or_default().into_iter().filter(|p| p.started_at_ms < now).take(RECENT_WINDOW).map(|p| p.track_id).collect();
    t.known = stats.into_iter().map(|s| (s.song.id.clone(), s.song)).collect();
    let mut lists: std::collections::BTreeMap<String, Vec<String>> = Default::default();
    for e in entries {
        lists.entry(e.playlist_id).or_default().push(e.song.id.clone());
        t.known.entry(e.song.id.clone()).or_insert(e.song);
    }
    t.playlists = lists.into_values().collect();
    let wished: HashMap<String, f64> = t.song_weight.iter().filter(|(id, _)| !t.nope.contains(*id)).map(|(id, w)| (id.clone(), *w)).collect();
    t.seeds = seeds_by_weight(&wished, &t.known, seeds);
    t.session = session_of(&plays, now).iter().filter_map(|id| t.known.get(id).cloned()).collect();
    t.log = plays;
    t
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::data::library::Play;

    const NOW: i64 = 1_000_000_000_000;
    const HOUR: i64 = 3_600_000;
    const DAY: i64 = 24 * HOUR;

    fn s(id: &str) -> Song {
        with_artist(id, &format!("A{id}"))
    }

    fn with_artist(id: &str, artist: &str) -> Song {
        Song { id: id.into(), title: format!("T{id}"), artist: artist.into(), album: String::new(), duration_sec: 200, thumbnail_url: None }
    }

    fn stats(id: &str, liked: bool, plays: u32, days_ago: i64, skips: u32) -> SongStats {
        SongStats { song: s(id), liked, plays, last_played_at: Some(NOW - days_ago * DAY), skips }
    }

    fn seed_ids(stats: &[SongStats], tau: f64) -> Vec<String> {
        taste_seeds(stats, NOW, 6, tau).into_iter().map(|s| s.song.id).collect()
    }

    fn songs(ids: &str) -> Vec<Song> {
        ids.split_whitespace().map(s).collect()
    }

    fn blend(radios: &[(f64, Vec<Song>)], t: &Taste) -> Vec<String> {
        blend_radios(radios, t, Blend { now: Some(NOW), ..Default::default() }).into_iter().map(|s| s.id).collect()
    }

    #[test]
    fn a_liked_and_replayed_song_is_the_strongest_seed() {
        assert_eq!(seed_ids(&[stats("a", false, 3, 1, 0), stats("b", true, 6, 1, 0)], 45.)[0], "b");
    }

    #[test]
    fn a_song_heard_long_ago_counts_for_less() {
        assert_eq!(seed_ids(&[stats("old", false, 5, 200, 0), stats("new", false, 5, 2, 0)], 45.), ["new", "old"]);
    }

    #[test]
    fn no_artist_fills_the_profile() {
        let same: Vec<SongStats> = (1..=5).map(|i| SongStats { song: with_artist(&format!("s{i}"), "Same"), ..stats("x", true, i, 1, 0) }).collect();
        assert_eq!(taste_seeds(&same, NOW, 6, 45.).len(), 2);
    }

    #[test]
    fn skips_count_against_seeds_by_rate() {
        assert!(seed_ids(&[stats("a", false, 1, 1, 2)], 45.).is_empty());
        assert!(seed_ids(&[stats("nope", false, 2, 1, 2)], 45.).is_empty());
        assert_eq!(seed_ids(&[stats("fav", false, 50, 1, 4)], 45.), ["fav"]);
        assert_eq!(seed_ids(&[stats("loved", true, 4, 1, 3)], 45.), ["loved"]);
        let seeds = taste_seeds(&[stats("thin", false, 6, 1, 2), stats("deep", false, 60, 1, 2)], NOW, 6, 45.);
        assert!(seeds[0].song.id == "deep" && seeds[0].weight > seeds[1].weight);
    }

    #[test]
    fn a_shorter_memory_ranks_this_weeks_song_above_an_old_favourite() {
        let both = [stats("old", false, 40, 60, 0), stats("new", false, 6, 1, 0)];
        assert_eq!(seed_ids(&both, 1000.)[0], "old");
        assert_eq!(seed_ids(&both, 7.)[0], "new");
    }

    #[test]
    fn one_radio_and_no_taste_keeps_youtubes_order() {
        assert_eq!(blend(&[(3., songs("1 2 3"))], &Taste::default()), ["1", "2", "3"]);
    }

    #[test]
    fn a_song_two_radios_agree_on_beats_one_only_a_single_radio_likes() {
        let current = songs("x shared c1 c2 c3 c4 c5 c6 c7 c8");
        assert_eq!(blend(&[(3., current), (1., songs("shared y"))], &Taste::default())[0], "shared");
    }

    #[test]
    fn the_song_playing_decides_more_than_a_favourite() {
        let order = blend(&[(3., songs("near1 near2 near3")), (1., songs("far1 far2 far3"))], &Taste::default());
        assert!(order.iter().position(|i| i == "near1") < order.iter().position(|i| i == "far1"));
    }

    #[test]
    fn artist_name_alone_does_not_outrank_similarity() {
        let radio = vec![with_artist("1", "Other"), with_artist("2", "Other2"), with_artist("3", "Fav")];
        let t = Taste { artist_affinity: [("fav".into(), 9.)].into(), ..Default::default() };
        assert_eq!(blend(&[(3., radio)], &t)[0], "1");
    }

    #[test]
    fn heard_lately_goes_back_and_skipped_twice_is_dropped() {
        let t = Taste { recent: ["1".into()].into(), skips: [("2".into(), 2.)].into(), ..Default::default() };
        assert_eq!(blend(&[(3., songs("1 2 3"))], &t), ["3", "1"]);
    }

    #[test]
    fn skip_rate_has_a_prior_and_stays_between_0_and_1() {
        let close = |a: f64, b: f64| (a - b).abs() < 1e-9;
        assert!(close(skip_rate(0., 0), 0.) && close(skip_rate(1., 1), 0.25) && close(skip_rate(2., 2), 0.4));
        assert!(close(skip_rate(2., 20), 2. / 23.) && close(skip_rate(9., 0), 1.));
    }

    #[test]
    fn skips_drop_a_song_unless_it_is_liked_or_mostly_finished() {
        let t = |liked: bool, plays: u32| Taste { liked: if liked { ["a".into()].into() } else { HashSet::new() }, skips: [("a".into(), 2.)].into(), plays: [("a".into(), plays)].into(), ..Default::default() };
        let radio = || vec![(3., songs("a b c"))];
        assert!(!blend(&radio(), &t(false, 2)).contains(&"a".into()));
        assert!(blend(&radio(), &t(false, 20)).contains(&"a".into()));
        assert!(blend(&radio(), &t(true, 2)).contains(&"a".into()));
    }

    #[test]
    fn being_held_back_for_a_recent_play_fades_over_hours() {
        let at = |hours: i64, tau: f64| {
            let t = Taste { last_played_at: [("a".into(), NOW - hours * HOUR)].into(), ..Default::default() };
            let o = blend_radios(&[(3., songs("a b c"))], &t, Blend { now: Some(NOW), recent_tau_hours: Some(tau), ..Default::default() });
            o.iter().position(|s| s.id == "a").unwrap()
        };
        assert_eq!((at(1, 12.), at(48, 12.)), (2, 0));
        assert!(at(6, 24.) > at(6, 2.));
        let flat = Taste { recent: ["a".into()].into(), ..Default::default() };
        assert_eq!(blend(&[(3., songs("a b c"))], &flat).last().unwrap(), "a");
    }

    #[test]
    fn rank_credit_is_1_at_the_top_and_falls_but_never_to_0() {
        assert!((rank_credit(0) - 1.).abs() < 1e-9 && rank_credit(1) < rank_credit(0) && rank_credit(10) < rank_credit(5) && rank_credit(100) > 0.);
    }

    #[test]
    fn where_a_song_sits_does_not_depend_on_how_long_the_list_is() {
        let long: Vec<Song> = songs("x y").into_iter().chain((1..=48).map(|i| s(&format!("f{i}")))).collect();
        assert_eq!(blend(&[(1., songs("x y z"))], &Taste::default())[..2], blend(&[(1., long)], &Taste::default())[..2]);
    }

    #[test]
    fn reranking_a_full_pool_is_quick() {
        // twelve radios of fifty: the most a mix asks it to order
        let scored: Vec<(Song, f64)> = (0..600).map(|i| (with_artist(&i.to_string(), &format!("Artist {}, Guest {}", i % 90, i % 7)), 1. - i as f64 / 600.)).collect();
        let started = std::time::Instant::now();
        assert_eq!(rerank(&scored, &HashSet::new(), 40).len(), 40);
        assert!(started.elapsed() < std::time::Duration::from_millis(60), "took {:?}", started.elapsed());
    }

    #[test]
    fn a_song_marked_not_interested_never_appears() {
        let t = Taste { nope: ["y".to_owned()].into(), ..Default::default() };
        assert_eq!(blend(&[(1., songs("x y z"))], &t), ["x", "z"]);
    }

    #[test]
    fn blend_keeps_one_version() {
        let titled = |id: &str, title: &str| Song { title: title.into(), ..with_artist(id, "Arijit Singh") };
        let list = vec![titled("1", "Kesariya"), titled("2", "Kesariya (Lyrics)"), titled("3", "Tum Hi Ho"), titled("4", "Kesariya (Slowed + Reverb)")];
        assert_eq!(blend(&[(1., list)], &Taste::default()), ["1", "3"]);
    }

    #[test]
    fn stats_come_from_the_play_log_and_a_short_early_leave_is_a_skip() {
        let l = Library::in_memory().unwrap();
        for id in ["a", "b"] {
            l.ensure_song(&s(id)).unwrap();
        }
        let play = |id: &str, at: i64, heard: i64| Play { track_id: id.into(), artist_key: "aa".into(), started_at_ms: at, listened_ms: heard, duration_ms: 200_000, origin: "USER_CHOSE".into(), restarted: false, device: Some("dev".into()) };
        l.add_plays(&[play("a", NOW - HOUR, 190_000), play("a", NOW - 2 * HOUR, 5_000), play("b", NOW - 3 * HOUR, 400)]).unwrap();
        l.set_liked("b", Some(NOW - HOUR)).unwrap(); // before NOW: stats as of NOW only know likes made by then
        let all: HashMap<String, SongStats> = stats_from(&l, NOW).into_iter().map(|s| (s.song.id.clone(), s)).collect();
        assert_eq!((all["a"].plays, all["a"].skips, all["a"].last_played_at), (2, 1, Some(NOW - HOUR))); // 5 s of a 200 s song
        assert!(all["b"].skips == 0 && all["b"].liked); // under a second: it was still loading
    }
}
