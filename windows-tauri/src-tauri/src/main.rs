//! Spike shell (plan Task 3): search, play, lyrics, EQ, tray. The real engine, queue and commands replace this in Tasks 7 and 8.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use std::{
    path::PathBuf,
    sync::{Arc, Mutex, atomic::{AtomicU64, Ordering::SeqCst}},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};

use mero_core::{
    music::{fetch::{AudioSource, YouTube, is_video_id}, innertube::InnerTube, lyrics::{Lyrics, LyricsClient}, models::{ItemKind, SearchItem, Song}},
    playback::{decode::Decoder, equalizer::EqSettings, output::{Output, OutputEvent}},
};
use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager, State, WebviewWindow, WindowEvent, menu::{Menu, MenuItem}, tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent}};

#[derive(Clone, Copy, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
enum Status {
    Idle,
    Loading,
    Playing,
    Paused,
    Failed,
}

/// What the window draws. The position is where the song was at `at_ms`; the window works out the rest, so nothing is sent while a song just plays.
#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct PlayerState {
    status: Status,
    song: Option<Song>,
    position_ms: u64,
    at_ms: u64,
    duration_ms: u64,
    error: Option<String>,
    eq_on: bool,
}

struct Now {
    status: Status,
    song: Option<Song>,
    output: Option<Output>,
    error: Option<String>,
    eq: EqSettings,
}

struct Mero {
    yt: InnerTube,
    audio: YouTube,
    lyrics: LyricsClient,
    cache: PathBuf,
    now: Mutex<Now>,
    turn: AtomicU64,
}

type Shared = Arc<Mero>;

impl Mero {
    fn state(&self) -> PlayerState {
        let n = self.now.lock().unwrap();
        let ms = |d: Duration| d.as_millis() as u64;
        PlayerState {
            status: n.status,
            position_ms: n.output.as_ref().map_or(0, |o| ms(o.position())),
            at_ms: ms(SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default()),
            duration_ms: n.output.as_ref().map_or_else(|| n.song.as_ref().map_or(0, |s| s.duration_sec as u64 * 1000), |o| ms(o.duration())),
            song: n.song.clone(),
            error: n.error.clone(),
            eq_on: n.eq != EqSettings::default(),
        }
    }

    fn tell(&self, app: &AppHandle) {
        let _ = app.emit("player", self.state());
    }

    async fn open(&self, song: &Song) -> Result<Decoder, String> {
        if !is_video_id(&song.id) {
            return Err("That song can't be played.".into());
        }
        let file = self.cache.join(format!("{}.m4a", song.id));
        if !file.exists() {
            tokio::fs::create_dir_all(&self.cache).await.map_err(|e| e.to_string())?;
            self.audio.fetch(&song.id, &file).await.map_err(|e| format!("Couldn't get this song: {e}"))?;
        }
        Decoder::open(&file).map_err(|e| format!("This song couldn't be played: {e}"))
    }
}

