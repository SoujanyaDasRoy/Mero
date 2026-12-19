//! What the window may ask for. Each is a line or two over `mero-core`; `src/api.ts` is the other side of this file.

use std::{collections::HashMap, time::Duration};

use mero_core::{
    music::{
        innertube::YtError,
        links::parse_link,
        lyrics::Lyrics,
        models::{ArtistPage, CollectionPage, ItemKind, SearchItem, SearchPage, Song},
    },
    playback::{
        engine::{PlayerState, QueueState},
        equalizer::{BANDS, EqSettings},
        queue::Repeat,
        recorder::Origin,
    },
};
use serde::Serialize;
use serde_json::{Value, json};
use tauri::{AppHandle, State};

use crate::Mero;

/// Words for the person. Every screen that shows one offers to try again.
#[derive(Serialize)]
pub struct Failure(pub String);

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
pub fn play(mero: App, songs: Vec<Song>, start: usize, shuffle: Option<bool>) {
    if let Some(on) = shuffle {
        mero.player.set_shuffle(on);
    }
    mero.player.play(&songs, start, Origin::Chosen);
}

/// Before the song playing, or as the first if nothing is.
#[tauri::command]
pub fn play_next(mero: App, song: Song) {
    if mero.player.state().song.is_none() { mero.player.play(&[song], 0, Origin::Chosen) } else { mero.player.play_next(song) }
}

