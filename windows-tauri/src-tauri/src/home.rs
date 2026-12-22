//! What Home is made of. The parts from the library come at once; the parts from YouTube follow, and the last YouTube Home is kept,
//! so the page is full the moment it opens and freshened behind.

use std::collections::{HashMap, HashSet};

use futures::future::join_all;
use mero_core::music::fetch::is_video_id;
use mero_core::{
    data::{library::now_ms, local_songs},
    music::{
        freshness::{add_served, daily_pick, discover_filter, mix_seeds_for_day, parse_served, rediscover, today, top_artists},
        models::{ItemKind, Shelf, Song},
        radio::DailyMix,
        recommender::{Blend, blend_radios, stats_from, taste_from},
    },
    playback::recorder::Origin,
};
use serde::Serialize;
use tauri::State;

use crate::{Mero, commands::Failure};

type App<'a> = State<'a, Mero>;
type Answer<T> = Result<T, Failure>;

const SERVED: &str = "mix_served";

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ArtistMix {
    artist: String,
    seed: Song,
}

/// The parts of Home that come from the library alone.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TasteNow {
    name: String,
    /// For Your Mix: the covers and names of the songs it grows from. Empty until something has been liked or played.
    mix_covers: Vec<String>,
    mix_artists: Vec<String>,
    recent: Vec<Song>,
    heavy: Vec<Song>,
    liked: Vec<Song>,
    mixes: Vec<ArtistMix>,
    rediscover: Vec<Song>,
}

/// The artists played most (or else lately), for the faces on the search box's start page. Files on this PC are left out: their
/// artist tag is not a name to search YouTube for.
#[tauri::command]
pub fn front_artists(mero: App) -> Vec<String> {
    let mut history = mero.library.most_played(50).unwrap_or_default();
    if history.is_empty() {
        history = mero.library.recently_played(50).unwrap_or_default();
    }
    history.retain(|s| is_video_id(&s.id));
    top_artists(&history, 8)
}

#[tauri::command]
pub fn taste(mero: App) -> TasteNow {
    let l = &mero.library;
    let taste = taste_from(l, 45., 15);
    let mut artists: Vec<String> = Vec::new();
    for s in &taste.seeds {
        if !s.song.artist.is_empty() && !artists.contains(&s.song.artist) {
            artists.push(s.song.artist.clone());
        }
    }
    let mut covers: Vec<String> = Vec::new();
    for url in taste.seeds.iter().filter_map(|s| s.song.thumbnail_url.clone()) {
        if !covers.contains(&url) {
            covers.push(url);
        }
    }
    let most = l.most_played(50).unwrap_or_default();
    let liked = l.liked().unwrap_or_default();
    let ranked: Vec<Song> = most.iter().chain(&liked).cloned().collect();
    TasteNow {
        name: l.setting("display_name").unwrap_or_default(),
        mix_covers: covers.into_iter().take(4).collect(),
        mix_artists: artists.into_iter().take(3).collect(),
        recent: l.recently_played(18).unwrap_or_default(),
        heavy: most.into_iter().take(8).collect(),
        mixes: mix_seeds_for_day(&ranked, today(), 4).into_iter().map(|(artist, seed)| ArtistMix { artist, seed }).collect(),
        rediscover: rediscover(&stats_from(l, now_ms()), now_ms(), today(), 15),
        liked: liked.into_iter().take(1).collect(),
    }
}

fn served(mero: &Mero) -> HashMap<String, i64> {
    parse_served(&mero.library.setting(SERVED).unwrap_or_default())
}

/// What a mix showed is held back for a week, so tomorrow's is different.
fn remember_served(mero: &Mero, songs: &[Song]) {
    let ids: Vec<String> = songs.iter().take(25).map(|s| s.id.clone()).collect();
    let _ = mero.library.set_setting(SERVED, &add_served(&mero.library.setting(SERVED).unwrap_or_default(), &ids, today()));
}

/// Today's Daily Mixes: the favourites grouped by the moods they are listened in.
#[tauri::command]
pub async fn daily_mixes(mero: App<'_>) -> Answer<Vec<DailyMix>> {
    Ok(mero.radio.daily_mixes(&mero.yt, &taste_from(&mero.library, 45., 15)).await)
}

