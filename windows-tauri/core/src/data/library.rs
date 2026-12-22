//! Everything the person has made: likes, playlists, plays, settings. Plain SQL in one SQLite file, which is the same file, with the
//! same tables, that the C# app made.

use std::{path::Path, sync::{Mutex, MutexGuard}, time::{SystemTime, UNIX_EPOCH}};

use rusqlite::{Connection, OptionalExtension, Params, Result, Row, params};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use super::local_songs;
use crate::music::models::Song;

pub fn now_ms() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as i64
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Playlist {
    pub id: String,
    pub name: String,
    pub description: Option<String>,
    pub created_at: i64,
    pub cover_path: Option<String>,
    pub group_code: Option<String>,
    pub group_seq: i64,
}

/// A playlist that fills itself. `rule` is one of: most, recent, liked, downloads, custom.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SmartPlaylist {
    pub id: String,
    pub name: String,
    pub rule: String,
    pub min_play_count: i64,
    pub artist_filter: String,
    pub created_at: i64,
}

/// One time a song was played, on this device (`device` is None) or another of the person's.
#[derive(Debug, Clone, PartialEq)]
pub struct Play {
    pub track_id: String,
    pub artist_key: String,
    pub started_at_ms: i64,
    pub listened_ms: i64,
    pub duration_ms: i64,
    pub origin: String,
    pub restarted: bool,
    pub device: Option<String>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct OutboxStep {
    pub op_id: String,
    pub kind: String,
    pub value: Option<String>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct SyncRow {
    pub slot: String,
    pub kind: String,
    pub key: String,
    pub hash: String,
}

pub struct PlaylistEntry {
    pub playlist_id: String,
    pub position: i64,
    pub song: Song,
}

/// Each step only adds, so an update never loses what was there. `user_version` says how many have run.
/// It stays at 3 until the C# app is gone, so either app can open the library.
const MIGRATIONS: [&str; 3] = [
    "CREATE TABLE songs (
        id TEXT PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL,
        duration_sec INTEGER NOT NULL, thumbnail_url TEXT, liked_at INTEGER, downloaded_at INTEGER);
    CREATE TABLE playlists (
        id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT, created_at INTEGER NOT NULL,
        cover_path TEXT, group_code TEXT, group_seq INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE playlist_songs (
        playlist_id TEXT NOT NULL, song_id TEXT NOT NULL, position INTEGER NOT NULL,
        PRIMARY KEY (playlist_id, song_id));
    CREATE TABLE smart_playlists (
        id TEXT PRIMARY KEY, name TEXT NOT NULL, rule TEXT NOT NULL, min_play_count INTEGER NOT NULL,
        artist_filter TEXT NOT NULL, created_at INTEGER NOT NULL);
    CREATE TABLE play_events (
        id INTEGER PRIMARY KEY AUTOINCREMENT, track_id TEXT NOT NULL, artist_key TEXT NOT NULL,
        started_at_ms INTEGER NOT NULL, listened_ms INTEGER NOT NULL, duration_ms INTEGER NOT NULL,
        origin TEXT NOT NULL, restarted INTEGER NOT NULL, finalized INTEGER NOT NULL, device TEXT);
    CREATE INDEX play_events_started ON play_events (started_at_ms);
    CREATE TABLE sync_state (slot TEXT PRIMARY KEY, kind TEXT NOT NULL, key TEXT NOT NULL, hash TEXT NOT NULL);
    CREATE TABLE settings (key TEXT PRIMARY KEY, json TEXT NOT NULL);",
    // edits to group playlists wait here until the share site accepts them
    "CREATE TABLE group_outbox (
        seq INTEGER PRIMARY KEY AUTOINCREMENT, op_id TEXT NOT NULL UNIQUE, playlist_id TEXT NOT NULL,
        kind TEXT NOT NULL, value TEXT, created_at INTEGER NOT NULL);",
    // songs played from a file on this computer ("On this PC")
    "ALTER TABLE songs ADD COLUMN source_path TEXT;",
];

const SONG: &str = "s.id, s.title, s.artist, s.album, s.duration_sec, s.thumbnail_url";
const PLAYLIST: &str = "id, name, description, created_at, cover_path, group_code, group_seq";
const PLAY: &str = "track_id, artist_key, started_at_ms, listened_ms, duration_ms, origin, restarted, device";
pub const UNAVAILABLE: &str = "Unavailable song";
/// The settings key holding songs marked "not interested".
const NOPE: &str = "nope";

fn song(r: &Row) -> Result<Song> {
    Ok(Song { id: r.get(0)?, title: r.get(1)?, artist: r.get(2)?, album: r.get(3)?, duration_sec: r.get(4)?, thumbnail_url: r.get(5)? })
}

fn playlist(r: &Row) -> Result<Playlist> {
    Ok(Playlist { id: r.get(0)?, name: r.get(1)?, description: r.get(2)?, created_at: r.get(3)?, cover_path: r.get(4)?, group_code: r.get(5)?, group_seq: r.get(6)? })
}

fn play(r: &Row) -> Result<Play> {
    Ok(Play { track_id: r.get(0)?, artist_key: r.get(1)?, started_at_ms: r.get(2)?, listened_ms: r.get(3)?, duration_ms: r.get(4)?, origin: r.get(5)?, restarted: r.get(6)?, device: r.get(7)? })
}

fn list<T>(c: &Connection, sql: &str, params: impl Params, read: fn(&Row) -> Result<T>) -> Result<Vec<T>> {
    c.prepare_cached(sql)?.query_map(params, read)?.collect()
}

fn ensure_song(c: &Connection, s: &Song) -> Result<usize> {
    c.execute(
        "INSERT OR IGNORE INTO songs (id, title, artist, album, duration_sec, thumbnail_url) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
        params![s.id, s.title, s.artist, s.album, s.duration_sec, s.thumbnail_url],
    )
}

fn save_song(c: &Connection, s: &Song) -> Result<usize> {
    c.execute(
        "INSERT INTO songs (id, title, artist, album, duration_sec, thumbnail_url) VALUES (?1, ?2, ?3, ?4, ?5, ?6)
         ON CONFLICT(id) DO UPDATE SET title = ?2, artist = ?3, album = ?4, duration_sec = ?5, thumbnail_url = ?6",
        params![s.id, s.title, s.artist, s.album, s.duration_sec, s.thumbnail_url],
    )
}

/// What the person did to a group playlist also goes to the group, when the site can next be reached.
fn queue_if_group(c: &Connection, playlist_id: &str, kind: &str, value: Option<&str>) -> Result<usize> {
    c.execute(
        "INSERT INTO group_outbox (op_id, playlist_id, kind, value, created_at) SELECT ?1, id, ?3, ?4, ?5 FROM playlists WHERE id = ?2 AND group_code IS NOT NULL",
        params![uuid(), playlist_id, kind, value, now_ms()],
    )
}

fn uuid() -> String {
    let h = format!("{:032x}", fastrand::u128(..));
    format!("{}-{}-4{}-a{}-{}", &h[..8], &h[8..12], &h[13..16], &h[17..20], &h[20..])
}

fn base36(mut n: i64) -> String {
    let mut digits = Vec::new();
    loop {
        digits.push(b"0123456789abcdefghijklmnopqrstuvwxyz"[(n % 36) as usize] as char);
        n /= 36;
        if n == 0 {
            return digits.iter().rev().collect();
        }
    }
}

pub struct Library(Mutex<Connection>);

impl Library {
    pub fn open(path: &Path) -> Result<Self> {
        if let Some(folder) = path.parent() {
            let _ = std::fs::create_dir_all(folder);
        }
        Self::with(Connection::open(path)?)
    }

