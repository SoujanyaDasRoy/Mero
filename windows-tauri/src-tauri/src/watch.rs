//! One thread that looks at Windows twice a second: keeps the PC awake while music plays, pauses an empty room, and
//! steps aside for other apps' sound.

use std::{
    thread,
    time::{Duration, Instant},
};

use mero_core::playback::{
    engine::Status,
    interrupt::{Act, Interruption},
};
use tauri::{AppHandle, Manager};
use windows::{
    Win32::{
        Media::Audio::{
            Endpoints::IAudioMeterInformation, IAudioSessionControl2, IAudioSessionManager2, IMMDeviceEnumerator, MMDeviceEnumerator, eConsole, eRender,
        },
        System::{
            Com::{CLSCTX_ALL, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx},
            Power::{ES_CONTINUOUS, ES_SYSTEM_REQUIRED, SetThreadExecutionState},
            SystemInformation::GetTickCount,
        },
        UI::Input::KeyboardAndMouse::{GetLastInputInfo, LASTINPUTINFO},
    },
    core::Interface,
};

use crate::Mero;

/// "Pause when idle": the phone's hour.
const IDLE: Duration = Duration::from_secs(60 * 60);

const BACKUP_AFTER: Duration = Duration::from_secs(60);
const BACKUP_EVERY: Duration = Duration::from_secs(60 * 60);

pub fn start(app: AppHandle) {
    thread::Builder::new().name("mero-watch".into()).spawn(move || run(app)).expect("a thread");
}

fn run(app: AppHandle) {
    // SAFETY: this thread's own COM apartment, for as long as the thread lives.
    let _ = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED) };
    let (started, mut awake, mut interruption) = (Instant::now(), false, Interruption::default());
    let mut copied: Option<Instant> = None;
    let mut speakers: Option<String> = None;
    loop {
        thread::sleep(Duration::from_millis(500));
        let Some(mero) = app.try_state::<Mero>() else { continue };
        let on = |key: &str| mero.library.setting(key).as_deref() == Some("on");
        // the automatic backup: a minute after starting, then hourly
        if started.elapsed() >= BACKUP_AFTER && copied.is_none_or(|at| at.elapsed() >= BACKUP_EVERY) {
            copied = Some(Instant::now());
            crate::backup::keep_copy(&mero);
        }
        mero.player.recover_output(); // the speakers went away and are back: carry on from the same place
        let status = mero.player.state().status;
        let playing = matches!(status, Status::Playing | Status::Loading);

        // headphones plugged in or pulled out while playing: their own equalizer profile, if they have one
        if playing {
            let now = crate::sound::playing_on(&mero.library);
            if now != speakers {
                speakers = now;
                crate::sound::apply(&mero.library, &mero.player);
            }
        }

        // the screen may still turn off; only sleep is held back, and only while music plays
        if playing != awake {
            awake = playing;
            // SAFETY: sets flags of this thread only; they end with it.
            unsafe { SetThreadExecutionState(if playing { ES_CONTINUOUS | ES_SYSTEM_REQUIRED } else { ES_CONTINUOUS }) };
        }

        // endless play and pausing an empty room contradict each other: endless wins, as on the phone
        let endless = mero.library.setting("infinite").as_deref() != Some("off");
        if on("autopause") && !endless && status == Status::Playing && idle() >= IDLE {
            mero.player.pause();
        }

        if on("resumeafter") {
            let now = started.elapsed().as_millis() as u64;
            match interruption.step(now, other_sound().unwrap_or(false), status == Status::Playing, status == Status::Paused) {
                Act::Pause => mero.player.pause(),
                Act::Resume => mero.player.resume(),
                Act::Nothing => {}
            }
        } else {
            interruption = Interruption::default();
        }
    }
}

/// How long since the keyboard or mouse was last touched.
fn idle() -> Duration {
    let mut last = LASTINPUTINFO { cbSize: size_of::<LASTINPUTINFO>() as u32, dwTime: 0 };
    // SAFETY: `last` is the struct the call fills, with its size set.
    if !unsafe { GetLastInputInfo(&mut last) }.as_bool() {
        return Duration::ZERO;
    }
    // SAFETY: no arguments; the tick count wraps with `dwTime`.
    Duration::from_millis(unsafe { GetTickCount() }.wrapping_sub(last.dwTime) as u64)
}

/// Whether any other program is making sound through the default speakers. System sounds do not count.
fn other_sound() -> windows::core::Result<bool> {
    // SAFETY: plain COM calls on interfaces this function obtains and drops on this thread.
    unsafe {
        let devices: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
        let manager: IAudioSessionManager2 = devices.GetDefaultAudioEndpoint(eRender, eConsole)?.Activate(CLSCTX_ALL, None)?;
        let sessions = manager.GetSessionEnumerator()?;
        for n in 0..sessions.GetCount()? {
            let session: IAudioSessionControl2 = sessions.GetSession(n)?.cast()?;
            // S_OK means it is the system sounds session
            if session.IsSystemSoundsSession().0 == 0 || session.GetProcessId()? == std::process::id() {
                continue;
            }
            if session.cast::<IAudioMeterInformation>()?.GetPeakValue()? > 0.01 {
                return Ok(true);
            }
        }
    }
    Ok(false)
}
