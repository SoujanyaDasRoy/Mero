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
    recommender::{Blend, TASTE_SEEDS, Taste, artists_missing, blend_radios, pick_seeds, together},
};
use crate::data::library::now_ms;

/// The song playing now counts about as much as three favourites at full strength.
pub const CURRENT_WEIGHT: f64 = 3.;
/// Up to this many favourite artists missing from every radio add their top songs to a mix, each at this weight.
const ARTIST_TOPS: usize = 3;
const ARTIST_TOP_WEIGHT: f64 = 0.5;
const KEEP_FOR: Duration = Duration::from_secs(20 * 60);

/// Songs two radios must share for their seeds to be one taste (spec v2).
pub const SHARED_FOR_CLUSTER: usize = 3;
pub const DAILY_MIXES: usize = 4;

/// The listener's favourites grouped into the few moods they listen in (spec v2): seeds whose radios share 3+ songs are one
/// group, joined through chains. Biggest first, ties by where the group's first seed sits; at most four. Seeds keep their order.
pub fn clusters(radios: &[(Song, Vec<Song>)]) -> Vec<Vec<Song>> {
    let ids: Vec<HashSet<&str>> = radios.iter().map(|(_, r)| r.iter().map(|s| s.id.as_str()).collect()).collect();
    let mut parent: Vec<usize> = (0..radios.len()).collect();
    fn root(parent: &mut [usize], i: usize) -> usize {
        let mut r = i;
        while parent[r] != r {
            r = parent[r];
        }
        parent[i] = r;
        r
    }
    for a in 0..radios.len() {
        for b in a + 1..radios.len() {
            if ids[a].intersection(&ids[b]).count() >= SHARED_FOR_CLUSTER {
                let (ra, rb) = (root(&mut parent, a), root(&mut parent, b));
                parent[ra.max(rb)] = ra.min(rb);
            }
        }
    }
    let mut groups: Vec<Vec<usize>> = Vec::new();
    let mut at: HashMap<usize, usize> = HashMap::new();
    for i in 0..radios.len() {
        let r = root(&mut parent, i);
        let g = *at.entry(r).or_insert_with(|| {
            groups.push(Vec::new());
            groups.len() - 1
        });
        groups[g].push(i);
    }
    groups.sort_by(|a, b| b.len().cmp(&a.len()).then(a[0].cmp(&b[0])));
    groups.into_iter().take(DAILY_MIXES).map(|g| g.into_iter().map(|i| radios[i].0.clone()).collect()).collect()
}

/// One of the day's mixes, made from a group of the listener's favourites.
#[derive(Debug, Clone, PartialEq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DailyMix {
    /// "Daily Mix 1".
    pub name: String,
    /// Its two most frequent artists.
    pub artists: Vec<String>,
    pub covers: Vec<String>,
    pub seeds: Vec<Song>,
}

/// The first credited artist as written ("Arijit Singh", not the lowercased key).
fn shown_artist(s: &Song) -> String {
    let end = [",", "&", " x ", " feat", " ft."].iter().filter_map(|by| s.artist.find(by)).min().unwrap_or(s.artist.len());
    s.artist[..end].trim().to_owned()
}

/// A group's two most frequent artists, ties by which comes first.
fn top_artists(group: &[Song]) -> Vec<String> {
    let mut counts: Vec<(String, usize)> = Vec::new();
    for s in group {
        let name = shown_artist(s);
        match counts.iter_mut().find(|(n, _)| *n == name) {
            Some(c) => c.1 += 1,
            None if !name.is_empty() => counts.push((name, 1)),
            None => {}
        }
    }
    counts.sort_by_key(|c| std::cmp::Reverse(c.1)); // stable: ties keep seed order
    counts.into_iter().take(2).map(|(n, _)| n).collect()
}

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
        let together = together(video_id, &taste.log, &taste.playlists, now_ms());
        Ok(blend_radios(&radios, taste, Blend { exclude: Some(&not_again), served, together: Some(&together), ..Default::default() }))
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

    /// Today's Daily Mixes (spec v2): the favourites grouped by how much their radios overlap, up to four.
    pub async fn daily_mixes(&self, yt: &InnerTube, taste: &Taste) -> Vec<DailyMix> {
        let seeds: Vec<Song> = taste.seeds.iter().map(|s| s.song.clone()).collect();
        let radios = join_all(seeds.iter().map(|s| self.similar(yt, &s.id))).await;
        let pairs: Vec<(Song, Vec<Song>)> = seeds.into_iter().zip(radios).filter_map(|(s, r)| Some((s, r.ok()?))).collect();
        clusters(&pairs)
            .into_iter()
            .enumerate()
            .map(|(i, group)| DailyMix {
                name: format!("Daily Mix {}", i + 1),
                artists: top_artists(&group),
                covers: group.iter().filter_map(|s| s.thumbnail_url.clone()).take(4).collect(),
                seeds: group,
            })
            .collect()
    }

    /// The songs of one Daily Mix: its seeds' radios, blended for this listener, with slots kept for new artists.
    pub async fn play_daily(&self, yt: &InnerTube, seeds: &[Song], taste: &Taste, served: &HashMap<String, i64>) -> Vec<Song> {
        let radios = self.radios_of(yt, &seeds.iter().map(|s| (1., s.clone())).collect::<Vec<_>>()).await;
        blend_radios(&radios, taste, Blend { served: Some(served), day: Some(today()), explore: true, ..Default::default() })
    }

    /// An artist's top songs, found by name; None on any failure.
    async fn top_songs(&self, yt: &InnerTube, name: String) -> Option<Vec<Song>> {
        let hit = yt.search(&name, ItemKind::Artist).await.ok()?.into_iter().next()?;
        let songs = yt.artist(&hit.id).await.ok()?.top_songs;
        (!songs.is_empty()).then_some(songs)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn by(id: &str, artist: &str) -> Song {
        Song { id: id.into(), title: id.into(), artist: artist.into(), album: String::new(), duration_sec: 200, thumbnail_url: None }
    }

    #[test]
    fn a_daily_mix_is_named_by_its_two_most_frequent_artists() {
        let group = [by("1", "Prateek Kuhad"), by("2", "Arijit Singh, Shreya Ghoshal"), by("3", "Arijit Singh"), by("4", "Anuv Jain")];
        assert_eq!(top_artists(&group), ["Arijit Singh", "Prateek Kuhad"]);
        assert!(top_artists(&[]).is_empty());
    }
}
