//! The equalizer and the other things done to the sound: which profile the speakers in use get, and keeping it.

use mero_core::{
    music::fetch::{Want, YouTube},
    data::library::Library,
    playback::{
        engine::Engine,
        eq_design,
        equalizer::{self, Bands, EqSettings},
        output::{self, Sound},
    },
};
use serde::Serialize;
use tauri::State;

use crate::{Mero, commands::Failure};

type Answer<T> = Result<T, Failure>;

/// The speakers Mero is playing through, by name.
pub fn playing_on(library: &Library) -> Option<String> {
    output::current(library.setting("output_device").filter(|n| !n.is_empty()).as_deref())
}

/// Gives the player everything that was last chosen, for the speakers it is on.
pub fn apply(library: &Library, player: &Engine<YouTube>) {
    let get = |k: &str| library.setting(k);
    player.set_eq(if get("eq_on").as_deref() == Some("off") { EqSettings::default() } else { equalizer::saved(get, playing_on(library).as_deref()) });
    let crossfeed = library.pref("crossfeed").ok().flatten().and_then(|p| p["v"].as_f64()).unwrap_or(0.) as f32;
    let want = |codec: &str| Want::from_words(get(codec).as_deref(), get("quality").as_deref());
    player.set_formats(want("stream_codec"), want("download_codec"));
    player.set_sound(Sound { crossfeed, even_volume: get("norm").as_deref() == Some("on"), skip_silence: get("silence").as_deref() == Some("on") });
}

#[derive(Serialize)]
pub struct Profile {
    /// Whose profile this is: None is the one shared by every output.
    device: Option<String>,
    own: bool,
    bands: Bands,
    preamp: f32,
    preset: String,
}

/// `device` is the one being tuned; None is Auto, which shows whatever is in use now.
#[tauri::command]
pub fn eq_profile(mero: State<Mero>, device: Option<String>) -> Profile {
    let get = |k: &str| mero.library.setting(k);
    let playing = playing_on(&mero.library);
    let target = equalizer::target(get, device.as_deref(), playing.as_deref()).map(str::to_owned);
    let own = target.as_deref().is_some_and(|d| get(&equalizer::key("eq_bands", Some(d))).is_some_and(|b| !b.is_empty()));
    let eq = equalizer::saved(get, target.as_deref());
    let preset = get(&equalizer::key("eq_preset", target.as_deref().filter(|_| own))).unwrap_or_else(|| "Flat".into());
    Profile { device: target, own, bands: eq.bands, preamp: eq.preamp_db, preset }
}

#[tauri::command]
pub fn set_eq(mero: State<Mero>, bands: Bands, preamp: f32, preset: String, device: Option<String>) -> Answer<()> {
    let playing = playing_on(&mero.library);
    let target = equalizer::target(|k| mero.library.setting(k), device.as_deref(), playing.as_deref());
    // through the phone's text form, which brings every number within range
    let bands = equalizer::encode(&bands);
    for (name, value) in [("eq_bands", bands.as_str()), ("eq_preamp", &preamp.clamp(-12., 12.).to_string()), ("eq_preset", &preset)] {
        mero.library.set_setting(&equalizer::key(name, target), value).map_err(|e| Failure(e.to_string()))?;
    }
    apply(&mero.library, &mero.player);
    Ok(())
}

/// Drops a device's own profile, so it uses the shared one again.
#[tauri::command]
pub fn forget_eq_profile(mero: State<Mero>, device: String) -> Answer<()> {
    for name in ["eq_bands", "eq_preamp", "eq_preset"] {
        mero.library.put_pref(&equalizer::key(name, Some(&device)), None).map_err(|e| Failure(e.to_string()))?;
    }
    apply(&mero.library, &mero.player);
    Ok(())
}

/// The preamp that keeps a curve from clipping without making it quieter than it needs to be.
#[tauri::command]
pub fn auto_preamp(bands: Bands) -> f64 {
    eq_design::auto_preamp_db(&bands)
}

#[tauri::command]
pub fn eq_spectrum(mero: State<Mero>) -> Vec<f32> {
    mero.player.spectrum()
}

/// The sound settings stored as numbers or words through `set_setting`; a change to one is heard at once.
pub fn is_sound_setting(key: &str) -> bool {
    matches!(key, "eq_on" | "norm" | "silence" | "crossfeed" | "stream_codec" | "download_codec" | "quality")
}

