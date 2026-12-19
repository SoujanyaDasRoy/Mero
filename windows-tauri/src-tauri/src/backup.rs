//! Backup.kt and AutoBackup.kt: a zip saved or restored by hand, and a copy kept up to date in a folder of the person's.

use std::{
    fs,
    path::{Path, PathBuf},
};

use mero_core::data::backup;
use serde::Serialize;
use tauri::{AppHandle, State, async_runtime::spawn_blocking};
use tauri_plugin_dialog::DialogExt;

use crate::{Mero, commands::Failure};

type Answer<T> = Result<T, Failure>;

const FILE: &str = "mero-backup.zip";

fn disk(e: impl std::fmt::Display) -> Failure {
    Failure(format!("Mero couldn't write the backup: {e}"))
}

fn covers(mero: &Mero) -> PathBuf {
    mero.data.join("covers")
}

/// Written beside the old copy first, so a backup is never half there.
fn write_to(mero: &Mero, path: &Path, recovery: Option<&str>) -> Result<(), String> {
    let part = path.with_extension("part");
    let file = fs::File::create(&part).map_err(|e| e.to_string())?;
    backup::write(&mero.library, &covers(mero), recovery, file)?;
    fs::rename(&part, path).map_err(|e| e.to_string())
}

pub fn folder(mero: &Mero) -> Option<PathBuf> {
    mero.library.setting("backup_folder").filter(|f| !f.is_empty()).map(PathBuf::from)
}

/// The automatic copy. Quietly skipped when the folder is not there.
pub fn keep_copy(mero: &Mero) {
    if let Some(folder) = folder(mero) {
        let _ = write_to(mero, &folder.join(FILE), None);
    }
}

#[tauri::command]
pub async fn save_backup(app: AppHandle, mero: State<'_, Mero>, with_recovery: bool) -> Answer<bool> {
    let dialog = app.dialog().file().set_title("Back up Mero").set_file_name(FILE).add_filter("Zip", &["zip"]);
    let Some(path) = spawn_blocking(move || dialog.blocking_save_file()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(false) };
    let code = with_recovery.then(|| mero.sync.id.account().map(|a| a.recovery_code)).flatten();
    write_to(&mero, &path, code.as_deref()).map_err(disk)?;
    Ok(true)
}

#[derive(Serialize)]
pub struct Back {
    songs: usize,
    playlists: usize,
    plays: usize,
    recovery: Option<String>,
}

#[tauri::command]
pub async fn restore_backup(app: AppHandle, mero: State<'_, Mero>) -> Answer<Option<Back>> {
    let dialog = app.dialog().file().set_title("Restore a Mero backup").add_filter("Mero backup", &["zip"]);
    let Some(path) = spawn_blocking(move || dialog.blocking_pick_file()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(None) };
    let file = fs::File::open(path).map_err(|_| Failure("Mero couldn't open that file.".into()))?;
    let done = backup::restore(&mero.library, &covers(&mero), file).map_err(Failure)?;
    // downloads are files on the device they were made on, so only those that are here stay marked
    for song in mero.library.downloaded().map_err(disk)? {
        if !mero.player.has_download(&song.id) {
            mero.library.set_downloaded(&song.id, false).map_err(disk)?;
        }
    }
    mero.player.set_eq(crate::saved_eq(&mero.library));
    mero.changed(&app);
    Ok(Some(Back { songs: done.songs, playlists: done.playlists, plays: done.plays, recovery: done.recovery }))
}

#[tauri::command]
pub fn backup_folder(mero: State<Mero>) -> Option<PathBuf> {
    folder(&mero)
}

/// Chooses where the automatic copy goes, and makes the first one now.
#[tauri::command]
pub async fn choose_backup_folder(app: AppHandle, mero: State<'_, Mero>) -> Answer<bool> {
    let dialog = app.dialog().file().set_title("Keep a backup in");
    let Some(chosen) = spawn_blocking(move || dialog.blocking_pick_folder()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(false) };
    write_to(&mero, &chosen.join(FILE), None).map_err(disk)?;
    mero.library.set_setting("backup_folder", &chosen.to_string_lossy()).map_err(disk)?;
    Ok(true)
}

#[tauri::command]
pub fn forget_backup_folder(mero: State<Mero>) -> Answer<()> {
    mero.library.set_setting("backup_folder", "").map_err(disk)
}
