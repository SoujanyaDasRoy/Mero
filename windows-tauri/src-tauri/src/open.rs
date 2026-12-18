//! What Mero is asked to open from outside: a `mero://` link from the share site. The installer registers the scheme.

use std::sync::Mutex;

use tauri::{AppHandle, Emitter, State};

/// The link Mero was started with, until the window has asked for it.
#[derive(Default)]
pub struct Opened(pub Mutex<Option<String>>);

/// The first thing on a command line that Mero can open. Anything else there is ignored.
pub fn wanted(args: impl IntoIterator<Item = String>) -> Option<String> {
    args.into_iter().skip(1).find(|a| a.starts_with("mero://"))
}

/// A second start of Mero hands its command line to this one, which comes to the front.
pub fn received(app: &AppHandle, args: Vec<String>) {
    crate::window::show(app);
    if let Some(link) = wanted(args) {
        let _ = app.emit("open-link", link);
    }
}

#[tauri::command]
pub fn launch_link(opened: State<Opened>) -> Option<String> {
    opened.0.lock().unwrap().take()
}
