//! An offline replay of the listener's own history, to tell whether a change to the recommender helps (spec v2,
//! "Measured first"). For each of the last `days` days: build taste from what came before that day, rank a fixed pool of
//! candidates (cached YouTube radios, so a run is repeatable and needs no network), and count how many of the songs the person
//! then chose and heard (USER_CHOSE, past 80%) were in the top 50.

use std::collections::{HashMap, HashSet};

use crate::{
    data::library::Library,
    music::{
        models::Song,
        recommender::{Taste, pick_seeds, play_weight, taste_at},
    },
};

const DAY_MS: i64 = 86_400_000;
pub const TOP: usize = 50;

/// Radios by the video id of the song they were made from.
pub type CandidatePool = HashMap<String, Vec<Song>>;

#[derive(Debug, Clone, PartialEq)]
pub struct Report {
    pub hit_rate_at_50: f64,
    /// Of the auto-queued and mix plays in the window, the share that were skipped.
    pub auto_skip_share: f64,
    pub days: u32,
    pub hits: u32,
    pub chosen: u32,
}

/// Ranks for a day: the taste as of that day, the cached radios, and the time the day starts.
pub type Ranker<'a> = &'a dyn Fn(&Taste, &CandidatePool, i64) -> Vec<Song>;

pub fn replay(library: &Library, candidates: &CandidatePool, days: u32, rank: Ranker) -> Report {
    let plays = library.plays_since(0).unwrap_or_default();
    let Some(newest) = plays.iter().map(|p| p.started_at_ms).max() else {
        return Report { hit_rate_at_50: 0., auto_skip_share: 0., days, hits: 0, chosen: 0 };
    };
    let anchor = (newest / DAY_MS + 1) * DAY_MS;
    let (mut hits, mut chosen, mut auto, mut auto_skips) = (0, 0, 0, 0);
    for d in (1..=days as i64).rev() {
        let start = anchor - d * DAY_MS;
        let today: Vec<_> = plays.iter().filter(|p| (start..start + DAY_MS).contains(&p.started_at_ms)).collect();
        for p in today.iter().filter(|p| matches!(&*p.origin, "AUTO_QUEUE" | "MIX")) {
            auto += 1;
            auto_skips += (play_weight(&p.origin, p.listened_ms, p.duration_ms, false, 0., 30.) < 0.) as u32;
        }
        let picked: HashSet<&str> = today
            .iter()
            .filter(|p| p.origin == "USER_CHOSE" && p.duration_ms > 0 && p.listened_ms * 5 >= p.duration_ms * 4)
            .map(|p| p.track_id.as_str())
            .collect();
        if picked.is_empty() {
            continue;
        }
        let ranked: HashSet<String> = rank(&taste_at(library, start, 45., 6), candidates, start).into_iter().take(TOP).map(|s| s.id).collect();
        chosen += picked.len() as u32;
        hits += picked.iter().filter(|id| ranked.contains(**id)).count() as u32;
    }
    let share = |a: u32, b: u32| if b == 0 { 0. } else { a as f64 / b as f64 };
    Report { hit_rate_at_50: share(hits, chosen), auto_skip_share: share(auto_skips, auto), days, hits, chosen }
}

/// The engine as it is, ranked from the pool: each seed's cached radio, blended.
pub fn rank_current(taste: &Taste, pool: &CandidatePool, now: i64) -> Vec<Song> {
    let radios: Vec<(f64, Vec<Song>)> = pick_seeds(taste, &taste.session, now).into_iter().filter_map(|(w, s)| Some((w, pool.get(&s.id)?.clone()))).collect();
    let day = now / DAY_MS;
    crate::music::recommender::blend_radios(&radios, taste, crate::music::recommender::Blend { now: Some(now), day: Some(day), explore: true, ..Default::default() })
}

/// The seeds the engine would use on each of the last `days` days: what `--fetch` must have radios for.
pub fn seeds_needed(library: &Library, days: u32) -> Vec<Song> {
    let plays = library.plays_since(0).unwrap_or_default();
    let Some(newest) = plays.iter().map(|p| p.started_at_ms).max() else { return Vec::new() };
    let anchor = (newest / DAY_MS + 1) * DAY_MS;
    let mut seen = HashSet::new();
    (1..=days as i64)
        .flat_map(|d| {
            let at = anchor - d * DAY_MS;
            let taste = taste_at(library, at, 45., 6);
            pick_seeds(&taste, &taste.session, at)
        })
        .map(|(_, s)| s)
        .filter(|s| seen.insert(s.id.clone()))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::data::library::Play;

    fn song(id: &str, artist: &str) -> Song {
        Song { id: id.into(), title: id.into(), artist: artist.into(), album: String::new(), duration_sec: 200, thumbnail_url: None }
    }

    fn chose(library: &Library, s: &Song, at: i64) {
        library.save_songs(std::slice::from_ref(s)).unwrap();
        let p = Play { track_id: s.id.clone(), artist_key: s.artist_key(), started_at_ms: at, listened_ms: 200_000, duration_ms: 200_000, origin: "USER_CHOSE".into(), restarted: false, device: None };
        library.add_plays(&[p]).unwrap();
    }

    #[test]
    fn counts_chosen_songs_the_ranking_had_in_its_top_50() {
        let l = Library::in_memory().unwrap();
        let day0 = 20_000 * DAY_MS;
        let seed = song("seedseedsee", "Loved");
        l.save_songs(std::slice::from_ref(&seed)).unwrap();
        l.set_liked(&seed.id, Some(day0 - 10 * DAY_MS)).unwrap();
        let (x, y, z) = (song("xxxxxxxxxxx", "Near"), song("yyyyyyyyyyy", "Near too"), song("zzzzzzzzzzz", "Far"));
        chose(&l, &x, day0 + 3_600_000);
        chose(&l, &y, day0 + DAY_MS + 3_600_000);
        chose(&l, &z, day0 + 2 * DAY_MS + 3_600_000);
        let pool: CandidatePool = HashMap::from([(seed.id.clone(), vec![x.clone(), y.clone(), song("other123456", "Other")])]);
        let r = replay(&l, &pool, 3, &rank_current);
        assert_eq!((r.hits, r.chosen, r.days), (2, 3, 3));
        assert!((r.hit_rate_at_50 - 2. / 3.).abs() < 1e-9);
    }

    #[test]
    fn an_empty_history_reports_nothing() {
        let r = replay(&Library::in_memory().unwrap(), &HashMap::new(), 28, &rank_current);
        assert_eq!((r.hits, r.chosen), (0, 0));
    }

    #[test]
    fn taste_on_a_day_knows_nothing_of_later_likes() {
        let l = Library::in_memory().unwrap();
        let s = song("later123456", "Later");
        l.save_songs(std::slice::from_ref(&s)).unwrap();
        l.set_liked(&s.id, Some(5 * DAY_MS)).unwrap();
        assert!(taste_at(&l, 4 * DAY_MS, 45., 6).liked.is_empty());
        assert!(taste_at(&l, 6 * DAY_MS, 45., 6).liked.contains(&s.id));
    }
}