    pub fn in_memory() -> Result<Self> {
        Self::with(Connection::open_in_memory()?)
    }

    fn with(mut c: Connection) -> Result<Self> {
        let done: i64 = c.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        for (n, step) in (1i64..).zip(MIGRATIONS).skip(done as usize) {
            let tx = c.transaction()?;
            tx.execute_batch(step)?;
            tx.pragma_update(None, "user_version", n)?;
            tx.commit()?;
        }
        Ok(Self(Mutex::new(c)))
    }

    pub(super) fn db(&self) -> MutexGuard<'_, Connection> {
        self.0.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// All or nothing.
    fn tx<T>(&self, work: impl FnOnce(&Connection) -> Result<T>) -> Result<T> {
        let mut c = self.db();
        let tx = c.transaction()?;
        let out = work(&tx)?;
        tx.commit()?;
        Ok(out)
    }

    fn songs(&self, rest: &str, params: impl Params) -> Result<Vec<Song>> {
        list(&self.db(), &format!("SELECT {SONG} FROM songs s {rest}"), params, song)
    }

    // --- songs and likes ---

    /// Adds songs, or refreshes their text; likes and downloads already on them stay.
    pub fn save_songs(&self, songs: &[Song]) -> Result<()> {
        self.tx(|c| songs.iter().try_for_each(|s| save_song(c, s).map(drop)))
    }

    /// Stores the song only if this library has never seen it.
    pub fn ensure_song(&self, s: &Song) -> Result<()> {
        ensure_song(&self.db(), s).map(drop)
    }

    /// Fills in a song that was only a placeholder; one already known is left as it is.
    pub fn fill_placeholder(&self, s: &Song) -> Result<()> {
        if self.needs_details(&s.id)? { save_song(&self.db(), s).map(drop) } else { Ok(()) }
    }

