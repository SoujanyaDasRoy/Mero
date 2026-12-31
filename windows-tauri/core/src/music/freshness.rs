//! What keeps mixes from being the same every day: picks that hold for a day and change the next, songs mixes showed lately held
//! back, artist mixes, Top picks and Rediscover. The C# Freshness.cs; the days follow local time.

use std::collections::{HashMap, HashSet};

use super::{models::Song, recommender::{SongStats, skip_rate}};
use crate::data::local_songs;

const DAY_MS: i64 = 86_400_000;
const SERVED_KEEP_DAYS: i64 = 14;
const SERVED_MAX: usize = 600;

/// Days since 1970 in local time: "today" for rotation.
pub fn today() -> i64 {
    let offset_ms = time_offset_ms();
    (crate::data::library::now_ms() + offset_ms).div_euclid(DAY_MS)
}

#[cfg(windows)]
fn time_offset_ms() -> i64 {
    let mut tz = windows::Win32::System::Time::TIME_ZONE_INFORMATION::default();
    // SAFETY: Windows fills the structure it is given.
    let state = unsafe { windows::Win32::System::Time::GetTimeZoneInformation(&mut tz) };
    let daylight = if state == 2 { tz.DaylightBias } else { 0 }; // 2: daylight saving time is on
    -((tz.Bias + daylight) as i64) * 60_000
}

#[cfg(not(windows))]
fn time_offset_ms() -> i64 {
    0
}

/// `n` items drawn by weight without repeats, from a generator seeded by the day and a slot: the same all day, different tomorrow,
/// heavier items most days but not every day (Efraimidis–Spirakis keys). A weight of 0 or less is never drawn.
pub fn daily_pick<T: Clone>(items: &[T], day: i64, slot: i64, n: usize, weight: impl Fn(&T) -> f64) -> Vec<T> {
    let mut random = fastrand::Rng::with_seed((day.wrapping_mul(1_000_003) + slot.wrapping_mul(7_919)) as u64);
    let mut keyed: Vec<(f64, &T)> = items.iter().map(|it| (weight(it), it)).filter(|(w, _)| *w > 0.).map(|(w, it)| (random.f64().max(1e-12).ln() / w, it)).collect();
    keyed.sort_by(|a, b| b.0.total_cmp(&a.0));
    keyed.into_iter().take(n).map(|(_, it)| it.clone()).collect()
}

/// Songs mixes showed lately, kept as "id:day,id:day" in one setting.
pub fn parse_served(text: &str) -> HashMap<String, i64> {
    text.split(',').filter_map(|part| part.rsplit_once(':')).filter_map(|(id, day)| Some((id.to_owned(), day.parse().ok()?))).filter(|(id, _)| !id.is_empty()).collect()
}

/// Adds `ids` as shown on `day`, and forgets anything over two weeks old.
pub fn add_served(text: &str, ids: &[String], day: i64) -> String {
    let mut list: Vec<(String, i64)> = text.split(',').filter_map(|p| p.rsplit_once(':')).filter_map(|(id, d)| Some((id.to_owned(), d.parse().ok()?))).collect();
    list.retain(|(id, _)| !ids.contains(id));
    list.extend(ids.iter().map(|id| (id.clone(), day)));
    list.retain(|(_, d)| day - d < SERVED_KEEP_DAYS);
    let from = list.len().saturating_sub(SERVED_MAX);
    list[from..].iter().map(|(id, d)| format!("{id}:{d}")).collect::<Vec<_>>().join(",")
}

/// The artists someone listens to, most played first. Every credited name counts, the first one more (the phone's topArtists).
pub fn top_artists(ranked: &[Song], limit: usize) -> Vec<String> {
    const GENERIC: [&str; 6] = ["various artists", "various", "unknown", "unknown artist", "topic", "dj"];
    let mut scores: Vec<(String, String, f64)> = Vec::new(); // key, name as written, score; in first-seen order
    for (position, song) in ranked.iter().enumerate() {
        let weight = 1. / (1. + position as f64 / 10.);
        let names = split_artists(&song.artist).into_iter().filter(|n| n.chars().count() > 1 && !GENERIC.contains(&&*n.to_lowercase()));
        for (billing, name) in names.enumerate() {
            let key = name.to_lowercase();
            let add = weight / (1. + billing as f64 * 0.5);
            match scores.iter_mut().find(|s| s.0 == key) {
                Some(s) => s.2 += add,
                None => scores.push((key, name.to_owned(), add)),
            }
        }
    }
    scores.sort_by(|a, b| b.2.total_cmp(&a.2)); // stable, like the C# OrderByDescending
    scores.into_iter().take(limit).map(|s| s.1).collect()
}