#[tauri::command]
async fn search(mero: State<'_, Shared>, query: String) -> Result<Vec<SearchItem>, String> {
    mero.yt.search(&query, ItemKind::Song).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn lyrics(mero: State<'_, Shared>, song: Song) -> Result<Lyrics, String> {
    mero.lyrics.for_song(&song).await.map_err(|_| "Couldn't look for lyrics. Check your connection.".into())
}

#[tauri::command]
fn player(mero: State<'_, Shared>) -> PlayerState {
    mero.state()
}

#[tauri::command]
async fn play(app: AppHandle, mero: State<'_, Shared>, song: Song) -> Result<(), String> {
    let pressed = Instant::now();
    let turn = mero.turn.fetch_add(1, SeqCst) + 1;
    let eq = {
        let mut n = mero.now.lock().unwrap();
        (n.status, n.song, n.output, n.error) = (Status::Loading, Some(song.clone()), None, None);
        n.eq
    };
    mero.tell(&app);
    let decoder = mero.open(&song).await;
    if mero.turn.load(SeqCst) != turn {
        return Ok(()); // another song was pressed meanwhile
    }
    let (again, handle) = (mero.inner().clone(), app.clone());
    let started = decoder.and_then(|d| {
        Output::start(d, Duration::ZERO, &eq, 1., move |event| {
            if again.turn.load(SeqCst) == turn {
                let mut n = again.now.lock().unwrap();
                n.status = if event == OutputEvent::Ended { Status::Idle } else { Status::Failed };
                n.error = (event == OutputEvent::Lost).then(|| "There is nothing to play through.".into());
                drop(n);
                again.tell(&handle);
            }
        })
        .map_err(|e| format!("The speakers couldn't be opened: {e}"))
    });
    {
        let mut n = mero.now.lock().unwrap();
        match started {
            Ok(o) => (n.status, n.output) = (Status::Playing, Some(o)),
            Err(e) => (n.status, n.error) = (Status::Failed, Some(e)),
        }
    }
    eprintln!("click to sound: {:?}", pressed.elapsed());
    mero.tell(&app);
    Ok(())
}

#[tauri::command]
fn toggle(app: AppHandle, mero: State<'_, Shared>) {
    {
        let mut n = mero.now.lock().unwrap();
        let on = n.status == Status::Paused;
        if let (Some(o), Status::Playing | Status::Paused) = (&n.output, n.status) {
            o.set_playing(on);
            n.status = if on { Status::Playing } else { Status::Paused };
        }
    }
    mero.tell(&app);
}

#[tauri::command]
fn seek(app: AppHandle, mero: State<'_, Shared>, ms: u64) {
    if let Some(o) = &mero.now.lock().unwrap().output {
        o.seek(Duration::from_millis(ms));
    }
    mero.tell(&app);
}

#[tauri::command]
fn bass(app: AppHandle, mero: State<'_, Shared>, on: bool) {
    {
        let mut n = mero.now.lock().unwrap();
        n.eq = if on { EqSettings { gains_db: [9., 8., 6., 3., 0., 0., 0., 1., 2., 2.], preamp_db: -6. } } else { EqSettings::default() };
        if let Some(o) = &n.output {
            o.set_eq(&n.eq);
        }
    }
    mero.tell(&app);
}

/// While the window is in the tray the web engine gives back what it can; the music does not need it.
fn rest(window: &WebviewWindow, resting: bool) {
    let _ = window.with_webview(move |w| {
        use webview2_com::Microsoft::Web::WebView2::Win32::*;
        use windows_core::Interface;
        let level = if resting { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW } else { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL };
        // SAFETY: called on the thread that owns the web view, which is where Tauri runs this.
        unsafe {
            let _ = w.controller().SetIsVisible(!resting);
            let _ = w.controller().CoreWebView2().and_then(|v| v.cast::<ICoreWebView2_19>()).and_then(|v| v.SetMemoryUsageTargetLevel(level));
        }
    });
}

fn show(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        rest(&w, false);
        let _ = w.show().and_then(|()| w.set_focus());
    }
}

fn main() {
    let local = PathBuf::from(std::env::var_os("LOCALAPPDATA").expect("Windows sets LOCALAPPDATA")).join("Mero");
    // The spike never touches the real library: only a folder of its own.
    let data = std::env::var_os("MERO_DATA").map_or_else(|| std::env::temp_dir().join("mero-spike"), PathBuf::from);
    let mero: Shared = Arc::new(Mero {
        yt: InnerTube::new("IN".into()),
        audio: YouTube::new(local.join("tools").join("yt-dlp.exe")),
        lyrics: LyricsClient::default(),
        cache: data.join("cache"),
        now: Mutex::new(Now { status: Status::Idle, song: None, output: None, error: None, eq: EqSettings::default() }),
        turn: AtomicU64::new(0),
    });
    tauri::Builder::default()
        .manage(mero)
        .invoke_handler(tauri::generate_handler![search, lyrics, player, play, toggle, seek, bass])
        .setup(|app| {
            let menu = Menu::with_items(app, &[&MenuItem::with_id(app, "show", "Show Mero", true, None::<&str>)?, &MenuItem::with_id(app, "quit", "Quit", true, None::<&str>)?])?;
            TrayIconBuilder::new()
                .icon(app.default_window_icon().expect("the app has an icon").clone())
                .tooltip("Mero")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, e| if e.id() == "quit" { app.exit(0) } else { show(app) })
                .on_tray_icon_event(|tray, e| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                        show(tray.app_handle());
                    }
                })
                .build(app)?;
            Ok(())
        })
        .on_window_event(|window, e| {
            if let WindowEvent::CloseRequested { api, .. } = e {
                api.prevent_close(); // the music goes on from the tray
                let _ = window.hide();
                if let Some(w) = window.app_handle().get_webview_window("main") {
                    rest(&w, true);
                }
            }
        })
        .run(tauri::generate_context!())
        .expect("Mero could not start");
}