    pub fn needs_details(&self, id: &str) -> Result<bool> {
        Ok(self.song(id)?.is_none_or(|s| s.title == UNAVAILABLE))
    }

    pub fn song(&self, id: &str) -> Result<Option<Song>> {
        Ok(self.songs("WHERE id = ?1", [id])?.pop())
    }

    pub fn is_liked(&self, id: &str) -> Result<bool> {
        self.db().query_row("SELECT EXISTS (SELECT 1 FROM songs WHERE id = ?1 AND liked_at IS NOT NULL)", [id], |r| r.get(0))
    }

    /// Whether it is liked now.
    pub fn toggle_liked(&self, s: &Song) -> Result<bool> {
        self.ensure_song(s)?;
        let liked = !self.is_liked(&s.id)?;
        self.set_liked(&s.id, liked.then(now_ms))?;
        Ok(liked)
    }

    pub fn set_liked(&self, id: &str, at: Option<i64>) -> Result<()> {
        self.db().execute("UPDATE songs SET liked_at = ?2 WHERE id = ?1", params![id, at]).map(drop)
    }

    pub fn set_downloaded(&self, id: &str, on: bool) -> Result<()> {
        self.db().execute("UPDATE songs SET downloaded_at = ?2 WHERE id = ?1", params![id, on.then(now_ms)]).map(drop)
    }

    pub fn liked(&self) -> Result<Vec<Song>> {
        self.songs("WHERE liked_at IS NOT NULL ORDER BY liked_at DESC", [])
    }

    pub fn liked_at(&self) -> Result<Vec<(Song, i64)>> {
        list(&self.db(), &format!("SELECT {SONG}, liked_at FROM songs s WHERE liked_at IS NOT NULL"), [], |r| Ok((song(r)?, r.get(6)?)))
    }

    pub fn all_songs(&self) -> Result<Vec<Song>> {
        self.songs("ORDER BY title COLLATE NOCASE", [])
    }

    pub fn downloaded(&self) -> Result<Vec<Song>> {
        self.songs("WHERE downloaded_at IS NOT NULL ORDER BY downloaded_at DESC", [])
    }

    // --- On this PC ---

    /// Adds (or refreshes) a file on this computer as a song.
    pub fn add_local(&self, path: &Path, title: &str, artist: &str, album: &str, duration_sec: u32) -> Result<Song> {
        let path = local_songs::full(path);
        let s = Song { id: local_songs::id_for(&path), title: title.into(), artist: artist.into(), album: album.into(), duration_sec, thumbnail_url: None };
        self.tx(|c| {
            save_song(c, &s)?;
            c.execute("UPDATE songs SET source_path = ?2 WHERE id = ?1", params![s.id, path.to_string_lossy()])
        })?;
        Ok(s)
    }

    pub fn source_path(&self, id: &str) -> Result<Option<String>> {
        Ok(self.db().query_row("SELECT source_path FROM songs WHERE id = ?1", [id], |r| r.get(0)).optional()?.flatten())
    }

    pub fn local(&self) -> Result<Vec<Song>> {
        self.songs("WHERE source_path IS NOT NULL ORDER BY title COLLATE NOCASE", [])
    }

    /// Forgets a local file. The file itself is never touched.
    pub fn remove_local(&self, id: &str) -> Result<()> {
        self.tx(|c| {
            c.execute("DELETE FROM playlist_songs WHERE song_id = ?1", [id])?;
            c.execute("DELETE FROM songs WHERE id = ?1 AND source_path IS NOT NULL", [id]).map(drop)
        })
    }

    // --- playlists ---

    /// `wanted`, or "wanted (2)", "(3)"… when a playlist already has that name.
    pub fn free_name(&self, wanted: &str) -> Result<String> {
        let taken: Vec<String> = self.playlists()?.into_iter().map(|p| p.name).collect();
        let numbered = (2..).map(|n| format!("{wanted} ({n})"));
        Ok(std::iter::once(wanted.to_owned()).chain(numbered).find(|n| !taken.contains(n)).expect("endless"))
    }

    pub fn create_playlist(&self, name: &str, songs: &[Song]) -> Result<String> {
        // Random as well as timed: two devices making a playlist in the same millisecond must not clash.
        let now = now_ms();
        let id = format!("pl-{}-{:06x}", base36(now), fastrand::u32(..1 << 24));
        self.tx(|c| {
            c.execute("INSERT INTO playlists (id, name, created_at) VALUES (?1, ?2, ?3)", params![id, name.trim(), now])?;
            for s in songs {
                ensure_song(c, s)?;
                // IGNORE: the same song twice in an album or a YouTube playlist is kept once
                c.execute("INSERT OR IGNORE INTO playlist_songs (playlist_id, song_id, position) VALUES (?1, ?2, (SELECT COUNT(*) FROM playlist_songs WHERE playlist_id = ?1))", params![id, s.id])?;
            }
            Ok(())
        })?;
        Ok(id)
    }

