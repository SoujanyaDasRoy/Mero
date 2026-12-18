//! "More like this", reordered for this listener: the phone's RadioRepository. YouTube's radio for a song is fetched once per
//! twenty minutes and then reused.

use std::{
    collections::{HashMap, HashSet},
    sync::Mutex,
    time::{Duration, Instant},
};

use futures::future::join_all;

use super::{
    freshness::{daily_pick, today},
    innertube::{InnerTube, YtError},
    models::{ItemKind, Song},
    recommender::{Blend, TASTE_SEEDS, Taste, artists_missing, blend_radios, pick_seeds},
};
use crate::data::library::now_ms;

/// The song playing now counts about as much as three favourites at full strength.
pub const CURRENT_WEIGHT: f64 = 3.;
/// Up to this many favourite artists missing from every radio add their top songs to a mix, each at this weight.
const ARTIST_TOPS: usize = 3;
const ARTIST_TOP_WEIGHT: f64 = 0.5;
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

    /// The radios of the seeds, each at its seed's weight. A radio that cannot be fetched is left out.
    async fn radios_of(&self, yt: &InnerTube, seeds: &[(f64, Song)]) -> Vec<(f64, Vec<Song>)> {
        let radios = join_all(seeds.iter().map(|(_, s)| self.similar(yt, &s.id))).await;
        seeds.iter().zip(radios).filter_map(|((w, _), r)| Some((*w, r.ok()?))).collect()
    }

    /// What to play after a song: its own radio, pulled toward this session and what the listener loves (spec v2). The other
    /// seeds together never outweigh the song playing.
    pub async fn after(&self, yt: &InnerTube, video_id: &str, taste: &Taste, served: Option<&HashMap<String, i64>>) -> Result<Vec<Song>, YtError> {
        let mut others: Vec<(f64, Song)> = pick_seeds(taste, &taste.session, now_ms()).into_iter().filter(|(_, s)| s.id != video_id).collect();
        let sum: f64 = others.iter().map(|o| o.0).sum();
        if sum > CURRENT_WEIGHT {
            others.iter_mut().for_each(|o| o.0 *= CURRENT_WEIGHT / sum);
        }
        let (current, others) = futures::join!(self.similar(yt, video_id), self.radios_of(yt, &others));
        let mut radios = vec![(CURRENT_WEIGHT, current?)];
        radios.extend(others);
        let not_again = [video_id.to_owned()].into();
        Ok(blend_radios(&radios, taste, Blend { exclude: Some(&not_again), served, ..Default::default() }))
    }

    /// A queue made only from taste, for "Your Mix" (spec v2): this session, today's draw of the favourites (stronger more
    /// often), loved songs not heard for a while, and the top songs of up to three favourite artists no radio brought. Songs
    /// mixes showed this week are held back, so it is a different mix each day.
    pub async fn mix(&self, yt: &InnerTube, taste: &Taste, served: &HashMap<String, i64>) -> Vec<Song> {
        let day = today();
        let todays = Taste { seeds: daily_pick(&taste.seeds, day, 3, TASTE_SEEDS, |s| s.weight), ..taste.clone() };
        let mut radios = self.radios_of(yt, &pick_seeds(&todays, &taste.session, now_ms())).await;
        let present: HashSet<String> = radios.iter().flat_map(|(_, r)| r.iter().map(Song::artist_key)).collect();
        let tops = join_all(artists_missing(&taste.artist_affinity, &present, ARTIST_TOPS).into_iter().map(|name| self.top_songs(yt, name))).await;
        radios.extend(tops.into_iter().flatten().map(|songs| (ARTIST_TOP_WEIGHT, songs)));
        blend_radios(&radios, taste, Blend { served: Some(served), day: Some(day), explore: true, ..Default::default() })
    }

    /// An artist's top songs, found by name; None on any failure.
    async fn top_songs(&self, yt: &InnerTube, name: String) -> Option<Vec<Song>> {
        let hit = yt.search(&name, ItemKind::Artist).await.ok()?.into_iter().next()?;
        let songs = yt.artist(&hit.id).await.ok()?.top_songs;
        (!songs.is_empty()).then_some(songs)
    }
}
