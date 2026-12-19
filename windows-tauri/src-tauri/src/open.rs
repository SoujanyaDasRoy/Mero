//! What Mero is asked to open from outside: a `mero://` link from the share site, or a file from Explorer. The installer
//! registers both.

use std::sync::Mutex;

use mero_core::data::local_songs::to_open;
use tauri::{AppHandle, Emitter, State};

/// The link or file Mero was started with, until the window has asked for it.
#[derive(Default)]
pub struct Opened(pub Mutex<Option<String>>);

/// A second start of Mero hands its command line to this one, which comes to the front.
pub fn received(app: &AppHandle, args: Vec<String>) {
    crate::window::show(app);
    // ponytail: several files opened at once arrive one start each, and the last wins; queue them if anyone asks
    if let Some(link) = to_open(args) {
        let _ = app.emit("open-link", link);
    }
}

#[tauri::command]
pub fn launch_link(opened: State<Opened>) -> Option<String> {
    opened.0.lock().unwrap().take()
}