    pub fn rename_playlist(&self, id: &str, name: &str) -> Result<()> {
        let short: String = name.trim().chars().take(80).collect();
        self.tx(|c| {
            c.execute("UPDATE playlists SET name = ?2 WHERE id = ?1", params![id, name.trim()])?;
            queue_if_group(c, id, "rename", Some(&short)).map(drop)
        })
    }

    pub fn describe_playlist(&self, id: &str, text: Option<&str>) -> Result<()> {
        let text = text.map(str::trim).filter(|t| !t.is_empty());
        self.db().execute("UPDATE playlists SET description = ?2 WHERE id = ?1", params![id, text]).map(drop)
    }

    pub fn set_playlist_cover(&self, id: &str, path: Option<&str>) -> Result<()> {
        self.db().execute("UPDATE playlists SET cover_path = ?2 WHERE id = ?1", params![id, path]).map(drop)
    }

    pub fn delete_playlist(&self, id: &str) -> Result<()> {
        self.tx(|c| {
            c.execute("DELETE FROM playlist_songs WHERE playlist_id = ?1", [id])?;
            c.execute("DELETE FROM playlists WHERE id = ?1", [id]).map(drop)
        })
    }

    pub fn playlist(&self, id: &str) -> Result<Option<Playlist>> {
        Ok(list(&self.db(), &format!("SELECT {PLAYLIST} FROM playlists WHERE id = ?1"), [id], playlist)?.pop())
    }

    pub fn playlists(&self) -> Result<Vec<Playlist>> {
        list(&self.db(), &format!("SELECT {PLAYLIST} FROM playlists ORDER BY created_at"), [], playlist)
    }

    pub fn put_playlist(&self, p: &Playlist) -> Result<()> {
        let values = params![p.id, p.name, p.description, p.created_at, p.cover_path, p.group_code, p.group_seq];
        self.db().execute(&format!("INSERT OR REPLACE INTO playlists ({PLAYLIST}) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)"), values).map(drop)
    }

    /// Adds to the end. False, and nothing changed, when the song is already there.
    pub fn add_to_playlist(&self, id: &str, s: &Song) -> Result<bool> {
        self.tx(|c| {
            ensure_song(c, s)?;
            let next = "(SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_songs WHERE playlist_id = ?1)";
            let added = c.execute(&format!("INSERT OR IGNORE INTO playlist_songs (playlist_id, song_id, position) VALUES (?1, ?2, {next})"), params![id, s.id])? > 0;
            if added {
                queue_if_group(c, id, "add", Some(&s.id))?;
            }
            Ok(added)
        })
    }

    /// The person removing a song: in a group playlist this also goes to the group.
    pub fn remove_from_playlist(&self, id: &str, song_id: &str) -> Result<()> {
        self.drop_from_playlist(id, song_id)?;
        queue_if_group(&self.db(), id, "remove", Some(song_id)).map(drop)
    }

    /// Removes without telling any group: for changes that came from sync.
    pub fn drop_from_playlist(&self, id: &str, song_id: &str) -> Result<()> {
        self.db().execute("DELETE FROM playlist_songs WHERE playlist_id = ?1 AND song_id = ?2", [id, song_id]).map(drop)
    }

    pub fn put_playlist_song(&self, id: &str, song_id: &str, position: i64) -> Result<()> {
        self.db().execute("INSERT OR REPLACE INTO playlist_songs (playlist_id, song_id, position) VALUES (?1, ?2, ?3)", params![id, song_id, position]).map(drop)
    }

    /// Puts the songs of a playlist in this order.
    pub fn order_playlist(&self, id: &str, song_ids: &[String]) -> Result<()> {
        self.tx(|c| (0i64..).zip(song_ids).try_for_each(|(n, s)| c.execute("UPDATE playlist_songs SET position = ?3 WHERE playlist_id = ?1 AND song_id = ?2", params![id, s, n]).map(drop)))
    }

    pub fn playlist_songs(&self, id: &str) -> Result<Vec<Song>> {
        self.songs("JOIN playlist_songs ps ON s.id = ps.song_id WHERE ps.playlist_id = ?1 ORDER BY ps.position", [id])
    }

    pub fn playlist_entries(&self) -> Result<Vec<PlaylistEntry>> {
        let sql = format!("SELECT {SONG}, ps.playlist_id, ps.position FROM playlist_songs ps JOIN songs s ON s.id = ps.song_id");
        list(&self.db(), &sql, [], |r| Ok(PlaylistEntry { song: song(r)?, playlist_id: r.get(6)?, position: r.get(7)? }))
    }

