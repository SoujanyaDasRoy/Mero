//! Mero ID as the window sees it, and when the library syncs: at start, every five minutes while open, a few seconds after
//! a change here, and at once when another device changed something (see live.rs). A test copy (MERO_DATA) never talks to the live site: only to the local one MERO_SITE names.

use std::{sync::Arc, time::Duration};

use mero_core::sync::{
    api::{IdApi, IdError, Me},
    id::{MeroId, PhoneLogin},
    state::LibraryState,
    store::{MeroIdStore, SyncState},
};
use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager, State, async_runtime};
use tokio::sync::{Mutex, Notify};

use crate::{Mero, commands::Failure};

type Answer<T> = Result<T, Failure>;

pub struct Sync {
    pub id: Arc<MeroId>,
    /// False in a test copy with no local site named: nothing is made or sent anywhere.
    pub allowed: bool,
    /// Rung by every change the person makes, so the change goes out shortly after.
    pub changed: Notify,
    /// Rung when another device changed the library on the site.
    pub fetch: Notify,
    running: std::sync::atomic::AtomicBool,
    phone: Mutex<Option<async_runtime::JoinHandle<()>>>,
}

fn failure(e: IdError) -> Failure {
    Failure(e.to_string())
}

impl Sync {
    pub fn new(mero_id_file: std::path::PathBuf, state: LibraryState) -> Self {
        let test_copy = std::env::var_os("MERO_DATA").is_some();
        let allowed = !test_copy || std::env::var_os("MERO_SITE").is_some();
        let name = format!("{} (Windows)", std::env::var("COMPUTERNAME").unwrap_or_else(|_| "PC".into()));
        let id = MeroId::new(IdApi::new(), MeroIdStore::new(mero_id_file), state, name);
        Self { id: Arc::new(id), allowed, changed: Notify::new(), fetch: Notify::new(), running: false.into(), phone: Mutex::new(None) }
    }

    fn check(&self) -> Answer<()> {
        if self.allowed { Ok(()) } else { Err(Failure("Sync is off in this test copy of Mero.".into())) }
    }
}

/// One sync; the window is told before and after, and reads the library again (the theme too).
async fn run(app: &AppHandle) {
    let sync = &app.state::<Mero>().sync;
    if sync.running.swap(true, std::sync::atomic::Ordering::SeqCst) {
        return;
    }
    let _ = app.emit("sync", ());
    // a PC with no Mero ID stays without one until the person logs in to the phone's or makes one
    let result = sync.id.sync_if_signed_in().await;
    sync.running.store(false, std::sync::atomic::Ordering::SeqCst);
    let _ = result;
    // group playlists (also those another device of this Mero ID just brought along) catch up with their friends
    crate::social::sync_groups(app).await;
    let _ = app.emit("sync", ());
    let _ = app.emit("library", ());
}

