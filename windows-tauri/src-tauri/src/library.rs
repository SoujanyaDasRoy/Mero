//! The library as the window asks for it: what there is, and the changes a person makes to it.

use windows::Networking::Connectivity::{NetworkCostType, NetworkInformation};
use std::{io::Cursor, path::{Path, PathBuf}};

use base64::prelude::*;
use image::{ImageFormat, imageops::FilterType};
use lofty::{file::{AudioFile, TaggedFileExt}, tag::Accessor};
use mero_core::{
    data::{library::{SmartPlaylist, now_ms}, local_songs},
    music::models::Song,
    playback::{eq_design, equalizer::EqSettings, equalizer::BANDS},
};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, State, async_runtime::spawn_blocking};
use tauri_plugin_dialog::DialogExt;

use crate::{Mero, commands::Failure};

type App<'a> = State<'a, Mero>;
type Answer<T> = Result<T, Failure>;

fn disk(e: impl std::fmt::Display) -> Failure {
    Failure(format!("Mero couldn't change its library: {e}"))
}

/// One playlist as the Library page shows it.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Card {
    id: String,
    /// "playlist" or "smart".
    kind: &'static str,
    name: String,
    description: Option<String>,
    count: usize,
    /// Up to four covers of its songs, for a mosaic.
    art: Vec<String>,
    /// A picture chosen for it, ready to show (a small JPEG, written out in full).
    cover: Option<String>,
    group: bool,
    created_at: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Overview {
    liked_ids: Vec<String>,
    kept_ids: Vec<String>,
    playlists: Vec<Card>,
    /// For each song in one of the person's own playlists, which ones: what the add-to-playlist button ticks.
    in_playlists: std::collections::HashMap<String, Vec<String>>,
    /// Songs, Liked, Recent, Most played, Downloads, On this PC.
    counts: [usize; 6],
}

fn art(songs: &[Song]) -> Vec<String> {
    let mut seen = Vec::new();
    for url in songs.iter().filter_map(|s| s.thumbnail_url.clone()) {
        if !seen.contains(&url) {
            seen.push(url);
        }
        if seen.len() == 4 {
            break;
        }
    }
    seen
}

#[tauri::command]
pub fn library(mero: App) -> Answer<Overview> {
    let l = &mero.library;
    let mut playlists = Vec::new();
    let mut in_playlists: std::collections::HashMap<String, Vec<String>> = Default::default();
    for p in l.playlists().map_err(disk)? {
        let songs = l.playlist_songs(&p.id).map_err(disk)?;
        if p.group_code.is_none() {
            for s in &songs {
                in_playlists.entry(s.id.clone()).or_default().push(p.id.clone());
            }
        }
        let cover = p.cover_path.and_then(|c| std::fs::read(c).ok()).map(|jpeg| format!("data:image/jpeg;base64,{}", BASE64_STANDARD.encode(jpeg)));
        playlists.push(Card { art: art(&songs), count: songs.len(), group: p.group_code.is_some(), kind: "playlist", id: p.id, name: p.name, description: p.description, cover, created_at: p.created_at });
    }
    for s in l.smart_playlists().map_err(disk)? {
        let songs = l.smart_songs(&s).map_err(disk)?;
        playlists.push(Card { art: art(&songs), count: songs.len(), group: false, kind: "smart", id: s.id, name: s.name, description: None, cover: None, created_at: s.created_at });
    }
    let liked = l.liked().map_err(disk)?;
    let kept = l.downloaded().map_err(disk)?;
    let counts = [l.all_songs().map_err(disk)?.len(), liked.len(), l.recently_played(500).map_err(disk)?.len(), l.most_played(500).map_err(disk)?.len(), kept.len(), l.local().map_err(disk)?.len()];
    Ok(Overview { liked_ids: liked.into_iter().map(|s| s.id).collect(), kept_ids: kept.into_iter().map(|s| s.id).collect(), playlists, in_playlists, counts })
}

/// Which songs: a playlist, a smart playlist, or one of the Library's own lists.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase", tag = "kind", content = "id")]
pub enum Source {
    All,
    Liked,
    Recent,
    Most,
    Downloads,
    Local,
    Playlist(String),
    Smart(String),
}

#[tauri::command]
pub fn songs(mero: App, source: Source) -> Answer<Vec<Song>> {
    let l = &mero.library;
    match source {
        Source::All => l.all_songs(),
        Source::Liked => l.liked(),
        Source::Recent => l.recently_played(200),
        Source::Most => l.most_played(200),
        Source::Downloads => l.downloaded(),
        Source::Local => l.local(),
        Source::Playlist(id) => l.playlist_songs(&id),
        Source::Smart(id) => return l.smart_playlists().map_err(disk)?.into_iter().find(|s| s.id == id).map_or(Ok(Vec::new()), |s| l.smart_songs(&s).map_err(disk)),
    }
    .map_err(disk)
}