    // --- group playlists ---

    pub fn queue_step(&self, id: &str, kind: &str, value: Option<&str>) -> Result<()> {
        queue_if_group(&self.db(), id, kind, value).map(drop)
    }

    pub fn playlist_by_group(&self, code: &str) -> Result<Option<Playlist>> {
        Ok(list(&self.db(), &format!("SELECT {PLAYLIST} FROM playlists WHERE group_code = ?1"), [code], playlist)?.pop())
    }

    pub fn outbox(&self, id: &str) -> Result<Vec<OutboxStep>> {
        list(&self.db(), "SELECT op_id, kind, value FROM group_outbox WHERE playlist_id = ?1 ORDER BY seq", [id], |r| Ok(OutboxStep { op_id: r.get(0)?, kind: r.get(1)?, value: r.get(2)? }))
    }

    pub fn clear_outbox(&self, op_ids: &[String]) -> Result<()> {
        self.tx(|c| op_ids.iter().try_for_each(|id| c.execute("DELETE FROM group_outbox WHERE op_id = ?1", [id]).map(drop)))
    }

    pub fn clear_outbox_of(&self, id: &str) -> Result<()> {
        self.db().execute("DELETE FROM group_outbox WHERE playlist_id = ?1", [id]).map(drop)
    }

    pub fn set_group(&self, id: &str, code: Option<&str>, seq: i64) -> Result<()> {
        self.db().execute("UPDATE playlists SET group_code = ?2, group_seq = ?3 WHERE id = ?1", params![id, code, seq]).map(drop)
    }

    /// Writes a merged group playlist in one go: its songs in order, newest name, group code and place in the log.
    pub fn apply_group(&self, id: &str, song_ids: &[String], name: Option<&str>, code: &str, seq: i64) -> Result<()> {
        self.tx(|c| {
            c.execute("DELETE FROM playlist_songs WHERE playlist_id = ?1", [id])?;
            for (n, s) in (0i64..).zip(song_ids) {
                c.execute("INSERT OR IGNORE INTO songs (id, title, artist, album, duration_sec) VALUES (?1, ?2, '', '', 0)", [s, UNAVAILABLE])?;
                c.execute("INSERT OR IGNORE INTO playlist_songs (playlist_id, song_id, position) VALUES (?1, ?2, ?3)", params![id, s, n])?;
            }
            c.execute("UPDATE playlists SET name = COALESCE(?2, name), group_code = ?3, group_seq = ?4 WHERE id = ?1", params![id, name, code, seq]).map(drop)
        })
    }

    // --- smart playlists ---

    pub fn smart_playlists(&self) -> Result<Vec<SmartPlaylist>> {
        let read = |r: &Row| Ok(SmartPlaylist { id: r.get(0)?, name: r.get(1)?, rule: r.get(2)?, min_play_count: r.get(3)?, artist_filter: r.get(4)?, created_at: r.get(5)? });
        list(&self.db(), "SELECT id, name, rule, min_play_count, artist_filter, created_at FROM smart_playlists ORDER BY created_at", [], read)
    }

    pub fn put_smart_playlist(&self, s: &SmartPlaylist) -> Result<()> {
        let values = params![s.id, s.name, s.rule, s.min_play_count, s.artist_filter, s.created_at];
        self.db().execute("INSERT OR REPLACE INTO smart_playlists (id, name, rule, min_play_count, artist_filter, created_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)", values).map(drop)
    }

    pub fn delete_smart_playlist(&self, id: &str) -> Result<()> {
        self.db().execute("DELETE FROM smart_playlists WHERE id = ?1", [id]).map(drop)
    }

    /// The songs a smart playlist holds at this moment.
    pub fn smart_songs(&self, s: &SmartPlaylist) -> Result<Vec<Song>> {
        match &*s.rule {
            "most" => self.most_played(i64::MAX),
            "recent" => self.recently_played(i64::MAX),
            "liked" => self.by_plays("liked_at IS NOT NULL", "last DESC", []),
            "downloads" => self.by_plays("downloaded_at IS NOT NULL", "last DESC", []),
            _ => self.by_plays("COALESCE(p.plays, 0) >= ?1 AND instr(lower(s.artist), lower(?2)) > 0 OR (COALESCE(p.plays, 0) >= ?1 AND ?2 = '')", "last DESC", params![s.min_play_count, s.artist_filter]),
        }
    }

    // --- plays ---