#[tauri::command]
pub async fn play_daily_mix(mero: App<'_>, seeds: Vec<Song>) -> Answer<()> {
    let songs = mero.radio.play_daily(&mero.yt, &seeds, &taste_from(&mero.library, 45., 15), &served(&mero)).await;
    start(&mero, songs)
}

/// "More like" one of the last songs played: which one changes from day to day.
#[derive(Serialize)]
pub struct MoreLike {
    seed: Song,
    songs: Vec<Song>,
}

#[tauri::command]
pub async fn more_like(mero: App<'_>) -> Answer<Option<MoreLike>> {
    let recent: Vec<Song> = mero.library.recently_played(5).unwrap_or_default().into_iter().filter(|s| !local_songs::is_not_youtube(&s.id)).collect();
    let Some(seed) = daily_pick(&recent, today(), 20, 1, |_| 1.).pop() else { return Ok(None) };
    let taste = taste_from(&mero.library, 45., 15);
    let songs = mero.radio.after(&mero.yt, &seed.id, &taste, None).await?;
    Ok(Some(MoreLike { seed, songs: songs.into_iter().take(15).collect() }))
}

/// New to this listener, close to what they play.
#[tauri::command]
pub async fn top_picks(mero: App<'_>) -> Answer<Vec<Song>> {
    let taste = taste_from(&mero.library, 45., 15);
    let day = today();
    let picks = daily_pick(&taste.seeds, day, 40, 3, |s| s.weight);
    let radios = join_all(picks.iter().map(|p| mero.radio.similar(&mero.yt, &p.song.id))).await;
    let mut pool: Vec<Song> = radios.into_iter().flatten().flatten().collect();
    fastrand::Rng::with_seed(day as u64).shuffle(&mut pool);
    let recent: HashSet<String> = mero.library.recently_played(50).unwrap_or_default().into_iter().map(|s| s.id).collect();
    let played: HashSet<String> = taste.plays.keys().cloned().chain(recent).collect();
    let known: HashSet<String> = taste.artist_affinity.keys().cloned().collect();
    Ok(discover_filter(&pool, &played, &known, 15))
}

/// YouTube Music's own Home. The last one is kept on disk: asked for with `fresh` false it comes from there at once (when there is one).
#[tauri::command]
pub async fn youtube_home(mero: App<'_>, fresh: bool) -> Answer<Vec<Shelf>> {
    let kept = mero.data.join("cache").join("home.json");
    if !fresh && let Some(shelves) = std::fs::read(&kept).ok().and_then(|b| serde_json::from_slice(&b).ok()) {
        return Ok(shelves);
    }
    let shelves = mero.yt.home(3).await?;
    if let Ok(bytes) = serde_json::to_vec(&shelves) {
        let _ = std::fs::create_dir_all(kept.parent().expect("a folder")).and_then(|()| std::fs::write(&kept, bytes));
    }
    Ok(shelves)
}

fn start(mero: &Mero, songs: Vec<Song>) -> Answer<()> {
    if songs.is_empty() {
        return Err(Failure("Couldn't make a mix right now. Check your connection and try again.".into()));
    }
    remember_served(mero, &songs);
    mero.player.play(&songs, 0, Origin::Mix);
    Ok(())
}

#[tauri::command]
pub async fn play_your_mix(mero: App<'_>) -> Answer<()> {
    let songs = mero.radio.mix(&mero.yt, &taste_from(&mero.library, 45., 15), &served(&mero)).await;
    start(&mero, songs)
}

/// An artist's mix from one of their songs: that song first, then its radio with this week's mix songs held back.
#[tauri::command]
pub async fn play_artist_mix(mero: App<'_>, seed: Song) -> Answer<()> {
    let rest = mero.radio.after(&mero.yt, &seed.id, &taste_from(&mero.library, 45., 6), Some(&served(&mero))).await?;
    start(&mero, std::iter::once(seed).chain(rest).collect())
}

/// A mood is a search ("chill songs"), ranked for this listener.
#[tauri::command]
pub async fn play_mood(mero: App<'_>, query: String) -> Answer<()> {
    let found: Vec<Song> = mero.yt.search(&query, ItemKind::Song).await?.into_iter().filter_map(|i| i.song).collect();
    let ranked = blend_radios(&[(1., found)], &taste_from(&mero.library, 45., 6), Blend::default());
    start(&mero, ranked)
}