/// Whether it is liked now.
#[tauri::command]
pub fn toggle_like(app: AppHandle, mero: App, song: Song) -> Answer<bool> {
    let liked = mero.library.toggle_liked(&song).map_err(disk)?;
    mero.changed(&app);
    Ok(liked)
}

/// "Not interested": never suggested again, and its artist a little less (spec v2). Taken out of what is still to come in
/// the queue, and skipped when it is playing.
#[tauri::command]
pub fn not_interested(app: AppHandle, mero: App, song: Song) -> Answer<()> {
    mero.library.set_nope(&song.id, Some((&song.artist_key(), mero_core::data::library::now_ms()))).map_err(disk)?;
    // out of what is still to come, and skipped if it is playing
    let q = mero.player.queue();
    let from = q.index.map_or(0, |i| i + 1);
    let later: Vec<usize> = (from..q.songs.len()).filter(|&i| q.songs[i].id == song.id).collect();
    for i in later.into_iter().rev() {
        mero.player.remove(i);
    }
    if mero.player.state().song.is_some_and(|s| s.id == song.id) {
        mero.player.next();
    }
    mero.changed(&app);
    Ok(())
}

/// A new playlist, with these songs in it (none, an album being saved, a queue).
#[tauri::command]
pub fn create_playlist(app: AppHandle, mero: App, name: String, songs: Vec<Song>) -> Answer<String> {
    let name = if name.trim().is_empty() { "New playlist".to_owned() } else { name.trim().chars().take(80).collect() };
    let id = mero.library.create_playlist(&name, &songs).map_err(disk)?;
    mero.changed(&app);
    Ok(id)
}

#[tauri::command]
pub fn rename_playlist(app: AppHandle, mero: App, id: String, name: String) -> Answer<()> {
    if !name.trim().is_empty() {
        mero.library.rename_playlist(&id, &name).map_err(disk)?;
        mero.changed(&app);
    }
    Ok(())
}

