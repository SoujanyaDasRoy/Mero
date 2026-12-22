//! Podcasts: shows from Apple's directory, episodes from each show's own feed.

use mero_core::music::{models::Song, podcast::Show};
use serde::Serialize;
use tauri::State;

use crate::{Mero, commands::Failure};

type App<'a> = State<'a, Mero>;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EpisodeRow {
    song: Song,
    published_at: Option<i64>,
}

#[tauri::command]
pub async fn podcast_search(mero: App<'_>, term: String) -> Result<Vec<Show>, Failure> {
    mero.podcasts.search(&term).await.map_err(Failure)
}

/// A show's episodes, newest first as it lists them. Where each one's audio is gets remembered here, so a liked or queued episode
/// plays again without the feed.
#[tauri::command]
pub async fn podcast_episodes(mero: App<'_>, feed: String) -> Result<Vec<EpisodeRow>, Failure> {
    let episodes = mero.podcasts.episodes(&feed).await.map_err(Failure)?;
    let urls: Vec<(String, String)> = episodes.iter().map(|e| (e.song.id.clone(), e.url.clone())).collect();
    mero.library.set_episode_urls(&urls).map_err(|_| Failure("Mero couldn't save this show's episodes on this computer.".into()))?;
    Ok(episodes.into_iter().map(|e| EpisodeRow { song: e.song, published_at: e.published_at }).collect())
}
