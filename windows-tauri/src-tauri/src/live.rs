//! What plays on this Mero ID's other devices: told to the window as it happens, with "Play here" to carry on from the same
//! spot on this PC. And this PC's own song, told to them.

use std::{sync::Mutex, time::Duration};

use mero_core::{
    data::{library::now_ms, local_songs::is_not_youtube},
    music::models::Song,
    playback::engine::Status,
    social::live::{Bell, Device, Said, Told, stay},
};
use tauri::{AppHandle, Emitter, Manager, State, async_runtime};

use crate::{Mero, commands::Failure};

#[derive(Default)]
pub struct Live {
    pub bell: Bell,
    devices: Mutex<Vec<Device>>,
}

/// This PC's song. None for what the others could not play: a file or an episode, a song that failed, last time's waiting queue.
fn said(app: &AppHandle) -> Option<Said> {
    let state = app.state::<Mero>().player.state();
    let song = state.song.clone().filter(|s| !is_not_youtube(&s.id))?;
    let at = now_ms();
    (!matches!(state.status, Status::Idle | Status::Failed)).then(|| Said {
        pos: state.position_at(at) as i64,
        video: song.id,
        title: song.title,
        artist: song.artist,
        thumb: song.thumbnail_url,
        dur: state.duration_ms as i64,
        playing: state.status != Status::Paused,
        speed: state.speed,
        at,
    })
}

fn told(app: &AppHandle, news: Told, devices: &[Device]) {
    let mero = app.state::<Mero>();
    match news {
        Told::Devices => {
            *mero.live.devices.lock().unwrap() = devices.to_vec();
            let _ = app.emit("devices", devices);
        }
        Told::Pause => {
            mero.player.pause();
            // else following the friend would start it again
            async_runtime::spawn(crate::social::stop_following(app.clone()));
        }
        Told::Library => mero.sync.fetch.notify_one(),
    }
}

pub fn start(app: AppHandle) {
    async_runtime::spawn(async move {
        let mero = app.state::<Mero>();
        stay(&mero.social.friends.site, &mero.live.bell, || crate::social::token(&app), || said(&app), |news, devices| told(&app, news, devices)).await;
    });
}

#[tauri::command]
pub fn devices(mero: State<Mero>) -> Vec<Device> {
    mero.live.devices.lock().unwrap().clone()
}

/// Carries on here with what that device plays, from the same spot, and the device goes quiet. Music like it follows.
#[tauri::command]
pub fn play_here(app: AppHandle, mero: State<Mero>, id: i64) -> Result<(), Failure> {
    let d = mero.live.devices.lock().unwrap().iter().find(|d| d.id == id).cloned().ok_or_else(|| Failure("That device isn't playing any more.".into()))?;
    mero.live.bell.take.notify_one();
    let spot = Duration::from_millis(d.position_at(now_ms()).max(0) as u64);
    crate::play_similar(&app, Song { id: d.video, title: d.title, artist: d.artist, album: String::new(), duration_sec: (d.duration_ms / 1000) as u32, thumbnail_url: d.thumbnail_url });
    mero.player.seek(spot);
    Ok(())
}
