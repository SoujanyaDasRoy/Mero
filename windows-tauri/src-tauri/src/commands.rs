//! What the window may ask for. Each is a line or two over `mero-core`; `src/api.ts` is the other side of this file.

use std::time::Duration;

use mero_core::{
    music::{innertube::YtError, lyrics::Lyrics, models::{ItemKind, SearchItem, Song}},
    playback::{engine::{PlayerState, QueueState}, queue::Repeat},
};
use serde::Serialize;
use tauri::State;

use crate::Mero;

/// Words for the person. Every screen that shows one offers to try again.
#[derive(Serialize)]
pub struct Failure(String);

impl From<YtError> for Failure {
    fn from(e: YtError) -> Self {
        Self(match e {
            YtError::Network => "Couldn't reach YouTube Music. Check your connection.".into(),
            YtError::Answer(_) => "YouTube Music gave an answer Mero couldn't read.".into(),
        })
    }
}

type Answer<T> = Result<T, Failure>;
type App<'a> = State<'a, Mero>;

#[tauri::command]
pub fn player(mero: App) -> PlayerState {
    mero.player.state()
}

#[tauri::command]
pub fn queue(mero: App) -> QueueState {
    mero.player.queue()
}

#[tauri::command]
pub fn play(mero: App, songs: Vec<Song>, start: usize) {
    mero.player.play(&songs, start);
}

#[tauri::command]
pub fn play_next(mero: App, song: Song) {
    mero.player.play_next(song);
}

#[tauri::command]
pub fn add_to_queue(mero: App, songs: Vec<Song>) {
    mero.player.add(songs);
}

#[tauri::command]
pub fn jump_to(mero: App, item: usize) {
    mero.player.jump_to(item);
}

#[tauri::command]
pub fn remove_from_queue(mero: App, item: usize) {
    mero.player.remove(item);
}

#[tauri::command]
pub fn move_in_queue(mero: App, from: usize, to: usize) {
    mero.player.move_item(from, to);
}

#[tauri::command]
pub fn toggle(mero: App) {
    mero.player.toggle();
}

#[tauri::command]
pub fn next(mero: App) {
    mero.player.next();
}

#[tauri::command]
pub fn previous(mero: App) {
    mero.player.previous();
}

#[tauri::command]
pub fn retry(mero: App) {
    mero.player.play_current();
}

#[tauri::command]
pub fn seek(mero: App, ms: u64) {
    mero.player.seek(Duration::from_millis(ms));
}

#[tauri::command]
pub fn set_volume(mero: App, volume: f32) {
    mero.player.set_volume(volume);
}

#[tauri::command]
pub fn set_shuffle(mero: App, on: bool) {
    mero.player.set_shuffle(on);
}

#[tauri::command]
pub fn set_repeat(mero: App, repeat: Repeat) {
    mero.player.set_repeat(repeat);
}

#[tauri::command]
pub async fn search(mero: App<'_>, query: String, kind: ItemKind) -> Answer<Vec<SearchItem>> {
    Ok(mero.yt.search(&query, kind).await?)
}

#[tauri::command]
pub async fn suggest(mero: App<'_>, input: String) -> Answer<Vec<String>> {
    Ok(mero.yt.suggest(&input).await?)
}

/// Songs like this one, without the song itself.
#[tauri::command]
pub async fn radio(mero: App<'_>, video_id: String) -> Answer<Vec<Song>> {
    let mut songs = mero.yt.radio(&video_id, None).await?.songs;
    songs.retain(|s| s.id != video_id);
    Ok(songs)
}

fn no_lyrics_service(_: impl std::error::Error) -> Failure {
    Failure("Couldn't look for lyrics. Check your connection.".into())
}

#[tauri::command]
pub async fn lyrics(mero: App<'_>, song: Song) -> Answer<Lyrics> {
    mero.lyrics.for_song(&song).await.map_err(no_lyrics_service)
}

/// "Wrong lyrics?": look again with words the person typed.
#[tauri::command]
pub async fn search_lyrics(mero: App<'_>, song: Song, query: String) -> Answer<Lyrics> {
    mero.lyrics.search(&song, &query).await.map_err(no_lyrics_service)
}
