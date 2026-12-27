//! The window, the tray and the wiring. Everything Mero knows how to do is in `mero-core`.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod commands;
mod home;
mod library;
mod live;
mod media_keys;
mod open;
mod podcasts;
mod quiet;
mod share;
mod social;
mod sync;
mod backup;
mod spotify;
mod update;
mod sound;
mod watch;
mod window;

use std::{path::PathBuf, sync::{Arc, Mutex}, time::Duration};

use mero_core::{
    data::library::Library,
    music::{audio_cache::AudioCache, fetch::YouTube, innertube::InnerTube, lyrics::LyricsClient, models::Song, radio::Radio, recommender::taste_from},
    playback::{engine::{Change, Engine}, recorder::Origin, resume::{self, Resume}},
};
use tauri::{AppHandle, Emitter, Manager, async_runtime};

/// The app's few long-lived parts, built once at start.
pub struct Mero {
    pub player: Engine<YouTube>,
    pub library: Arc<Library>,
    pub yt: InnerTube,
    pub radio: Radio,
    pub podcasts: mero_core::music::podcast::Podcasts,
    pub lyrics: LyricsClient,
    pub data: PathBuf,
    pub sync: sync::Sync,
    pub social: social::Social,
    pub live: live::Live,
    /// Tells the media keys' overlay what is playing.
    media: Mutex<Option<std::sync::mpsc::Sender<mero_core::playback::engine::PlayerState>>>,
    /// The last song the queue was extended for, so it happens once for each.
    extended_for: Mutex<Option<String>>,
}

impl Mero {
    /// Something in the library changed: every screen showing it reads it again.
    pub fn changed(&self, app: &AppHandle) {
        let _ = app.emit("library", ());
        self.sync.changed.notify_one();
    }
}

/// Where Mero keeps things. MERO_DATA points a development build somewhere else, so it never touches the real library.
fn data_folder() -> PathBuf {
    std::env::var_os("MERO_DATA").map_or_else(|| PathBuf::from(std::env::var_os("LOCALAPPDATA").expect("Windows sets LOCALAPPDATA")).join("Mero"), PathBuf::from)
}

/// Where this device keeps its Mero ID: where the C# app kept it, so a signed-in PC stays signed in.
fn mero_id_file(data: &std::path::Path) -> PathBuf {
    match std::env::var_os("MERO_DATA") {
        Some(_) => data.join("mero-id.json"),
        None => PathBuf::from(std::env::var_os("APPDATA").expect("Windows sets APPDATA")).join("Mero").join("mero-id.json"),
    }
}

/// The country Windows is set to, such as IN: YouTube Music's charts and Home depend on it.
fn region() -> String {
    let mut name = [0u16; 16];
    // SAFETY: Windows writes at most the length it is given, terminator included.
    let length = unsafe { windows::Win32::Globalization::GetUserDefaultGeoName(&mut name) };
    let name = String::from_utf16_lossy(&name[..(length.max(1) - 1) as usize]);
    if name.len() == 2 { name } else { "US".into() }
}

/// Infinite playback: when the last song of the queue starts, queue more like it, ranked for this listener, so the music does not
/// just stop. A friend's queue is theirs to choose, so not while listening along.
fn extend_queue(app: &AppHandle) {
    let mero = app.state::<Mero>();
    let Some(song) = mero.player.state().song else { return };
    if mero.library.setting("infinite").as_deref() == Some("off") {
        return;
    }
    // listening along, the friend's player chooses what comes next
    if mero.social.following.load(std::sync::atomic::Ordering::Relaxed) {
        return;
    }
    if !mero.player.is_running_out() || mero_core::data::local_songs::is_not_youtube(&song.id) || mero.extended_for.lock().unwrap().replace(song.id.clone()).as_ref() == Some(&song.id) {
        return;
    }
    fill_after(app, song);
}

