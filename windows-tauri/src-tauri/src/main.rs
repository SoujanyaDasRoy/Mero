//! The window, the tray and the wiring. Everything Mero knows how to do is in `mero-core`.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod commands;
mod window;

use std::{path::PathBuf, sync::Mutex};

use mero_core::{
    music::{audio_cache::AudioCache, fetch::YouTube, innertube::InnerTube, lyrics::LyricsClient},
    playback::engine::{Change, Engine},
};
use tauri::{AppHandle, Emitter, Manager, async_runtime};

/// The app's few long-lived parts, built once at start.
struct Mero {
    player: Engine<YouTube>,
    yt: InnerTube,
    lyrics: LyricsClient,
    /// The last song the queue was extended for, so it happens once for each.
    extended_for: Mutex<Option<String>>,
}

/// Where Mero keeps things. Until the library has moved over, only a folder of its own: never the real one.
fn data_folder() -> PathBuf {
    std::env::var_os("MERO_DATA").map_or_else(|| std::env::temp_dir().join("mero-dev"), PathBuf::from)
}

/// The country Windows is set to, such as IN: YouTube Music's charts and Home depend on it.
fn region() -> String {
    let mut name = [0u16; 16];
    // SAFETY: Windows writes at most the length it is given, terminator included.
    let length = unsafe { windows::Win32::Globalization::GetUserDefaultGeoName(&mut name) };
    let name = String::from_utf16_lossy(&name[..(length.max(1) - 1) as usize]);
    if name.len() == 2 { name } else { "US".into() }
}

/// Infinite playback: when the last song of the queue starts, queue more like it, so the music does not just stop.
/// ponytail: YouTube's own order until the recommender moves over with the library.
fn extend_queue(app: &AppHandle) {
    let mero = app.state::<Mero>();
    let Some(song) = mero.player.state().song else { return };
    if !mero.player.is_running_out() || mero.extended_for.lock().unwrap().replace(song.id.clone()).as_ref() == Some(&song.id) {
        return;
    }
    let app = app.clone();
    async_runtime::spawn(async move {
        let mero = app.state::<Mero>();
        match mero.yt.radio(&song.id, None).await {
            Ok(more) if mero.player.state().song.as_ref() == Some(&song) => {
                let known = mero.player.queue().songs;
                mero.player.add(more.songs.into_iter().filter(|s| !known.iter().any(|k| k.id == s.id)).take(20).collect());
            }
            Ok(_) => {}
            Err(_) => *mero.extended_for.lock().unwrap() = None, // tried again at the next change
        }
    });
}

fn main() {
    tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![
            commands::player,
            commands::queue,
            commands::play,
            commands::play_next,
            commands::add_to_queue,
            commands::jump_to,
            commands::remove_from_queue,
            commands::move_in_queue,
            commands::toggle,
            commands::next,
            commands::previous,
            commands::retry,
            commands::seek,
            commands::set_volume,
            commands::set_shuffle,
            commands::set_repeat,
            commands::search,
            commands::suggest,
            commands::radio,
            commands::lyrics,
            commands::search_lyrics,
        ])
        .setup(|app| {
            let (data, handle) = (data_folder(), app.handle().clone());
            let cache = AudioCache::new(YouTube::new(data.join("tools").join("yt-dlp.exe")), data.join("cache"), data.join("downloads"), 1 << 30);
            let player = Engine::new(cache, async_runtime::handle().inner().clone(), move |change| {
                let Some(mero) = handle.try_state::<Mero>() else { return };
                let _ = match change {
                    Change::Player => handle.emit("player", mero.player.state()),
                    Change::Queue => handle.emit("queue", mero.player.queue()),
                };
                if change == Change::Player {
                    extend_queue(&handle);
                }
            });
            app.manage(Mero { player, yt: InnerTube::new(region()), lyrics: LyricsClient::default(), extended_for: Mutex::new(None) });
            window::tray(app)?;
            Ok(())
        })
        .on_window_event(window::event)
        .run(tauri::generate_context!())
        .expect("Mero could not start");
}
