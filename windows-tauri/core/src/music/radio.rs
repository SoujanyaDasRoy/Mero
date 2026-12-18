//! "More like this", reordered for this listener: the phone's RadioRepository. YouTube's radio for a song is fetched once per
//! twenty minutes and then reused.

use std::{collections::HashMap, sync::Mutex, time::{Duration, Instant}};

use futures::future::join_all;

use super::{
    freshness::{daily_pick, today},
    innertube::{InnerTube, YtError},
    models::Song,
    recommender::{Blend, Seed, Taste, blend_radios},
};

/// The song playing now counts about as much as three favourites at full strength.
pub const CURRENT_WEIGHT: f64 = 3.;
const OTHER_SEEDS: usize = 3;
const MIX_SEEDS: usize = 5;
const KEEP_FOR: Duration = Duration::from_secs(20 * 60);

pub struct Radio {
    known: Mutex<HashMap<String, (Instant, Vec<Song>)>>,
}

impl Default for Radio {
    fn default() -> Self {
        Self { known: Mutex::new(HashMap::new()) }
    }
}

impl Radio {
    /// YouTube's own radio for a song, without the song.
    pub async fn similar(&self, yt: &InnerTube, video_id: &str) -> Result<Vec<Song>, YtError> {
        let known = self.known.lock().unwrap().get(video_id).filter(|(at, _)| at.elapsed() < KEEP_FOR).map(|(_, songs)| songs.clone());
        if let Some(songs) = known {
            return Ok(songs);
        }
        let mut songs = yt.radio(video_id, None).await?.songs;
        let mut seen = std::collections::HashSet::new();
        songs.retain(|s| s.id != video_id && seen.insert(s.id.clone()));
        self.known.lock().unwrap().insert(video_id.into(), (Instant::now(), songs.clone()));
        Ok(songs)
    }

    /// The radios of favourite songs, each weighed by how much that song is loved. A radio that cannot be fetched is left out.
    async fn favourites<'a>(&self, yt: &InnerTube, seeds: impl Iterator<Item = &'a Seed>) -> Vec<(f64, Vec<Song>)> {
        let seeds: Vec<&Seed> = seeds.collect();
        let top = seeds.iter().map(|s| s.weight).fold(f64::MIN, f64::max);
        let radios = join_all(seeds.iter().map(|s| self.similar(yt, &s.song.id))).await;
        seeds.iter().zip(radios).filter_map(|(s, r)| Some((s.weight / top, r.ok()?))).collect()
    }

    /// What to play after a song, pulled toward what the listener loves.
    pub async fn after(&self, yt: &InnerTube, video_id: &str, taste: &Taste, served: Option<&HashMap<String, i64>>) -> Result<Vec<Song>, YtError> {
        let others = taste.seeds.iter().filter(|s| s.song.id != video_id).take(OTHER_SEEDS);
        let (current, others) = futures::join!(self.similar(yt, video_id), self.favourites(yt, others));
        let mut radios = vec![(CURRENT_WEIGHT, current?)];
        radios.extend(others);
        let not_again = [video_id.to_owned()].into();
        Ok(blend_radios(&radios, taste, Blend { exclude: Some(&not_again), served, ..Default::default() }))
    }

    /// A queue made only from taste, for "Your Mix". Today's seeds are drawn from the favourites (stronger more often), and songs
    /// mixes showed this week are held back, so it is a different mix each day.
    pub async fn mix(&self, yt: &InnerTube, taste: &Taste, served: &HashMap<String, i64>) -> Vec<Song> {
        let day = today();
        let seeds = daily_pick(&taste.seeds, day, 3, MIX_SEEDS, |s| s.weight);
        let radios = self.favourites(yt, seeds.iter()).await;
        blend_radios(&radios, taste, Blend { served: Some(served), day: Some(day), ..Default::default() })
    }
}
