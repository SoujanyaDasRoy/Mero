//! Playlists given to friends and taken from them: share links and `.mero` files.

use std::{
    collections::HashMap,
    io::Read,
    path::{Path, PathBuf},
};

use mero_core::{
    data::{library::{UNAVAILABLE, now_ms}, local_songs, playlist_file},
    music::models::Song,
    playback::recorder::Origin,
    social::share::{SharedLink, parse_shared},
};
use serde::Serialize;
use tauri::{AppHandle, State, async_runtime::spawn_blocking};
use tauri_plugin_dialog::DialogExt;

use crate::{Mero, commands::Failure, library::song_from_file, social::resolve};

type Answer<T> = Result<T, Failure>;

fn fail(e: impl ToString) -> Failure {
    Failure(e.to_string())
}

/// A test copy never talks to the live share site.
fn online(mero: &Mero) -> Answer<()> {
    mero.sync.allowed.then_some(()).ok_or_else(|| Failure("Share links are off in this test copy of Mero.".into()))
}

struct Found {
    name: String,
    ids: Vec<String>,
    cover: Option<String>,
}

async fn look(mero: &Mero, text: &str) -> Answer<Option<Found>> {
    Ok(match parse_shared(text) {
        None => None,
        Some(SharedLink::Long { name, ids }) => Some(Found { name, ids, cover: None }),
        Some(SharedLink::Short(code)) => {
            online(mero)?;
            let list = mero.social.shares.fetch(&code).await.map_err(fail)?;
            Some(Found { name: list.name, ids: list.ids, cover: list.cover.then_some(code) })
        }
    })
}

#[derive(Serialize)]
pub struct SharedPreview {
    name: String,
    count: usize,
}

/// What a pasted link would add, or None when it is not a playlist link.
#[tauri::command]
pub async fn shared_preview(mero: State<'_, Mero>, text: String) -> Answer<Option<SharedPreview>> {
    Ok(look(&mero, &text).await?.map(|f| SharedPreview { name: f.name, count: f.ids.len() }))
}

/// Adds a shared link's playlist to the library; its id.
#[tauri::command]
pub async fn shared_import(app: AppHandle, mero: State<'_, Mero>, text: String) -> Answer<String> {
    let found = look(&mero, &text).await?.ok_or_else(|| Failure("That isn't a playlist link.".into()))?;
    let mut known: HashMap<String, Song> = found.ids.iter().filter_map(|id| mero.library.song(id).ok().flatten()).filter(|s| s.title != UNAVAILABLE).map(|s| (s.id.clone(), s)).collect();
    let unknown: Vec<String> = found.ids.iter().filter(|id| !known.contains_key(*id)).cloned().collect();
    known.extend(resolve(app.clone(), unknown).await.into_iter().map(|s| (s.id.clone(), s)));
    if known.is_empty() {
        return Err(Failure("Couldn't get the songs from YouTube. Check your connection and paste the link again.".into()));
    }
    let songs: Vec<Song> = found.ids.into_iter().map(|id| known.remove(&id).unwrap_or(Song { id, title: UNAVAILABLE.into(), artist: String::new(), album: String::new(), duration_sec: 0, thumbnail_url: None })).collect();
    let cover = match found.cover {
        Some(code) => mero.social.shares.cover(&code).await,
        None => None,
    };
    add(&app, &mero, &found.name, None, &songs, cover)
}

fn open_list(app: &AppHandle, mero: &Mero, from: &Path) -> Answer<String> {
    let mut text = String::new();
    // the phone's limit, so a huge file is not read into memory
    std::fs::File::open(from).and_then(|f| f.take(8 << 20).read_to_string(&mut text)).map_err(|_| Failure("That file couldn't be read.".into()))?;
    let list = playlist_file::decode(&text).ok_or_else(|| Failure("That file isn't a Mero playlist.".into()))?;
    add(app, mero, &list.name, list.description.as_deref(), &list.songs, None)
}

/// A file double-clicked in Explorer: a playlist file is added (its id comes back), music is added to "On this PC" and played.
#[tauri::command]
pub async fn open_file(app: AppHandle, mero: State<'_, Mero>, path: PathBuf) -> Answer<Option<String>> {
    if path.extension().is_some_and(|e| e.eq_ignore_ascii_case(playlist_file::EXTENSION)) {
        return open_list(&app, &mero, &path).map(Some);
    }
    if !local_songs::is_audio_file(&path) {
        return Err(Failure("Mero can't open that kind of file.".into()));
    }
    let (title, artist, album, seconds) = song_from_file(&path).ok_or_else(|| Failure("That file couldn't be read.".into()))?;
    let song = mero.library.add_local(&path, &title, &artist, &album, seconds).map_err(fail)?;
    mero.changed(&app);
    mero.player.play(&[song], 0, Origin::Chosen);
    Ok(None)
}

fn add(app: &AppHandle, mero: &Mero, name: &str, description: Option<&str>, songs: &[Song], cover: Option<Vec<u8>>) -> Answer<String> {
    let name = mero.library.free_name(name).map_err(fail)?;
    let id = mero.library.create_playlist(&name, songs).map_err(fail)?;
    if description.is_some() {
        mero.library.describe_playlist(&id, description).map_err(fail)?;
    }
    if let Some(jpeg) = cover.filter(|c| c.starts_with(&[0xff, 0xd8, 0xff])) {
        let folder = mero.data.join("covers");
        let file = folder.join(format!("{id}-{}.jpg", now_ms()));
        // a cover that cannot be saved is only a missing picture
        if std::fs::create_dir_all(&folder).and_then(|()| std::fs::write(&file, jpeg)).is_ok() {
            let _ = mero.library.set_playlist_cover(&id, Some(&file.to_string_lossy()));
        }
    }
    mero.changed(app);
    Ok(id)
}

/// A link friends can open for 30 days. `playlist` is the person's own one, whose chosen cover goes with it.
#[tauri::command]
pub async fn share_link(mero: State<'_, Mero>, name: String, song_ids: Vec<String>, playlist: Option<String>) -> Answer<String> {
    online(&mero)?;
    let cover = playlist.and_then(|id| mero.library.playlist(&id).ok().flatten()?.cover_path).and_then(|p| std::fs::read(p).ok());
    mero.social.shares.publish(&name, &song_ids, cover.as_deref()).await.map_err(fail)
}

/// False when the person closed the dialog.
#[tauri::command]
pub async fn save_playlist_file(app: AppHandle, name: String, description: Option<String>, songs: Vec<Song>) -> Answer<bool> {
    let dialog = app.dialog().file().set_title("Save playlist").set_file_name(playlist_file::file_name(&name)).add_filter("Mero playlist", &[playlist_file::EXTENSION]);
    let Some(to) = spawn_blocking(move || dialog.blocking_save_file()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(false) };
    std::fs::write(to, playlist_file::encode(&name, description.as_deref(), &songs)).map_err(|e| Failure(format!("Couldn't save the file: {e}")))?;
    Ok(true)
}

/// Adds the playlist in a chosen `.mero` file; its id, or None when nothing was picked.
#[tauri::command]
pub async fn open_playlist_file(app: AppHandle, mero: State<'_, Mero>) -> Answer<Option<String>> {
    let dialog = app.dialog().file().set_title("Open a playlist file").add_filter("Mero playlist", &[playlist_file::EXTENSION]);
    let Some(from) = spawn_blocking(move || dialog.blocking_pick_file()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(None) };
    open_list(&app, &mero, &from).map(Some)
}
