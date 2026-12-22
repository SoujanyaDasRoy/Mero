//! Updates. Mero asks GitHub for the Windows release's `latest.json` when it starts and every few hours after, and downloads
//! a newer installer quietly; nothing runs until the person presses Install. The installer is only used if it carries the
//! signature of the key whose public half is in tauri.conf.json. Windows closes Mero for it, and it starts Mero again.

use std::{sync::Mutex, time::Duration};

use serde::Serialize;
use tauri::{async_runtime, AppHandle, Emitter, Manager};
use tauri_plugin_updater::{Update, UpdaterExt};

/// The update that is downloaded and waiting for Install.
#[derive(Default)]
pub struct Waiting(Mutex<Option<(Update, Vec<u8>)>>);

/// What the window shows about the update that is ready.
#[derive(Serialize, Clone)]
pub struct Ready {
    version: String,
    /// Bytes downloaded.
    size: usize,
    notes: Option<String>,
}

fn ready(app: &AppHandle) -> Option<Ready> {
    app.state::<Waiting>().0.lock().unwrap().as_ref().map(|(u, b)| Ready { version: u.version.clone(), size: b.len(), notes: u.body.clone() })
}

/// Looks for a newer version and downloads it. The update that is ready, if any (also one found by an earlier look).
async fn fetch(app: &AppHandle) -> Result<Option<Ready>, String> {
    let found = app.updater().map_err(|e| e.to_string())?.check().await.map_err(|e| e.to_string())?;
    let Some(update) = found else { return Ok(ready(app)) };
    if ready(app).is_some_and(|r| r.version == update.version) {
        return Ok(ready(app));
    }
    let bytes = update.download(|_, _| {}, || {}).await.map_err(|e| e.to_string())?;
    *app.state::<Waiting>().0.lock().unwrap() = Some((update, bytes));
    let now = ready(app);
    let _ = app.emit("update-ready", &now);
    Ok(now)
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
pub fn pending_update(app: AppHandle) -> Option<Ready> {
    ready(&app)
}

/// "Check for updates": looks now, and downloads what it finds.
#[tauri::command]
pub async fn check_update(app: AppHandle) -> Result<Option<Ready>, String> {
    fetch(&app).await
}

#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    if ready(&app).is_none() {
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
