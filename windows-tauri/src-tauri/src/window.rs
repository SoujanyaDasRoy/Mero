//! Showing, hiding and the tray. Closing the window keeps the music going.

use tauri::{
    App, AppHandle, Manager, WebviewWindow, Window, WindowEvent,
    menu::{MenuBuilder, MenuEvent},
    tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent},
};
use std::{sync::atomic::{AtomicBool, Ordering::Relaxed}, thread, time::Duration};

use webview2_com::{Microsoft::Web::WebView2::Win32::{COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW, COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL, ICoreWebView2_19, ICoreWebView2_3}, TrySuspendCompletedHandler};
use windows::core::Interface;

use crate::{Mero, quiet};

fn main_window(app: &AppHandle) -> Option<WebviewWindow> {
    app.get_webview_window("main")
}

static RESTING: AtomicBool = AtomicBool::new(false);
static MINIMIZED: AtomicBool = AtomicBool::new(false);

/// Out of sight for this long, the web engine is suspended outright: no renderer work at all until the window is back.
const SUSPEND_AFTER: Duration = Duration::from_secs(20);

fn suspend(window: &WebviewWindow, on: bool) {
    let _ = window.with_webview(move |w| {
        // SAFETY: Tauri runs this on the thread that owns the web view.
        unsafe {
            let Ok(view) = w.controller().CoreWebView2().and_then(|v| v.cast::<ICoreWebView2_3>()) else { return };
            if on {
                let _ = view.TrySuspend(&TrySuspendCompletedHandler::create(Box::new(|_, _| Ok(()))));
            } else {
                let _ = view.Resume();
            }
        }
    });
}

/// While the window is in the tray or the taskbar the web engine gives back what memory it can, then goes to sleep; the music does not need it.
fn rest(window: &WebviewWindow, resting: bool) {
    RESTING.store(resting, Relaxed);
    quiet::hidden(window.app_handle(), resting);
    if resting {
        let later = window.clone();
        thread::spawn(move || {
            thread::sleep(SUSPEND_AFTER);
            if RESTING.load(Relaxed) {
                suspend(&later, true);
            }
        });
    } else {
        suspend(window, false);
    }
    let level = if resting { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW } else { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL };
    // An older WebView2 may not know how; then it simply stays as it is.
    let _ = window.with_webview(move |w| {
        // SAFETY: Tauri runs this on the thread that owns the web view.
        unsafe {
            let _ = w.controller().SetIsVisible(!resting);
            let _ = w.controller().CoreWebView2().and_then(|v| v.cast::<ICoreWebView2_19>()).and_then(|v| v.SetMemoryUsageTargetLevel(level));
        }
    });
}

pub fn show(app: &AppHandle) {
    if let Some(w) = main_window(app) {
        rest(&w, false);
        let _ = w.show().and_then(|()| w.unminimize()).and_then(|()| w.set_focus());
    }
}

pub fn event(window: &Window, event: &WindowEvent) {
    if let WindowEvent::Resized(_) = event {
        let minimized = window.is_minimized().unwrap_or(false);
        if minimized != MINIMIZED.swap(minimized, Relaxed) {
            if let Some(w) = main_window(window.app_handle()) {
                rest(&w, minimized);
            }
        }
    }
    if let WindowEvent::CloseRequested { api, .. } = event {
        let mero = window.app_handle().state::<Mero>();
        if mero.library.setting("close_to_tray").as_deref() == Some("off") {
            return quit(window.app_handle());
        }
        api.prevent_close();
        let _ = window.hide();
        if let Some(w) = main_window(window.app_handle()) {
            rest(&w, true);
        }
    }
}

pub fn tray(app: &App) -> tauri::Result<()> {
    let menu = MenuBuilder::new(app).text("toggle", "Play or pause").text("next", "Next").text("previous", "Previous").separator().text("show", "Show Mero").text("quit", "Quit").build()?;
    TrayIconBuilder::new()
        .icon(app.default_window_icon().expect("the app has an icon").clone())
        .tooltip("Mero")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(chosen)
        .on_tray_icon_event(clicked)
        .build(app)?;
    Ok(())
}

fn chosen(app: &AppHandle, item: MenuEvent) {
    let player = &app.state::<Mero>().player;
    match item.id().as_ref() {
        "toggle" => player.toggle(),
        "next" => player.next(),
        "previous" => player.previous(),
        "show" => show(app),
        _ => quit(app),
    }
}

/// Really leaving: the play under way and the spot are written down first.
pub fn quit(app: &AppHandle) {
    let mero = app.state::<Mero>();
    if let Some(point) = mero.player.resume_point() {
        let _ = mero.library.set_setting(mero_core::playback::resume::KEY, &point.to_json());
    }
    mero.player.close();
    app.exit(0);
}

fn clicked(tray: &TrayIcon, event: TrayIconEvent) {
    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = event {
        show(tray.app_handle());
    }
}
