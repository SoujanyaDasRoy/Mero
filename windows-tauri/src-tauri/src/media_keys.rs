//! The keyboard's media keys and Windows' media overlay (the one by the volume flyout and on the lock screen).

use std::{sync::mpsc, time::Duration};

use mero_core::playback::engine::{PlayerState, Status};
use souvlaki::{MediaControlEvent, MediaControls, MediaMetadata, MediaPlayback, MediaPosition, PlatformConfig};
use tauri::{AppHandle, Manager, WebviewWindow};

use crate::Mero;

/// Starts them for this window. Each new player state is sent down the returned channel. The controls live on their own thread:
/// Windows ties them to the thread that made them.
pub fn start(app: &AppHandle, window: &WebviewWindow) -> Option<mpsc::Sender<PlayerState>> {
    let hwnd = window.hwnd().ok()?.0 as usize;
    let (tell, told) = mpsc::channel::<PlayerState>();
    let app = app.clone();
    std::thread::Builder::new()
        .name("media keys".into())
        .spawn(move || {
            let config = PlatformConfig { display_name: "Mero", dbus_name: "mero", hwnd: Some(hwnd as *mut _) };
            let Ok(mut controls) = MediaControls::new(config) else { return };
            let keys = app.clone();
            let attached = controls.attach(move |event| {
                let player = &keys.state::<Mero>().player;
                match event {
                    MediaControlEvent::Play => player.resume(),
                    MediaControlEvent::Pause | MediaControlEvent::Stop => player.pause(),
                    MediaControlEvent::Toggle => player.toggle(),
                    MediaControlEvent::Next => player.next(),
                    MediaControlEvent::Previous => player.previous(),
                    MediaControlEvent::SetPosition(MediaPosition(at)) => player.seek(at),
                    _ => {}
                }
            });
            if attached.is_err() {
                return;
            }
            let mut shown: Option<(String, u64)> = None; // the song and length the overlay shows
            for state in told {
                let Some(song) = state.song else {
                    let _ = controls.set_playback(MediaPlayback::Stopped);
                    shown = None;
                    continue;
                };
                if shown.as_ref() != Some(&(song.id.clone(), state.duration_ms)) {
                    let cover = song.thumbnail_url.as_deref().map(|u| mero_core::music::models::artwork(u, 544));
                    let _ = controls.set_metadata(MediaMetadata {
                        title: Some(&song.title),
                        artist: Some(&song.artist),
                        album: Some(song.album.as_str()).filter(|a| !a.is_empty()),
                        cover_url: cover.as_deref(),
                        duration: Some(Duration::from_millis(state.duration_ms)).filter(|d| !d.is_zero()),
                    });
                    shown = Some((song.id, state.duration_ms));
                }
                let progress = Some(MediaPosition(Duration::from_millis(state.position_ms)));
                let _ = controls.set_playback(match state.status {
                    Status::Playing | Status::Loading => MediaPlayback::Playing { progress },
                    _ => MediaPlayback::Paused { progress },
                });
            }
        })
        .ok()?;
    Some(tell)
}