fn split_artists(artist: &str) -> Vec<&str> {
    let mut parts = vec![artist];
    for by in [",", "&", " x ", " feat. ", " ft. "] {
        parts = parts.into_iter().flat_map(|p| p.split(by)).collect();
    }
    parts.into_iter().map(str::trim).collect()
}

/// Today's "Made for you": four of the listener's top eight artists (more played, more often), each from one of that artist's top
/// five songs, preferring songs with a cover. Rotates daily, always the listener's own artists.
pub fn mix_seeds_for_day(ranked: &[Song], day: i64, count: usize) -> Vec<(String, Song)> {
    let mut seen = HashSet::new();
    let music: Vec<Song> = ranked.iter().filter(|s| !local_songs::is_not_youtube(&s.id) && seen.insert(s.id.clone())).cloned().collect();
    let artists = top_artists(&music, 8);
    let picked = daily_pick(&artists, day, 0, count, |a| 1. / (1. + artists.iter().position(|x| x == a).unwrap_or(0) as f64 * 0.35));
    let mut out = Vec::new();
    for (i, name) in picked.into_iter().enumerate() {
        let all: Vec<Song> = music.iter().filter(|s| s.artist_key() == name.to_lowercase()).cloned().collect();
        let covered: Vec<Song> = all.iter().filter(|s| s.thumbnail_url.is_some()).cloned().collect();
        let theirs: Vec<Song> = if covered.is_empty() { all } else { covered }.into_iter().take(5).collect();
        if let Some(seed) = daily_pick(&theirs, day, 10 + i as i64, 1, |_| 1.).pop() {
            out.push((name, seed));
        }
    }
    out
}

/// New to this listener: never played, and at most one song by an artist they know for every two by one they do not.
pub fn discover_filter(candidates: &[Song], played: &HashSet<String>, known_artists: &HashSet<String>, limit: usize) -> Vec<Song> {
    let mut seen = HashSet::new();
    let fresh: Vec<&Song> = candidates.iter().filter(|s| !played.contains(&s.id) && seen.insert(&s.id)).collect();
    let new_ones: Vec<&&Song> = fresh.iter().filter(|s| !known_artists.contains(&s.artist_key())).take(limit).collect();
    let room = (new_ones.len() / 2).min(limit - new_ones.len());
    let familiar = fresh.iter().filter(|s| known_artists.contains(&s.artist_key())).take(room);
    let kept: HashSet<&str> = new_ones.into_iter().chain(familiar).map(|s| &*s.id).collect();
    fresh.into_iter().filter(|s| kept.contains(&*s.id)).cloned().collect()
}