pub fn start(app: AppHandle) {
    if !app.state::<Mero>().sync.allowed || app.state::<Mero>().sync.id.store.state() == SyncState::Off {
        return;
    }
    let timer = app.clone();
    async_runtime::spawn(async move {
        loop {
            // not while a game has the screen: the next turn comes in five minutes anyway
            if !crate::quiet::gaming() {
                run(&timer).await;
            }
            tokio::time::sleep(Duration::from_secs(300)).await;
        }
    });
    let told = app.clone();
    async_runtime::spawn(async move {
        loop {
            let sync = &told.state::<Mero>().sync;
            sync.fetch.notified().await;
            // a big change comes in several parts; and one sync at a time, or this news would be missed
            tokio::time::sleep(Duration::from_secs(1)).await;
            while sync.running.load(std::sync::atomic::Ordering::SeqCst) {
                tokio::time::sleep(Duration::from_millis(300)).await;
            }
            run(&told).await;
        }
    });
    async_runtime::spawn(async move {
        loop {
            app.state::<Mero>().sync.changed.notified().await;
            // more changes in the next few seconds go in the same sync
            while tokio::time::timeout(Duration::from_secs(4), app.state::<Mero>().sync.changed.notified()).await.is_ok() {}
            run(&app).await;
        }
    });
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Status {
    /// "never", "on" or "off".
    state: &'static str,
    username: Option<String>,
    last_synced: i64,
    last_error: Option<String>,
    syncing: bool,
    allowed: bool,
}

#[tauri::command]
pub fn id_status(mero: State<Mero>) -> Status {
    let s = &mero.sync;
    let account = s.id.account();
    Status {
        state: match (s.id.store.state(), &account) {
            (SyncState::On, Some(_)) => "on",
            (SyncState::Off, _) => "off",
            _ => "never",
        },
        username: account.and_then(|a| a.username),
        last_synced: s.id.store.last_synced(),
        last_error: s.id.store.last_error(),
        syncing: s.running.load(std::sync::atomic::Ordering::SeqCst),
        allowed: s.allowed,
    }
}

#[tauri::command]
pub async fn id_sync_now(app: AppHandle, mero: State<'_, Mero>) -> Answer<()> {
    mero.sync.check()?;
    run(&app).await;
    match mero.sync.id.store.last_error() {
        Some(e) if mero.sync.id.account().is_some() => Err(Failure(e)),
        _ => Ok(()),
    }
}

#[tauri::command]
pub async fn id_turn_on(app: AppHandle, mero: State<'_, Mero>) -> Answer<()> {
    mero.sync.check()?;
    mero.sync.id.turn_on().await.map_err(failure)?;
    let _ = app.emit("library", ());
    Ok(())
}

#[tauri::command]
pub async fn id_turn_off(app: AppHandle, mero: State<'_, Mero>) -> Answer<()> {
    mero.sync.check()?;
    mero.sync.id.turn_off().await.map_err(failure)?;
    let _ = app.emit("sync", ());
    Ok(())
}

#[tauri::command]
pub async fn id_set_credentials(mero: State<'_, Mero>, username: String, pin: String) -> Answer<()> {
    mero.sync.check()?;
    valid(&username, &pin)?;
    mero.sync.id.set_credentials(&username, &pin).await.map_err(failure)
}

/// "Forgot password": the recovery code proves who this is, so this PC joins that Mero ID and sets a new password for it.
/// The old password stops working everywhere; devices already signed in stay signed in.
#[tauri::command]
pub async fn id_reset_password(app: AppHandle, mero: State<'_, Mero>, code: String, username: String, password: String) -> Answer<()> {
    mero.sync.check()?;
    valid(&username, &password)?;
    mero.sync.id.log_in_with_code(&code).await.map_err(failure)?;
    mero.sync.id.set_credentials(&username, &password).await.map_err(failure)?;
    let _ = app.emit("library", ());
    Ok(())
}

fn valid(username: &str, password: &str) -> Answer<()> {
    mero_core::sync::id::check_credentials(username, password).map_err(|why| Failure(why.into()))
}

#[tauri::command]
pub async fn id_log_in(app: AppHandle, mero: State<'_, Mero>, username: String, pin: String) -> Answer<()> {
    mero.sync.check()?;
    mero.sync.id.log_in(&username, &pin).await.map_err(|e| match e {
        IdError::WrongPin { left: Some(n) } if n > 0 => Failure(format!("Wrong username or password. {n} tries left.")),
        IdError::WrongPin { .. } => Failure("Wrong username or password.".into()),
        e => failure(e),
    })?;
    let _ = app.emit("library", ());
    Ok(())
}

#[tauri::command]
pub async fn id_log_in_code(app: AppHandle, mero: State<'_, Mero>, code: String) -> Answer<()> {
    mero.sync.check()?;
    mero.sync.id.log_in_with_code(&code).await.map_err(failure)?;
    let _ = app.emit("library", ());
    Ok(())
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PhoneLoginShown {
    code: String,
    check: String,
    expires: i64,
    /// The QR as an SVG picture.
    qr: String,
}

/// Starts "Log in with your phone". The window hears "phone-login" with true when the phone approved, false when it ran out
/// of time, or the failure's words.
#[tauri::command]
pub async fn id_phone_login(app: AppHandle, mero: State<'_, Mero>) -> Answer<PhoneLoginShown> {
    mero.sync.check()?;
    let login: PhoneLogin = mero.sync.id.start_phone_login().await.map_err(failure)?;
    let qr = qrcode::QrCode::new(login.link.as_bytes()).map_err(|_| Failure("Couldn't make the QR code.".into()))?;
    let shown = PhoneLoginShown {
        qr: qr.render::<qrcode::render::svg::Color>().min_dimensions(220, 220).quiet_zone(true).build(),
        code: login.code.clone(),
        check: login.check.clone(),
        expires: login.expires,
    };
    let id = mero.sync.id.clone();
    let tell = app.clone();
    let waiting = async_runtime::spawn(async move {
        let outcome = match id.finish_phone_login(login).await {
            Ok(done) => serde_json::json!(done),
            Err(e) => serde_json::json!(e.to_string()),
        };
        let _ = tell.emit("phone-login", outcome);
        let _ = tell.emit("library", ());
    });
    if let Some(old) = mero.sync.phone.lock().await.replace(waiting) {
        old.abort();
    }
    Ok(shown)
}

#[tauri::command]
pub async fn id_phone_login_cancel(mero: State<'_, Mero>) -> Answer<()> {
    if let Some(w) = mero.sync.phone.lock().await.take() {
        w.abort();
    }
    Ok(())
}

#[tauri::command]
pub async fn id_devices(mero: State<'_, Mero>) -> Answer<Me> {
    mero.sync.check()?;
    mero.sync.id.me().await.map_err(failure)
}

#[tauri::command]
pub async fn id_log_out_device(mero: State<'_, Mero>, session: i64) -> Answer<()> {
    mero.sync.check()?;
    mero.sync.id.log_out_device(session).await.map_err(failure)
}

#[tauri::command]
pub async fn id_log_out_others(mero: State<'_, Mero>) -> Answer<()> {
    mero.sync.check()?;
    mero.sync.id.log_out_others().await.map_err(failure)
}

/// Shown only when asked for: anyone with it can open the library.
#[tauri::command]
pub fn id_recovery_code(mero: State<Mero>) -> Option<String> {
    mero.sync.id.account().map(|a| a.recovery_code)
}