/// One song, then music like it ranked for this listener: for a song picked on its own (a search result, a link, a friend's
/// song), where the rest of the list is only other songs with the same name. The phone's playWithSimilar.
pub fn play_similar(app: &AppHandle, song: Song) {
    let mero = app.state::<Mero>();
    // said before it plays, so extend_queue does not ask for the same songs again
    *mero.extended_for.lock().unwrap() = Some(song.id.clone());
    mero.player.play(std::slice::from_ref(&song), 0, Origin::Chosen);
    if !mero_core::data::local_songs::is_not_youtube(&song.id) {
        fill_after(app, song);
    }
}

/// Adds the song's radio, ranked for this listener, to the end of the queue, if that song is still the one playing by then.
fn fill_after(app: &AppHandle, song: Song) {
    let app = app.clone();
    async_runtime::spawn(async move {
        let mero = app.state::<Mero>();
        let taste = taste_from(&mero.library, 7., 6);
        match mero.radio.after(&mero.yt, &song.id, &taste, None).await {
            Ok(more) if mero.player.state().song.as_ref().is_some_and(|s| s.id == song.id) => {
                let known = mero.player.queue().songs;
                mero.player.add(more.into_iter().filter(|s| !known.iter().any(|k| k.id == s.id)).collect(), Origin::AutoQueue);
            }
            Ok(_) => {}
            Err(_) => *mero.extended_for.lock().unwrap() = None, // tried again at the next change
        }
    });
}

/// Keeps the queue and the spot every few seconds, so the next start picks up here even after a crash.
fn keep_resume_point(app: AppHandle) {
    async_runtime::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(5)).await;
            let mero = app.state::<Mero>();
            if let Some(point) = mero.player.resume_point() {
                let _ = mero.library.set_setting(resume::KEY, &point.to_json());
            }
        }
    });
}

