//! Importing a Spotify playlist. The person's own client id and secret are sealed by Windows in a file of their own, outside
//! the library, so sync and backups never carry them.

use std::path::PathBuf;

use mero_core::{
    music::{models::ItemKind, spotify},
    sync::store::{protect, unprotect},
};
use serde::Serialize;
use tauri::{AppHandle, Emitter, State};

use crate::{Mero, commands::Failure};

type Answer<T> = Result<T, Failure>;

fn file(mero: &Mero) -> PathBuf {
    mero.data.join("spotify.key")
}

fn keys(mero: &Mero) -> Option<(String, String)> {
    let plain = unprotect(&std::fs::read_to_string(file(mero)).ok()?)?;
    plain.split_once('\n').map(|(id, secret)| (id.to_owned(), secret.to_owned()))
}

#[tauri::command]
pub fn spotify_ready(mero: State<Mero>) -> bool {
    keys(&mero).is_some()
}

#[tauri::command]
pub fn spotify_save_keys(mero: State<Mero>, id: String, secret: String) -> Answer<()> {
    let (id, secret) = (id.trim(), secret.trim());
    if id.is_empty() || secret.is_empty() {
        return Err(Failure("Both the client id and the secret are needed.".into()));
    }
    std::fs::write(file(&mero), protect(&format!("{id}\n{secret}"))).map_err(|e| Failure(e.to_string()))
}

#[tauri::command]
pub fn spotify_forget_keys(mero: State<Mero>) {
    let _ = std::fs::remove_file(file(&mero));
}

#[derive(Serialize)]
pub struct Imported {
    id: String,
    found: usize,
    missing: Vec<String>,
}

#[tauri::command]
pub async fn spotify_import(app: AppHandle, mero: State<'_, Mero>, link: String) -> Answer<Imported> {
    let playlist = spotify::playlist_id(&link).ok_or_else(|| Failure("That doesn't look like a Spotify playlist link.".into()))?;
    let (id, secret) = keys(&mero).ok_or_else(|| Failure("Add your Spotify client id and secret in Settings, Library first.".into()))?;
    let http = spotify::client();
    let token = spotify::token(&http, &id, &secret).await.map_err(Failure)?;
    let get = |url: String| spotify::get(&http, &token, url);
    let name = get(format!("https://api.spotify.com/v1/playlists/{playlist}?fields=name")).await.map_err(Failure)?["name"].as_str().unwrap_or("Spotify playlist").to_owned();
    let tracks = spotify::tracks(&playlist, get).await.map_err(Failure)?;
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
    Ok(Imported { id: made, found: found.len(), missing })
}