    fn by_plays(&self, which: &str, order: &str, params: impl Params) -> Result<Vec<Song>> {
        let plays = "LEFT JOIN (SELECT track_id, COUNT(*) plays, MAX(started_at_ms) last FROM play_events WHERE finalized = 1 GROUP BY track_id) p ON p.track_id = s.id";
        self.songs(&format!("{plays} WHERE {which} ORDER BY {order}"), params)
    }

    pub fn most_played(&self, limit: i64) -> Result<Vec<Song>> {
        self.by_plays("p.plays > 0", "plays DESC, last DESC LIMIT ?1", [limit])
    }

    pub fn recently_played(&self, limit: i64) -> Result<Vec<Song>> {
        self.by_plays("p.plays > 0", "last DESC LIMIT ?1", [limit])
    }

    pub fn add_plays(&self, plays: &[Play]) -> Result<()> {
        self.tx(|c| {
            plays.iter().try_for_each(|p| {
                let values = params![p.track_id, p.artist_key, p.started_at_ms, p.listened_ms, p.duration_ms, p.origin, p.restarted, p.device];
                c.execute(&format!("INSERT INTO play_events ({PLAY}, finalized) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, 1)"), values).map(drop)
            })
        })
    }

    /// Every finished play from every device, newest first: what taste is made of.
    pub fn plays_since(&self, from_ms: i64) -> Result<Vec<Play>> {
        list(&self.db(), &format!("SELECT {PLAY} FROM play_events WHERE finalized = 1 AND started_at_ms >= ?1 ORDER BY started_at_ms DESC"), [from_ms], play)
    }

    /// Only this device's: what it sends to the others.
    pub fn own_plays_since(&self, from_ms: i64) -> Result<Vec<Play>> {
        Ok(self.plays_since(from_ms)?.into_iter().filter(|p| p.device.is_none()).collect())
    }

    pub fn delete_device_plays(&self, device: &str, from_ms: i64, to_ms: i64) -> Result<()> {
        self.db().execute("DELETE FROM play_events WHERE device = ?1 AND started_at_ms >= ?2 AND started_at_ms < ?3", params![device, from_ms, to_ms]).map(drop)
    }

    // --- what the last sync agreed on ---

    pub fn sync_state(&self) -> Result<Vec<SyncRow>> {
        list(&self.db(), "SELECT slot, kind, key, hash FROM sync_state", [], |r| Ok(SyncRow { slot: r.get(0)?, kind: r.get(1)?, key: r.get(2)?, hash: r.get(3)? }))
    }

    pub fn put_sync_state(&self, rows: &[SyncRow]) -> Result<()> {
        self.tx(|c| rows.iter().try_for_each(|r| c.execute("INSERT OR REPLACE INTO sync_state (slot, kind, key, hash) VALUES (?1, ?2, ?3, ?4)", [&r.slot, &r.kind, &r.key, &r.hash]).map(drop)))
    }

    pub fn clear_sync_state(&self) -> Result<()> {
        self.db().execute("DELETE FROM sync_state", []).map(drop)
    }

    // --- settings: a value is the typed JSON the sync format uses, {"t":"s","v":"peach"} ---

    pub fn pref(&self, key: &str) -> Result<Option<Value>> {
        let json: Option<String> = self.db().query_row("SELECT json FROM settings WHERE key = ?1", [key], |r| r.get(0)).optional()?;
        Ok(json.and_then(|j| serde_json::from_str(&j).ok()))
    }

    pub fn put_pref(&self, key: &str, value: Option<&Value>) -> Result<()> {
        let c = self.db();
        match value {
            Some(v) => c.execute("INSERT OR REPLACE INTO settings (key, json) VALUES (?1, ?2)", [key, &v.to_string()]),
            None => c.execute("DELETE FROM settings WHERE key = ?1", [key]),
        }
        .map(drop)
    }

    /// Songs marked "not interested" (spec v2): (video id, when, artist key), by id.
    pub fn nopes(&self) -> Vec<(String, i64, String)> {
        let Ok(Some(Value::Object(map))) = self.pref(NOPE) else { return Vec::new() };
        let mut out: Vec<(String, i64, String)> = map.iter().map(|(id, v)| (id.clone(), v["at"].as_i64().unwrap_or(0), v["a"].as_str().unwrap_or_default().to_owned())).collect();
        out.sort();
        out
    }

    /// Marks a song not interested, as (artist key, when), or clears the mark with None.
    pub fn set_nope(&self, id: &str, mark: Option<(&str, i64)>) -> Result<()> {
        let mut map = match self.pref(NOPE)? {
            Some(Value::Object(m)) => m,
            _ => serde_json::Map::new(),
        };
        match mark {
            Some((artist, at)) => map.insert(id.to_owned(), json!({ "at": at, "a": artist })),
            None => map.remove(id),
        };
        self.put_pref(NOPE, Some(&Value::Object(map)))
    }