#[tauri::command]
pub fn describe_playlist(app: AppHandle, mero: App, id: String, text: String) -> Answer<()> {
    mero.library.describe_playlist(&id, Some(&text)).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

#[tauri::command]
pub fn delete_playlist(app: AppHandle, mero: App, id: String) -> Answer<()> {
    mero.library.delete_playlist(&id).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

/// How many were new to it.
#[tauri::command]
pub fn add_to_playlist(app: AppHandle, mero: App, id: String, songs: Vec<Song>) -> Answer<usize> {
    let mut added = 0;
    for s in &songs {
        added += mero.library.add_to_playlist(&id, s).map_err(disk)? as usize;
    }
    mero.changed(&app);
    Ok(added)
}

#[tauri::command]
pub fn remove_from_playlist(app: AppHandle, mero: App, id: String, song_id: String) -> Answer<()> {
    mero.library.remove_from_playlist(&id, &song_id).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

#[tauri::command]
pub fn order_playlist(app: AppHandle, mero: App, id: String, song_ids: Vec<String>) -> Answer<()> {
    mero.library.order_playlist(&id, &song_ids).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

#[tauri::command]
pub fn create_smart_playlist(app: AppHandle, mero: App, name: String, rule: String, min_play_count: i64, artist_filter: String) -> Answer<String> {
    let id = format!("smart-{:010x}", fastrand_id());
    let row = SmartPlaylist { id: id.clone(), name: name.trim().chars().take(80).collect(), rule, min_play_count, artist_filter: artist_filter.trim().into(), created_at: now_ms() };
    mero.library.put_smart_playlist(&row).map_err(disk)?;
    mero.changed(&app);
    Ok(id)
}

fn fastrand_id() -> u64 {
    std::collections::hash_map::RandomState::new().hash_one(now_ms())
}

use std::hash::BuildHasher;

#[tauri::command]
pub fn delete_smart_playlist(app: AppHandle, mero: App, id: String) -> Answer<()> {
    mero.library.delete_smart_playlist(&id).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

/// Keeps a song for playing offline ("Download").
#[tauri::command]
pub async fn keep(app: AppHandle, mero: App<'_>, song: Song) -> Answer<()> {
    if mero.library.setting("no_metered").as_deref() == Some("on") && !mero.player.has_download(&song.id) && metered() {
        return Err(Failure("You're on a metered connection, so Mero didn't download. You can change that in Settings, Library.".into()));
    }
    mero.library.ensure_song(&song).map_err(disk)?;
    mero.player.keep(&song.id).await.map_err(|_| Failure("Couldn't download this song. Check your connection and try again.".into()))?;
    mero.library.set_downloaded(&song.id, true).map_err(disk)?;
    mero.changed(&app);
    if let Some(folder) = download_folder(&mero) {
        mero.player.export(&song.id, &folder, &file_name(&song)).map_err(|_| Failure("Downloaded, but it couldn't be copied to your download folder.".into()))?;
    }
    Ok(())
}

#[tauri::command]
pub fn let_go(app: AppHandle, mero: App, id: String) -> Answer<()> {
    mero.player.let_go(&id);
    mero.library.set_downloaded(&id, false).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

/// Whether Windows says this connection is paid for by the amount used.
fn metered() -> bool {
    NetworkInformation::GetInternetConnectionProfile()
        .and_then(|p| p.GetConnectionCost())
        .and_then(|c| c.NetworkCostType())
        .is_ok_and(|t| t == NetworkCostType::Fixed || t == NetworkCostType::Variable)
}

fn download_folder(mero: &Mero) -> Option<PathBuf> {
    mero.library.setting("download_folder").filter(|f| !f.is_empty()).map(PathBuf::from)
}

fn file_name(song: &Song) -> String {
    format!("{} - {}", song.artist, song.title)
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Storage {
    cache_bytes: u64,
    download_bytes: u64,
    folder: Option<PathBuf>,
}

#[tauri::command]
pub fn storage(mero: App) -> Storage {
    let (cache_bytes, download_bytes) = mero.player.storage();
    Storage { cache_bytes, download_bytes, folder: download_folder(&mero) }
}

#[tauri::command]
pub fn clear_cache(mero: App) {
    mero.player.clear_cache();
}

/// Lets go of every download, except the song playing now. Copies in the person's own folder are theirs and stay.
#[tauri::command]
pub fn remove_downloads(app: AppHandle, mero: App) -> Answer<usize> {
    let playing = mero.player.state().song.map(|s| s.id);
    let mut removed = 0;
    for song in mero.library.downloaded().map_err(disk)?.into_iter().filter(|s| Some(&s.id) != playing.as_ref()) {
        mero.player.let_go(&song.id);
        mero.library.set_downloaded(&song.id, false).map_err(disk)?;
        removed += 1;
    }
    mero.changed(&app);
    Ok(removed)
}

/// A folder that downloads are also copied into, under readable names; the ones already here are copied at once.
#[tauri::command]
pub async fn choose_download_folder(app: AppHandle, mero: App<'_>) -> Answer<Option<usize>> {
    let dialog = app.dialog().file().set_title("Copy downloads into");
    let Some(folder) = spawn_blocking(move || dialog.blocking_pick_folder()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(None) };
    mero.library.set_setting("download_folder", &folder.to_string_lossy()).map_err(disk)?;
    let copied = mero.library.downloaded().map_err(disk)?.iter().filter(|s| mero.player.export(&s.id, &folder, &file_name(s)).is_ok()).count();
    Ok(Some(copied))
}

#[tauri::command]
pub fn forget_download_folder(mero: App) -> Answer<()> {
    mero.library.set_setting("download_folder", "").map_err(disk)
}

/// A file's own title, artist, album and length, read from its tags; the file name when it has none.
pub(crate) fn song_from_file(path: &Path) -> Option<(String, String, String, u32)> {
    let file = lofty::read_from_path(path).ok()?;
    let tag = file.primary_tag().or_else(|| file.first_tag());
    let text = |f: Option<std::borrow::Cow<str>>| f.map(|t| t.trim().to_owned()).filter(|t| !t.is_empty());
    let title = text(tag.and_then(|t| t.title())).or_else(|| path.file_stem().map(|s| s.to_string_lossy().into_owned()))?;
    Some((title, text(tag.and_then(|t| t.artist())).unwrap_or_default(), text(tag.and_then(|t| t.album())).unwrap_or_default(), file.properties().duration().as_secs() as u32))
}

/// "On this PC": music files, or a whole folder of them, added where they are. Files that cannot be read are passed over.
/// Returns how many were added.
#[tauri::command]
pub async fn import_music(app: AppHandle, mero: App<'_>, folder: bool) -> Answer<usize> {
    let dialog = app.dialog().file().set_title(if folder { "Add a folder of music" } else { "Add music files" });
    let paths: Vec<PathBuf> = if folder {
        spawn_blocking(move || dialog.blocking_pick_folder()).await.ok().flatten().and_then(|f| f.into_path().ok()).map(|f| local_songs::audio_files_in(&f)).unwrap_or_default()
    } else {
        let dialog = dialog.add_filter("Music", &local_songs::EXTENSIONS);
        spawn_blocking(move || dialog.blocking_pick_files()).await.ok().flatten().unwrap_or_default().into_iter().filter_map(|f| f.into_path().ok()).collect()
    };
    let read = spawn_blocking(move || paths.into_iter().filter(|p| local_songs::is_audio_file(p)).filter_map(|p| Some((song_from_file(&p)?, p))).collect::<Vec<_>>());
    let mut added = 0;
    for ((title, artist, album, seconds), path) in read.await.unwrap_or_default() {
        added += mero.library.add_local(&path, &title, &artist, &album, seconds).is_ok() as usize;
    }
    if added > 0 {
        mero.changed(&app);
    }
    Ok(added)
}

#[tauri::command]
pub fn remove_local(app: AppHandle, mero: App, id: String) -> Answer<()> {
    mero.library.remove_local(&id).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

/// Back to the first songs' own pictures.
#[tauri::command]
pub fn clear_cover(app: AppHandle, mero: App, id: String) -> Answer<()> {
    mero.library.set_playlist_cover(&id, None).map_err(disk)?;
    mero.changed(&app);
    Ok(())
}

/// A picture of the person's own for a playlist, made small: a square JPEG under 190 kB, as sync takes it.
#[tauri::command]
pub async fn choose_cover(app: AppHandle, mero: App<'_>, id: String) -> Answer<bool> {
    let dialog = app.dialog().file().set_title("Choose a cover").add_filter("Pictures", &["jpg", "jpeg", "png", "webp"]);
    let Some(file) = spawn_blocking(move || dialog.blocking_pick_file()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(false) };
    let folder = mero.data.join("covers");
    let name = format!("{}-{}.jpg", id.chars().filter(|c| c.is_alphanumeric() || *c == '-').collect::<String>(), now_ms());
    let to = folder.join(&name);
    let made = spawn_blocking(move || -> Result<PathBuf, String> {
        let picture = image::open(&file).map_err(|_| "That picture couldn't be read.".to_owned())?;
        let side = picture.width().min(picture.height());
        let square = picture.crop_imm((picture.width() - side) / 2, (picture.height() - side) / 2, side, side).resize_exact(600, 600, FilterType::Lanczos3).to_rgb8();
        let mut jpeg = Vec::new();
        square.write_to(&mut Cursor::new(&mut jpeg), ImageFormat::Jpeg).map_err(|e| e.to_string())?;
        std::fs::create_dir_all(&folder).and_then(|()| std::fs::write(&to, &jpeg)).map_err(|e| e.to_string())?;
        Ok(to)
    })
    .await
    .map_err(disk)?
    .map_err(Failure)?;
    let old = mero.library.playlist(&id).map_err(disk)?.and_then(|p| p.cover_path);
    mero.library.set_playlist_cover(&id, Some(&made.to_string_lossy())).map_err(disk)?;
    if let Some(old) = old {
        let _ = std::fs::remove_file(old);
    }
    mero.changed(&app);
    Ok(true)
}

/// Ten gains and a preamp from a headphone profile (AutoEq, Equalizer APO), or None when the person did not pick one.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Imported {
    name: String,
    gains: [f32; BANDS],
    preamp: f64,
}

#[tauri::command]
pub async fn import_eq_profile(app: AppHandle) -> Answer<Option<Imported>> {
    let dialog = app.dialog().file().set_title("Import a headphone profile").add_filter("EQ profile", &["txt"]);
    let Some(file) = spawn_blocking(move || dialog.blocking_pick_file()).await.ok().flatten().and_then(|f| f.into_path().ok()) else { return Ok(None) };
    let text = tokio::fs::read_to_string(&file).await.map_err(|_| Failure("That file couldn't be read.".into()))?;
    let profile = eq_design::parse(&text).ok_or_else(|| Failure("That file isn't an EQ profile. Mero reads AutoEq and Equalizer APO files.".into()))?;
    let gains = eq_design::fit(&profile);
    let name = file.file_stem().map(|n| n.to_string_lossy().replace(" ParametricEQ", "").replace(" GraphicEQ", "")).unwrap_or_default();
    Ok(Some(Imported { name, preamp: profile.preamp_db.unwrap_or_else(|| eq_design::auto_preamp_db(&EqSettings::from_gains(gains, 0.).bands)), gains }))
}
