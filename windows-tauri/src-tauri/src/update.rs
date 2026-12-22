//! Updates. Mero asks GitHub for the Windows release's `latest.json` when it starts and every few hours after, and downloads
//! a newer installer quietly; nothing runs until the person presses Install. The installer is only used if it carries the
//! signature of the key whose public half is in tauri.conf.json. Windows closes Mero for it, and it starts Mero again.

use std::{sync::Mutex, time::Duration};

use tauri::{async_runtime, AppHandle, Emitter, Manager};
use tauri_plugin_updater::{Update, UpdaterExt};

/// The update that is downloaded and waiting for Install.
#[derive(Default)]
pub struct Waiting(Mutex<Option<(Update, Vec<u8>)>>);

fn version(app: &AppHandle) -> Option<String> {
    app.state::<Waiting>().0.lock().unwrap().as_ref().map(|(u, _)| u.version.clone())
}

/// Looks for a newer version and downloads it. The version that is ready, if any (also one found by an earlier look).
async fn fetch(app: &AppHandle) -> Result<Option<String>, String> {
    let found = app.updater().map_err(|e| e.to_string())?.check().await.map_err(|e| e.to_string())?;
    let Some(update) = found else { return Ok(version(app)) };
    if version(app).as_deref() == Some(update.version.as_str()) {
        return Ok(version(app));
    }
    let bytes = update.download(|_, _| {}, || {}).await.map_err(|e| e.to_string())?;
    let ready = update.version.clone();
    *app.state::<Waiting>().0.lock().unwrap() = Some((update, bytes));
    let _ = app.emit("update-ready", &ready);
    Ok(Some(ready))
}

/// ponytail: every 6 hours is enough for a release that comes every few weeks; no backoff when offline, the next turn tries again.
pub fn start(app: AppHandle) {
    async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_secs(20)).await;
        loop {
            if !crate::quiet::gaming() {
                let _ = fetch(&app).await;
            }
            tokio::time::sleep(Duration::from_secs(6 * 3600)).await;
        }
    });
}

/// The version downloaded and waiting, if any: what Settings shows when it opens.
#[tauri::command]
pub fn pending_update(app: AppHandle) -> Option<String> {
    version(&app)
}

/// "Check for updates": looks now, and downloads what it finds.
#[tauri::command]
pub async fn check_update(app: AppHandle) -> Result<Option<String>, String> {
    fetch(&app).await
}

#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    if version(&app).is_none() {
        fetch(&app).await?;
    }
    let waiting = app.state::<Waiting>().0.lock().unwrap().take();
    if let Some((update, bytes)) = waiting {
        if let Err(e) = update.install(&bytes) {
            *app.state::<Waiting>().0.lock().unwrap() = Some((update, bytes)); // still there for another try
            return Err(e.to_string());
        }
    }
    Ok(())
}