    pub fn setting(&self, key: &str) -> Option<String> {
        self.pref(key).ok()??["v"].as_str().map(str::to_owned)
    }

    /// Where each episode's audio is (the publisher's own file), remembered so a liked or queued episode plays again. Not synced:
    /// the phone has its own.
    pub fn set_episode_urls(&self, urls: &[(String, String)]) -> Result<()> {
        self.tx(|c| {
            for (id, url) in urls {
                c.execute("INSERT OR REPLACE INTO settings (key, json) VALUES (?1, ?2)", [&format!("episode:{id}"), &json!({ "t": "s", "v": url }).to_string()])?;
            }
            Ok(())
        })
    }

    pub fn episode_url(&self, id: &str) -> Option<String> {
        self.setting(&format!("episode:{id}"))
    }

    pub fn set_setting(&self, key: &str, value: &str) -> Result<()> {
        self.put_pref(key, Some(&json!({ "t": "s", "v": value })))
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    pub fn a_song(id: &str, artist: &str) -> Song {
        Song { id: id.into(), title: format!("Title {id}"), artist: artist.into(), album: "Album".into(), duration_sec: 100, thumbnail_url: None }
    }

    pub fn ids(songs: &[Song]) -> Vec<&str> {
        songs.iter().map(|s| &*s.id).collect()
    }

    fn with_songs(songs: &[(&str, &str)]) -> Library {
        let l = Library::in_memory().unwrap();
        l.save_songs(&songs.iter().map(|(id, artist)| a_song(id, artist)).collect::<Vec<_>>()).unwrap();
        l
    }

    fn played(l: &Library, plays: &[(&str, i64)], device: Option<&str>) {
        let row = |(id, at): &(&str, i64)| Play { track_id: (*id).into(), artist_key: "artist".into(), started_at_ms: *at, listened_ms: 50_000, duration_ms: 100_000, origin: "USER_CHOSE".into(), restarted: false, device: device.map(Into::into) };
        l.add_plays(&plays.iter().map(row).collect::<Vec<_>>()).unwrap();
    }

    fn rule(rule: &str, min: i64, artist: &str) -> SmartPlaylist {
        SmartPlaylist { id: "s".into(), name: "n".into(), rule: rule.into(), min_play_count: min, artist_filter: artist.into(), created_at: 0 }
    }

    #[test]
    fn most_played_orders_by_times_started_and_skips_never_played() {
        let l = with_songs(&[("a", "A"), ("b", "A"), ("c", "A")]);
        played(&l, &[("a", 1), ("b", 2), ("b", 3), ("b", 4)], None);
        assert_eq!(ids(&l.most_played(50).unwrap()), ["b", "a"]);
    }

    #[test]
    fn plays_from_other_devices_count_too_but_are_not_ours_to_send() {
        let l = with_songs(&[("a", "A"), ("b", "A")]);
        played(&l, &[("a", 1)], None);
        played(&l, &[("b", 2), ("b", 3)], Some("phone"));
        assert_eq!(ids(&l.most_played(50).unwrap()), ["b", "a"]);
        assert_eq!(l.own_plays_since(0).unwrap().len(), 1);
    }

    #[test]
    fn recently_played_is_newest_first_and_once_per_song() {
        let l = with_songs(&[("a", "A"), ("b", "A")]);
        played(&l, &[("a", 10), ("b", 20), ("a", 30)], None);
        assert_eq!(ids(&l.recently_played(50).unwrap()), ["a", "b"]);
    }

    #[test]
    fn a_custom_rule_filters_by_plays_and_artist() {
        let l = with_songs(&[("a", "The Weeknd"), ("b", "Weekend Band"), ("c", "Other")]);
        played(&l, &[("a", 1), ("a", 2), ("b", 3), ("c", 4), ("c", 5)], None);
        assert_eq!(ids(&l.smart_songs(&rule("custom", 2, "weeknd")).unwrap()), ["a"]);
        assert_eq!(ids(&l.smart_songs(&rule("custom", 2, "")).unwrap()), ["c", "a"]); // c is newer than a
        assert_eq!(l.smart_songs(&rule("custom", 0, "")).unwrap().len(), 3); // no limits: every song
        assert_eq!(ids(&l.smart_songs(&rule("custom", 0, "weeknd")).unwrap()), ["a"]);
    }

    #[test]
    fn liked_and_downloads_rules_follow_the_songs() {
        let l = with_songs(&[("a", "A"), ("b", "A")]);
        assert!(l.toggle_liked(&a_song("a", "A")).unwrap());
        l.set_downloaded("b", true).unwrap();
        assert_eq!(ids(&l.smart_songs(&rule("liked", 0, "")).unwrap()), ["a"]);
        assert_eq!(ids(&l.smart_songs(&rule("downloads", 0, "")).unwrap()), ["b"]);
        assert!(!l.toggle_liked(&a_song("a", "A")).unwrap());
        assert!(l.liked().unwrap().is_empty());
    }

    #[test]
    fn a_playlist_keeps_its_order_and_takes_a_song_once() {
        let l = Library::in_memory().unwrap();
        let [a, b, c] = ["a", "b", "c"].map(|id| a_song(id, "A"));
        let id = l.create_playlist("  Mine ", &[a.clone(), b.clone(), a.clone()]).unwrap();
        assert_eq!(l.playlist(&id).unwrap().unwrap().name, "Mine");
        assert!(l.add_to_playlist(&id, &c).unwrap());
        assert!(!l.add_to_playlist(&id, &c).unwrap());
        assert_eq!(ids(&l.playlist_songs(&id).unwrap()), ["a", "b", "c"]);
        l.order_playlist(&id, &["c".into(), "a".into(), "b".into()]).unwrap();
        l.remove_from_playlist(&id, "a").unwrap();
        assert_eq!(ids(&l.playlist_songs(&id).unwrap()), ["c", "b"]);
        assert!(l.outbox(&id).unwrap().is_empty()); // not a group: nothing to send
        l.delete_playlist(&id).unwrap();
        assert!(l.playlists().unwrap().is_empty() && l.song("a").unwrap().is_some());
    }

    #[test]
    fn edits_to_a_group_playlist_wait_to_be_sent() {
        let l = Library::in_memory().unwrap();
        let id = l.create_playlist("P", &[]).unwrap();
        l.set_group(&id, Some("CODE"), 4).unwrap();
        l.add_to_playlist(&id, &a_song("a", "A")).unwrap();
        l.rename_playlist(&id, "Q").unwrap();
        l.remove_from_playlist(&id, "a").unwrap();
        let steps = l.outbox(&id).unwrap();
        assert_eq!(steps.iter().map(|s| (&*s.kind, s.value.as_deref().unwrap())).collect::<Vec<_>>(), [("add", "a"), ("rename", "Q"), ("remove", "a")]);
        l.clear_outbox(&[steps[0].op_id.clone()]).unwrap();
        assert_eq!(l.outbox(&id).unwrap().len(), 2);
        l.apply_group(&id, &["x".into(), "a".into()], None, "CODE", 9).unwrap();
        assert_eq!(ids(&l.playlist_songs(&id).unwrap()), ["x", "a"]);
        assert!(l.needs_details("x").unwrap() && !l.needs_details("a").unwrap());
    }

    #[test]
    fn settings_hold_the_typed_json_the_phone_uses() {
        let l = Library::in_memory().unwrap();
        l.set_setting("accent", "peach").unwrap();
        assert_eq!(l.pref("accent").unwrap().unwrap().to_string(), r#"{"t":"s","v":"peach"}"#);
        assert_eq!((l.setting("accent").as_deref(), l.setting("none")), (Some("peach"), None));
    }

    #[test]
    fn ids_look_like_the_other_apps() {
        assert_eq!((base36(0), base36(35), base36(1_765_000_000_000)), ("0".into(), "z".into(), "mitvfg1s".into()));
        assert_eq!(uuid().len(), 36);
    }

    /// A copy of a library the C# app made. Runs only when MERO_LIBRARY names one.
    #[test]
    fn opens_a_library_made_by_the_csharp_app() {
        let Ok(path) = std::env::var("MERO_LIBRARY") else { return };
        let l = Library::open(Path::new(&path)).unwrap();
        let version: i64 = l.db().query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap();
        println!("version {version}: {} songs, {} liked, {} playlists, {} smart, {} plays, {} local, accent {:?}", l.all_songs().unwrap().len(), l.liked().unwrap().len(),
            l.playlists().unwrap().len(), l.smart_playlists().unwrap().len(), l.plays_since(0).unwrap().len(), l.local().unwrap().len(), l.setting("accent"));
        assert_eq!(version, 3); // the C# app must still be able to open it
        for s in l.local().unwrap() {
            assert_eq!(s.id, local_songs::id_for(Path::new(&l.source_path(&s.id).unwrap().unwrap())));
        }
    }

    #[test]
    fn a_taken_playlist_name_is_numbered() {
        let library = Library::in_memory().unwrap();
        assert_eq!(library.free_name("Road trip").unwrap(), "Road trip");
        library.create_playlist("Road trip", &[]).unwrap();
        library.create_playlist("Road trip (2)", &[]).unwrap();
        assert_eq!(library.free_name("Road trip").unwrap(), "Road trip (3)");
    }
}
