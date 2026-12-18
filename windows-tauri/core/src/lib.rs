//! Everything Mero for Windows does that is not a window: playback, YouTube Music, the library, sync.
//! No Tauri in here, so all of it can be tested on its own.

pub mod data;
pub mod music;
pub mod playback;
pub mod sync;
pub mod social;