#[tauri::command]
pub fn add_to_queue(mero: App, songs: Vec<Song>) {
    match (mero.player.state().song, songs.is_empty()) {
        (None, false) => mero.player.play(&songs, 0, Origin::Chosen),
        _ => mero.player.add(songs, Origin::Chosen),
    }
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
pub fn set_sleep(mero: App, minutes: Option<u32>, after_track: bool) {
    mero.player.set_sleep(minutes.filter(|m| (1..=24 * 60).contains(m)), after_track);
}

#[tauri::command]
pub fn clear_upcoming(mero: App) {
    mero.player.clear_upcoming();
}

#[tauri::command]
pub fn set_shuffle(mero: App, on: bool) {
    mero.player.set_shuffle(on);
}

#[tauri::command]
pub fn set_repeat(mero: App, repeat: Repeat) {
    mero.player.set_repeat(repeat);
}

/// How fast songs play, heard at once and kept.
#[tauri::command]
pub fn set_speed(app: AppHandle, mero: App, speed: f32) -> Answer<()> {
    mero.player.set_speed(speed);
    mero.library.put_pref("speed", Some(&json!({ "t": "f", "v": speed }))).map_err(|e| Failure(e.to_string()))?;
    mero.changed(&app);
    Ok(())
}

#[tauri::command]
pub fn output_devices() -> Vec<String> {
    mero_core::playback::output::devices()
}

/// The speakers to play through; None follows Windows.
#[tauri::command]
pub fn set_output_device(app: AppHandle, mero: App, name: Option<String>) -> Answer<()> {
    mero.library.set_setting("output_device", name.as_deref().unwrap_or_default()).map_err(|e| Failure(e.to_string()))?;
    mero.player.set_device(name.filter(|n| !n.is_empty()));
    mero.changed(&app);
    Ok(())
}

/// The equalizer, heard at once and kept. Off keeps the curve for when it comes back on.
#[tauri::command]
pub fn set_eq(mero: App, on: bool, gains: [f32; BANDS], preamp: f32, preset: String) {
    mero.player.set_eq(if on { EqSettings { gains_db: gains, preamp_db: preamp } } else { EqSettings::default() });
    let l = &mero.library;
    let gains = gains.map(|g| g.to_string()).join(",");
    for (key, value) in [("eq_on", if on { "on" } else { "off" }), ("eq_gains", &gains), ("eq_preamp", &preamp.to_string()), ("eq_preset", &preset)] {
        let _ = l.set_setting(key, value);
    }
}

/// The preamp that keeps a curve from clipping without making it quieter than it needs to be.
#[tauri::command]
pub fn auto_preamp(gains: [f32; BANDS]) -> f64 {
    mero_core::playback::eq_design::auto_preamp_db(&gains)
}

#[tauri::command]
pub async fn search(mero: App<'_>, query: String, kind: ItemKind) -> Answer<Vec<SearchItem>> {
    Ok(mero.yt.search(&query, kind).await?)
}

#[tauri::command]
pub async fn search_page(mero: App<'_>, query: String, kind: ItemKind, continuation: Option<String>) -> Answer<SearchPage> {
    Ok(mero.yt.search_page(&query, kind, continuation.as_deref()).await?)
}

#[tauri::command]
pub async fn suggest(mero: App<'_>, input: String) -> Answer<Vec<String>> {
    Ok(mero.yt.suggest(&input).await?)
}

/// Songs like this one, without the song itself.
#[tauri::command]
pub async fn radio(mero: App<'_>, video_id: String) -> Answer<Vec<Song>> {
    Ok(mero.radio.similar(&mero.yt, &video_id).await?)
}

#[tauri::command]
pub async fn artist(mero: App<'_>, id: String) -> Answer<ArtistPage> {
    Ok(mero.yt.artist(&id).await?)
}

#[tauri::command]
pub async fn album(mero: App<'_>, id: String) -> Answer<CollectionPage> {
    Ok(mero.yt.album(&id).await?)
}

#[tauri::command]
pub async fn playlist(mero: App<'_>, id: String) -> Answer<CollectionPage> {
    Ok(mero.yt.playlist(&id).await?)
}

/// What a pasted YouTube address leads to: a song (found in YouTube Music's radio for it, which carries its details), or a playlist
/// to open. None when it is not one.
#[derive(Serialize)]
#[serde(rename_all = "camelCase", tag = "kind")]
pub enum Linked {
    Song { song: Song },
    Playlist { id: String },
}

#[tauri::command]
pub async fn open_link(mero: App<'_>, text: String) -> Answer<Option<Linked>> {
    let Some(link) = parse_link(&text) else { return Ok(None) };
    let Some(video) = link.video_id else { return Ok(link.playlist_id.map(|id| Linked::Playlist { id })) };
    let found = mero.yt.radio(&video, None).await?.songs.into_iter().find(|s| s.id == video);
    found.map(|song| Some(Linked::Song { song })).ok_or_else(|| Failure("That video can't be played here.".into()))
}

#[tauri::command]
pub async fn lyrics(mero: App<'_>, song: Song) -> Answer<Lyrics> {
    mero.lyrics.for_song(&song).await.map_err(|_| Failure("Couldn't look for lyrics. Check your connection.".into()))
}

/// "Wrong lyrics?": look again with words the person typed.
#[tauri::command]
pub async fn search_lyrics(mero: App<'_>, song: Song, query: String) -> Answer<Lyrics> {
    mero.lyrics.search(&song, &query).await.map_err(|_| Failure("Couldn't look for lyrics. Check your connection.".into()))
}

/// The settings the window uses, as plain values. Lyric size is a number, everything else words.
const SETTINGS: [&str; 16] = ["theme_mode", "accent", "close_to_tray", "display_name", "glass", "eq_on", "eq_gains", "eq_preamp", "eq_preset", "lyrics_scale", "infinite", "autopause", "resumeafter", "speed", "output_device", "no_metered"];

#[tauri::command]
pub fn settings(mero: App) -> HashMap<&'static str, Value> {
    SETTINGS.into_iter().filter_map(|k| Some((k, mero.library.pref(k).ok()??.get("v")?.clone()))).collect()
}

#[tauri::command]
pub fn set_setting(app: AppHandle, mero: App, key: String, value: Value) -> Answer<()> {
    if !SETTINGS.contains(&&*key) {
        return Err(Failure("Mero has no such setting.".into()));
    }
    // the shapes the phone uses, so they sync: {"t":"f","v":1.2} for a number, {"t":"s","v":"dark"} for words
    let typed = if value.is_number() { json!({ "t": "f", "v": value }) } else { json!({ "t": "s", "v": value.as_str().unwrap_or_default() }) };
    mero.library.put_pref(&key, Some(&typed)).map_err(|e| Failure(e.to_string()))?;
    mero.changed(&app);
    Ok(())
}