/// Songs this listener loved (liked, or played three times without mostly skipping) and has not heard for a month.
pub fn rediscover(stats: &[SongStats], now: i64, day: i64, limit: usize) -> Vec<Song> {
    let month_ago = now - 30 * DAY_MS;
    let loved: Vec<&SongStats> = stats
        .iter()
        .filter(|s| !local_songs::is_not_youtube(&s.song.id) && s.last_played_at.is_some_and(|at| at > 0 && at <= month_ago))
        .filter(|s| s.liked || (s.plays >= 3 && skip_rate(s.skips as f64, s.plays) < 0.4))
        .collect();
    daily_pick(&loved, day, 50, limit, |s| 1. + if s.liked { 2. } else { 0. } + (1. + s.plays as f64).ln()).into_iter().map(|s| s.song.clone()).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn s(id: &str, artist: &str, cover: bool) -> Song {
        Song { id: id.into(), title: format!("T{id}"), artist: artist.into(), album: String::new(), duration_sec: 200, thumbnail_url: cover.then(|| format!("https://x/{id}")) }
    }

    fn pool() -> Vec<Song> {
        (1..=30).map(|i| s(&format!("s{i}"), &format!("artist{}", i % 10), false)).collect()
    }

    fn ids(songs: &[Song]) -> Vec<&str> {
        songs.iter().map(|s| &*s.id).collect()
    }

    #[test]
    fn a_daily_pick_holds_all_day_and_changes_from_day_to_day() {
        let p = pool();
        assert_eq!(daily_pick(&p, 20_000, 1, 5, |_| 1.), daily_pick(&p, 20_000, 1, 5, |_| 1.));
        let week: HashSet<Vec<String>> = (0..7).map(|d| daily_pick(&p, 20_000 + d, 1, 5, |_| 1.).into_iter().map(|s| s.id).collect()).collect();
        assert!(week.len() >= 5);
    }

    #[test]
    fn a_daily_pick_never_repeats_and_skips_zero_weight() {
        let picked = daily_pick(&pool()[..4], 1, 0, 10, |s: &Song| if s.id == "s1" { 0. } else { 1. });
        assert_eq!(ids(&picked).len(), 3);
        assert!(!ids(&picked).contains(&"s1"));
        assert_eq!(picked.iter().map(|s| &s.id).collect::<HashSet<_>>().len(), 3);
    }

    #[test]
    fn heavier_items_are_picked_most_days_but_not_every_day() {
        let mut list = pool();
        list.insert(0, s("heavy", "h", false));
        let hits = (0..200).filter(|&d| daily_pick(&list, d, 0, 3, |s: &Song| if s.id == "heavy" { 20. } else { 1. }).iter().any(|s| s.id == "heavy")).count();
        assert!((121..=199).contains(&hits), "{hits}");
    }

    #[test]
    fn held_back_fades_over_a_week() {
        assert_eq!(super::super::recommender::served_penalty(None), 0.);
        let p = super::super::recommender::served_penalty;
        assert!(p(Some(0)) > p(Some(3)) && p(Some(3)) > 0. && p(Some(7)) == 0.);
    }

    #[test]
    fn what_mixes_showed_is_remembered_for_two_weeks() {
        let text = add_served(&add_served("", &["a".into(), "b".into()], 100), &["b".into(), "c".into()], 110);
        assert_eq!(parse_served(&text), [("a".into(), 100), ("b".into(), 110), ("c".into(), 110)].into());
        let mut kept: Vec<String> = parse_served(&add_served(&text, &[], 115)).into_keys().collect();
        kept.sort();
        assert_eq!(kept, ["b", "c"]);
        assert!(parse_served("garbage,,:x").is_empty());
    }

    #[test]
    fn mix_seeds_rotate_but_stay_with_the_listeners_artists_and_prefer_covers() {
        let ranked: Vec<Song> = (1..=40).map(|i| s(&format!("r{i}"), &format!("artist{}", i % 8), true)).collect();
        let today = mix_seeds_for_day(&ranked, 20_000, 4);
        assert_eq!((today.len(), today.iter().map(|m| &m.0).collect::<HashSet<_>>().len()), (4, 4));
        let week: HashSet<Vec<String>> = (0..7).map(|d| mix_seeds_for_day(&ranked, 20_000 + d, 4).into_iter().map(|m| m.1.id).collect()).collect();
        assert!(week.len() >= 5);
        let mut bare: Vec<Song> = (1..=6).map(|i| s(&format!("b{i}"), "solo", false)).collect();
        bare.push(s("c1", "solo", true));
        assert_eq!(mix_seeds_for_day(&bare, 9, 1)[0].1.id, "c1");
    }

    #[test]
    fn discover_keeps_only_the_unplayed_and_caps_known_artists() {
        let candidates: Vec<Song> = (1..=12).map(|i| s(&format!("d{i}"), &if i <= 8 { "Artist1".into() } else { format!("New{i}") }, false)).collect();
        let out = discover_filter(&candidates, &["d9".into()].into(), &["artist1".into()].into(), 9);
        assert_eq!(ids(&out), ["d1", "d10", "d11", "d12"]);
    }

    #[test]
    fn rediscover_is_loved_songs_not_heard_for_a_month() {
        let now = 100 * DAY_MS;
        let st = |id: &str, liked: bool, plays: u32, days: i64, skips: u32| SongStats { song: s(id, "a", false), liked, plays, last_played_at: Some(now - days * DAY_MS), skips };
        let all = [st("old-liked", true, 1, 40, 0), st("old-played", false, 5, 31, 0), st("recent", true, 9, 2, 0), st("barely", false, 2, 60, 0), st("skipped", false, 6, 60, 5)];
        let mut got: Vec<String> = rediscover(&all, now, 100, 15).into_iter().map(|s| s.id).collect();
        got.sort();
        assert_eq!(got, ["old-liked", "old-played"]);
    }

    #[test]
    fn top_artists_counts_every_credited_name() {
        let ranked = [s("1", "Pritam, Arijit Singh", false), s("2", "Arijit Singh", false), s("3", "Various Artists", false)];
        assert_eq!(top_artists(&ranked, 3), ["Arijit Singh", "Pritam"]);
    }
}