fn main() {
    let mut app = tauri::Builder::default();
    // One Mero at a time, so a link opens in the one already playing. A test copy stays on its own.
    if std::env::var_os("MERO_DATA").is_none() || std::env::var_os("MERO_SINGLE").is_some() {
        app = app.plugin(tauri_plugin_single_instance::init(|app, args, _| open::received(app, args)));
    }
    app.plugin(tauri_plugin_deep_link::init())
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .manage(update::Waiting::default())
        .manage(open::Opened(Mutex::new(mero_core::data::local_songs::to_open(std::env::args()))))
        .invoke_handler(tauri::generate_handler![
            update::pending_update,
            update::check_update,
            update::install_update,
            commands::player,
            commands::queue,
            commands::play,
            commands::play_similar,
            commands::play_next,
            commands::add_to_queue,
            commands::jump_to,
            commands::set_sleep,
            commands::clear_upcoming,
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
            sound::set_eq,
            commands::set_speed,
            commands::output_devices,
            commands::set_output_device,
            sound::auto_preamp,
            sound::eq_profile,
            sound::forget_eq_profile,
            sound::eq_spectrum,
            commands::search,
            commands::search_page,
            commands::suggest,
            commands::radio,
            commands::artist,
            commands::album,
            commands::playlist,
            commands::open_link,
            commands::lyrics,
            commands::search_lyrics,
            commands::settings,
            commands::set_setting,
            library::library,
            library::songs,
            library::toggle_like,
            library::not_interested,
            library::create_playlist,
            library::rename_playlist,
            library::describe_playlist,
            library::delete_playlist,
            library::add_to_playlist,
            library::remove_from_playlist,
            library::order_playlist,
            library::create_smart_playlist,
            library::delete_smart_playlist,
            library::keep,
            backup::save_backup,
            spotify::spotify_import,
            backup::restore_backup,
            backup::backup_folder,
            backup::choose_backup_folder,
            backup::forget_backup_folder,
            library::storage,
            library::clear_cache,
            library::remove_downloads,
            library::choose_download_folder,
            library::forget_download_folder,
            library::let_go,
            library::import_music,
            library::remove_local,
            library::choose_cover,
            library::clear_cover,
            library::import_eq_profile,
            home::taste,
            podcasts::podcast_search,
            podcasts::podcast_episodes,
            home::more_like,
            home::top_picks,
            home::youtube_home,
            home::play_your_mix,
            home::play_artist_mix,
            home::play_mood,
            home::daily_mixes,
            home::play_daily_mix,
            sync::id_status,
            sync::id_sync_now,
            sync::id_turn_on,
            sync::id_turn_off,
            sync::id_set_credentials,
            sync::id_reset_password,
            sync::id_log_in,
            sync::id_log_in_code,
            sync::id_phone_login,
            sync::id_phone_login_cancel,
            sync::id_devices,
            sync::id_log_out_device,
            sync::id_log_out_others,
            sync::id_recovery_code,
            live::devices,
            live::play_here,
            social::friends,
            social::friend_ask,
            social::friend_accept,
            social::friend_remove,
            social::friend_profile,
            social::listen_ask,
            social::listen_allow,
            social::listen_end,
            social::group_make,
            social::group_preview,
            open::launch_link,
            share::open_file,
            share::shared_preview,
            share::shared_import,
            share::share_link,
            share::save_playlist_file,
            share::open_playlist_file,
            social::group_join,
            social::group_leave,
            social::group_sync,
            social::group_link,
        ])
        .setup(|app| {
            let (data, handle) = (data_folder(), app.handle().clone());
            let library = Arc::new(Library::open(&data.join("library.db"))?);
            let cache = AudioCache::new(YouTube::new(data.join("tools").join("yt-dlp.exe")), data.join("cache"), data.join("downloads"), 1 << 30);
            let player = Engine::new(cache, library.clone(), async_runtime::handle().inner().clone(), move |change| {
                let Some(mero) = handle.try_state::<Mero>() else { return };
                let _ = match change {
                    Change::Player => {
                        let state = mero.player.state();
                        if let Some(media) = &*mero.media.lock().unwrap() {
                            let _ = media.send(state.clone());
                        }
                        handle.emit("player", state)
                    }
                    Change::Queue => handle.emit("queue", mero.player.queue()),
                };
                if change == Change::Player {
                    mero.live.bell.player.notify_one();
                    extend_queue(&handle);
                }
            });
            sound::apply(&library, &player);
            if let Some(speed) = library.pref("speed").ok().flatten().and_then(|p| p["v"].as_f64()) {
                player.set_speed(speed as f32);
            }
            player.set_device(library.setting("output_device").filter(|n| !n.is_empty()));
            if let Some(last) = library.setting(resume::KEY).as_deref().and_then(Resume::from_json) {
                player.restore(last); // paused where it was, until play is pressed
            }
            let state = mero_core::sync::state::LibraryState { library: library.clone(), covers: data.join("covers") };
            let sync = sync::Sync::new(mero_id_file(&data), state);
            let social = social::Social::new(sync.id.api.site.clone(), library.clone());
            app.manage(Mero { player, library, sync, social, live: Default::default(), yt: InnerTube::new(region()), radio: Radio::default(), podcasts: Default::default(), lyrics: LyricsClient::default(), data, media: Mutex::new(None), extended_for: Mutex::new(None) });
            if let Some(window) = app.get_webview_window("main") {
                *app.state::<Mero>().media.lock().unwrap() = media_keys::start(app.handle(), &window);
            }
            keep_resume_point(app.handle().clone());
            sync::start(app.handle().clone());
            update::start(app.handle().clone());
            social::start(app.handle().clone());
            live::start(app.handle().clone());
            watch::start(app.handle().clone());
            window::tray(app)?;
            quiet::start(app.handle().clone());
            Ok(())
        })
        .on_window_event(window::event)
        .run(tauri::generate_context!())
        .expect("Mero could not start");
}
