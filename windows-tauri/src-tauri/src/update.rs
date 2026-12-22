//! Updates. Mero asks GitHub for the Windows release's `latest.json`; the installer it points to is only run if it carries
//! the signature of the key whose public half is in tauri.conf.json. Windows closes Mero for the installer, which starts it
//! again when it is done.

use tauri::AppHandle;
use tauri_plugin_updater::{Update, UpdaterExt};

async fn newer(app: &AppHandle) -> Result<Option<Update>, String> {
    app.updater().map_err(|e| e.to_string())?.check().await.map_err(|e| e.to_string())
}

/// The version on offer, if it is newer than this one.
#[tauri::command]
pub async fn check_update(app: AppHandle) -> Result<Option<String>, String> {
    Ok(newer(&app).await?.map(|u| u.version))
}

#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    if let Some(update) = newer(&app).await? {
        update.download_and_install(|_, _| {}, || {}).await.map_err(|e| e.to_string())?;
    }
    Ok(())
}
