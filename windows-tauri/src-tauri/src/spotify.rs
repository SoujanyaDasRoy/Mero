//! Importing a Spotify playlist from its link: no account and no keys, only the page Spotify shows anyone.

use mero_core::music::{models::ItemKind, spotify};
use serde::Serialize;
use tauri::{AppHandle, Emitter, State};

use crate::{Mero, commands::Failure};

type Answer<T> = Result<T, Failure>;

#[derive(Serialize)]
pub struct Imported {
    id: String,
    found: usize,
    missing: Vec<String>,
    /// Spotify lists only the first 100 songs of a playlist; true when that is all there was to read.
    capped: bool,
}

#[tauri::command]
pub async fn spotify_import(app: AppHandle, mero: State<'_, Mero>, link: String) -> Answer<Imported> {
    let playlist = spotify::playlist_id(&link).ok_or_else(|| Failure("That doesn't look like a Spotify playlist link.".into()))?;
    let (name, tracks) = spotify::playlist(&spotify::client(), &playlist).await.map_err(Failure)?;
    let yt = &mero.yt;
    let search = |query: String| async move { yt.search(&query, ItemKind::Song).await.ok()?.into_iter().find_map(|i| i.song) };
    let total = tracks.len();
    let (found, missing) = spotify::matched(&tracks, search, |done| drop(app.emit("spotify-progress", (done, total)))).await;
    if found.is_empty() {
        return Err(Failure("None of those songs could be found on YouTube Music. Check your connection.".into()));
    }
    let free = mero.library.free_name(&name).map_err(|e| Failure(e.to_string()))?;
    let made = mero.library.create_playlist(&free, &found).map_err(|e| Failure(e.to_string()))?;
    mero.changed(&app);
    Ok(Imported { id: made, found: found.len(), missing, capped: total >= spotify::SHOWN })
}
