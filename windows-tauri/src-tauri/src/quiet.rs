//! Staying out of the way. While the window is not on show (tray, minimized) or a full-screen app (a game, a film) is in
//! front, the web view's own processes drop to low priority on efficiency cores, the page stops its animations, and the
//! periodic network jobs slow down. The music itself is untouched: it runs in this process, which keeps its priority.

use std::{
    sync::atomic::{AtomicBool, Ordering::Relaxed},
    thread,
    time::Duration,
};

use tauri::{AppHandle, Emitter};
use windows::Win32::{
    Foundation::CloseHandle,
    System::{
        Diagnostics::ToolHelp::{CreateToolhelp32Snapshot, PROCESSENTRY32W, Process32FirstW, Process32NextW, TH32CS_SNAPPROCESS},
        Threading::{
            BELOW_NORMAL_PRIORITY_CLASS, GetCurrentProcessId, NORMAL_PRIORITY_CLASS, OpenProcess, PROCESS_POWER_THROTTLING_CURRENT_VERSION,
            PROCESS_POWER_THROTTLING_EXECUTION_SPEED, PROCESS_POWER_THROTTLING_STATE, PROCESS_SET_INFORMATION, ProcessPowerThrottling, SetPriorityClass,
            SetProcessInformation,
        },
    },
    UI::Shell::{QUNS_BUSY, QUNS_PRESENTATION_MODE, QUNS_RUNNING_D3D_FULL_SCREEN, SHQueryUserNotificationState},
};

static GAME: AtomicBool = AtomicBool::new(false);
static HIDDEN: AtomicBool = AtomicBool::new(false);
static LAST: AtomicBool = AtomicBool::new(false);

/// Something else has the screen: a game, a full-screen film, a presentation.
pub fn gaming() -> bool {
    GAME.load(Relaxed)
}

/// Nobody is looking at the window, or something else has the screen.
pub fn is() -> bool {
    gaming() || HIDDEN.load(Relaxed)
}

/// The window went to the tray or the taskbar, or came back.
pub fn hidden(app: &AppHandle, on: bool) {
    HIDDEN.store(on, Relaxed);
    settle(app);
}

pub fn start(app: AppHandle) {
    thread::Builder::new()
        .name("mero-polite".into())
        .spawn(move || loop {
            // SAFETY: a plain query of the shell's state.
            let busy = unsafe { SHQueryUserNotificationState() }.is_ok_and(|s| s == QUNS_BUSY || s == QUNS_RUNNING_D3D_FULL_SCREEN || s == QUNS_PRESENTATION_MODE);
            GAME.store(busy, Relaxed);
            settle(&app);
            thread::sleep(Duration::from_secs(5));
        })
        .expect("a thread");
}

/// Tells the page and the web view's processes, once per change (and again while quiet, for processes started since).
fn settle(app: &AppHandle) {
    let quiet = is();
    if quiet != LAST.swap(quiet, Relaxed) {
        let _ = app.emit("quiet", quiet);
    } else if !quiet {
        return;
    }
    children(|pid| lower(pid, quiet));
}

/// Everything this process started, and what those started in turn: the web view's browser process has the renderer and graphics
/// processes under it.
fn children(mut each: impl FnMut(u32)) {
    let mut all = Vec::new();
    // SAFETY: a snapshot of the process list, closed before it returns.
    unsafe {
        let Ok(snapshot) = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0) else { return };
        let mut entry = PROCESSENTRY32W { dwSize: size_of::<PROCESSENTRY32W>() as u32, ..Default::default() };
        let mut more = Process32FirstW(snapshot, &mut entry).is_ok();
        while more {
            all.push((entry.th32ProcessID, entry.th32ParentProcessID));
            more = Process32NextW(snapshot, &mut entry).is_ok();
        }
        let _ = CloseHandle(snapshot);
    }
    let mut family = vec![unsafe { GetCurrentProcessId() }];
    let mut at = 0;
    while at < family.len() {
        let parent = family[at];
        for &(pid, up) in &all {
            if up == parent && !family.contains(&pid) {
                family.push(pid);
                each(pid);
            }
        }
        at += 1;
    }
}

fn lower(pid: u32, on: bool) {
    // SAFETY: our own child process, opened only to change how it is scheduled.
    unsafe {
        let Ok(process) = OpenProcess(PROCESS_SET_INFORMATION, false, pid) else { return };
        let _ = SetPriorityClass(process, if on { BELOW_NORMAL_PRIORITY_CLASS } else { NORMAL_PRIORITY_CLASS });
        let state = PROCESS_POWER_THROTTLING_STATE {
            Version: PROCESS_POWER_THROTTLING_CURRENT_VERSION,
            ControlMask: PROCESS_POWER_THROTTLING_EXECUTION_SPEED,
            StateMask: if on { PROCESS_POWER_THROTTLING_EXECUTION_SPEED } else { 0 },
        };
        let _ = SetProcessInformation(process, ProcessPowerThrottling, (&raw const state).cast(), size_of::<PROCESS_POWER_THROTTLING_STATE>() as u32);
        let _ = CloseHandle(process);
    }
}
