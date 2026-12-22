//! The library as one zip file, and back. A phone's backup (Backup.kt) can be restored here too.
//!
//! The database in a Windows backup goes by its own name, so that a phone does not take it for its own and replace its
//! library with tables it cannot read.

use std::{
    io::{Read, Seek, Write},
    path::{Path, PathBuf},
};

use zip::{ZipArchive, ZipWriter, write::SimpleFileOptions};

use super::library::Library;

const WINDOWS_DB: &str = "mero-windows.db";
const PHONE_DB: &str = "mero.db";
const RECOVERY: &str = "meroid/recovery.txt";
/// The newest phone database this knows how to read (app/schemas).
const PHONE_VERSION: u32 = 9;
/// The newest of our own.
const WINDOWS_VERSION: u32 = 3;
const DB_MAX: u64 = 256 << 20;
const COVER_MAX: u64 = 2 << 20;
const NOT_A_BACKUP: &str = "That isn't a Mero backup.";

#[derive(Debug)]
pub struct Restored {
    pub songs: usize,
    pub playlists: usize,
    pub plays: usize,
    /// The Mero ID recovery code, when the backup was made with it.
    pub recovery: Option<String>,
}

fn said(e: impl std::fmt::Display) -> String {
    format!("The backup couldn't be used: {e}")
}

/// A file of its own that is gone when dropped.
struct Scratch(PathBuf);

impl Scratch {
    fn new() -> Self {
        Self(std::env::temp_dir().join(format!("mero-backup-{:016x}.db", fastrand::u64(..))))
    }
}

impl Drop for Scratch {
    fn drop(&mut self) {
        for end in ["", "-wal", "-shm"] {
            let mut name = self.0.clone().into_os_string();
            name.push(end);
            let _ = std::fs::remove_file(name);
        }
    }
}

/// A cover's file name, when it is one that cannot lead anywhere else.
fn safe_cover(name: &str) -> bool {
    name.strip_suffix(".jpg").is_some_and(|stem| !stem.is_empty() && stem.len() <= 100 && stem.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-')))
}

pub fn write(library: &Library, covers: &Path, recovery: Option<&str>, out: impl Write + Seek) -> Result<(), String> {
    let copy = Scratch::new();
    library.db().execute("VACUUM INTO ?1", [copy.0.to_string_lossy().as_ref()]).map_err(said)?;
    let mut zip = ZipWriter::new(out);
    let options = SimpleFileOptions::default();
    let mut add = |name: &str, bytes: &[u8]| -> Result<(), String> {
        zip.start_file(name, options).map_err(said)?;
        zip.write_all(bytes).map_err(said)
    };
    if let Some(code) = recovery {
        add(RECOVERY, code.as_bytes())?;
    }
    add(WINDOWS_DB, &std::fs::read(&copy.0).map_err(said)?)?;
    for file in std::fs::read_dir(covers).into_iter().flatten().flatten() {
        let name = file.file_name().to_string_lossy().into_owned();
        if safe_cover(&name) {
            add(&format!("covers/{name}"), &std::fs::read(file.path()).map_err(said)?)?;
        }
    }
    zip.finish().map_err(said)?;
    Ok(())
}

/// Replaces the library with what the backup holds. Nothing changes unless all of it can be read.
pub fn restore(library: &Library, covers: &Path, input: impl Read + Seek) -> Result<Restored, String> {
    let mut zip = ZipArchive::new(input).map_err(|_| NOT_A_BACKUP.to_owned())?;
    let names: Vec<String> = zip.file_names().filter_map(Result::ok).map(|n| n.into_owned()).collect();
    let phone = !names.iter().any(|n| n == WINDOWS_DB);
    let entry = if phone { PHONE_DB } else { WINDOWS_DB };
    let mut db = Vec::new();
    zip.by_name(entry).map_err(|_| NOT_A_BACKUP.to_owned())?.take(DB_MAX).read_to_end(&mut db).map_err(said)?;
    if db.len() < 100 || !db.starts_with(b"SQLite format 3\0") {
        return Err(NOT_A_BACKUP.into());
    }
    if u32::from_be_bytes([db[60], db[61], db[62], db[63]]) > if phone { PHONE_VERSION } else { WINDOWS_VERSION } {
        return Err("That backup is from a newer Mero. Update this one first.".into());
    }
    let mut pictures = Vec::new();
    for name in names.iter().filter_map(|n| n.strip_prefix("covers/")).filter(|n| !n.is_empty()) {
        if !safe_cover(name) {
            return Err("That backup has a file Mero won't write, so none of it was used.".into());
        }
        let mut bytes = Vec::new();
        zip.by_name(&format!("covers/{name}")).map_err(said)?.take(COVER_MAX).read_to_end(&mut bytes).map_err(said)?;
        pictures.push((name.to_owned(), bytes));
    }
    let mut recovery = String::new();
    if let Ok(file) = zip.by_name(RECOVERY) {
        let _ = file.take(100).read_to_string(&mut recovery);
    }
    let copy = Scratch::new();
    std::fs::write(&copy.0, &db).map_err(said)?;
    if !phone {
        drop(Library::open(&copy.0).map_err(said)?); // an older one is brought up to date first
    }
    let done = replace(library, &copy.0, phone)?;

    // only now that the library has changed: the pictures, then where each playlist's is on this PC
    std::fs::create_dir_all(covers).map_err(said)?;
    for (name, bytes) in &pictures {
        std::fs::write(covers.join(name), bytes).map_err(said)?;
    }
    for mut p in library.playlists().map_err(said)? {
        if let Some(path) = p.cover_path.take() {
            // the other device's path, with either kind of slash
            let name = path.rsplit(['/', '\\']).next().unwrap_or_default();
            p.cover_path = pictures.iter().any(|(n, _)| n == name).then(|| covers.join(name).to_string_lossy().into_owned());
            library.put_playlist(&p).map_err(said)?;
        }
    }
    Ok(Restored { recovery: Some(recovery.trim().to_owned()).filter(|r| !r.is_empty()), ..done })
}

/// Swaps the library's rows for those of the database at `from`, all at once or not at all.
fn replace(library: &Library, from: &Path, phone: bool) -> Result<Restored, String> {
    // what sync last agreed with the site goes too, so that restoring never reads as deleting on the other devices
    const EVERY: &str = "DELETE FROM songs; DELETE FROM playlists; DELETE FROM playlist_songs; DELETE FROM smart_playlists;
        DELETE FROM play_events; DELETE FROM group_outbox; DELETE FROM sync_state;";
    const OURS: &str = "DELETE FROM settings;
        INSERT INTO settings (key, json) SELECT key, json FROM b.settings;
        INSERT INTO songs (id, title, artist, album, duration_sec, thumbnail_url, liked_at, downloaded_at, source_path)
            SELECT id, title, artist, album, duration_sec, thumbnail_url, liked_at, downloaded_at, source_path FROM b.songs;
        INSERT INTO playlists (id, name, description, created_at, cover_path, group_code, group_seq)
            SELECT id, name, description, created_at, cover_path, group_code, group_seq FROM b.playlists;
        INSERT INTO playlist_songs (playlist_id, song_id, position) SELECT playlist_id, song_id, position FROM b.playlist_songs;
        INSERT INTO smart_playlists (id, name, rule, min_play_count, artist_filter, created_at)
            SELECT id, name, rule, min_play_count, artist_filter, created_at FROM b.smart_playlists;
        INSERT INTO play_events (track_id, artist_key, started_at_ms, listened_ms, duration_ms, origin, restarted, finalized, device)
            SELECT track_id, artist_key, started_at_ms, listened_ms, duration_ms, origin, restarted, finalized, device FROM b.play_events;
        INSERT INTO group_outbox (op_id, playlist_id, kind, value, created_at) SELECT op_id, playlist_id, kind, value, created_at FROM b.group_outbox ORDER BY seq;";
    // the phone's names; its own files are not on this PC (its podcast episodes are, with their addresses), and its settings stay with it
    const PHONES: &str = "INSERT INTO songs (id, title, artist, album, duration_sec, thumbnail_url, liked_at, downloaded_at)
            SELECT id, title, artist, album, durationSec, thumbnailUrl, CASE WHEN liked THEN COALESCE(likedAt, 0) END, downloadedAt FROM b.songs WHERE sourceUri IS NULL OR id LIKE 'pod:%';
        INSERT OR REPLACE INTO settings (key, json) SELECT 'episode:' || id, json_object('t', 's', 'v', sourceUri) FROM b.songs WHERE id LIKE 'pod:%' AND sourceUri LIKE 'http%';
        INSERT INTO playlists (id, name, description, created_at, cover_path, group_code, group_seq)
            SELECT id, name, description, createdAt, coverUri, groupCode, groupSeq FROM b.playlists;
        INSERT INTO playlist_songs (playlist_id, song_id, position)
            SELECT playlistId, songId, position FROM b.playlist_songs WHERE songId IN (SELECT id FROM songs);
        INSERT INTO smart_playlists (id, name, rule, min_play_count, artist_filter, created_at)
            SELECT id, name, rule, minPlayCount, artistFilter, createdAt FROM b.smart_playlists;
        INSERT INTO play_events (track_id, artist_key, started_at_ms, listened_ms, duration_ms, origin, restarted, finalized)
            SELECT trackId, artistKey, startedAtMs, listenedMs, durationMs, origin, restarted, finalized FROM b.play_events;
        INSERT INTO group_outbox (op_id, playlist_id, kind, value, created_at) SELECT opId, playlistId, kind, value, createdAt FROM b.group_outbox ORDER BY createdAt;";

    let mut db = library.db();
    db.execute("ATTACH DATABASE ?1 AS b", [from.to_string_lossy().as_ref()]).map_err(said)?;
    let done = (|| {
        let tx = db.transaction()?;
        tx.execute_batch(EVERY)?;
        tx.execute_batch(if phone { PHONES } else { OURS })?;
        let count = |table: &str| tx.query_row(&format!("SELECT COUNT(*) FROM {table}"), [], |r| r.get::<_, i64>(0)).map(|n| n as usize);
        let done = Restored { songs: count("songs")?, playlists: count("playlists")?, plays: count("play_events")?, recovery: None };
        tx.commit()?;
        Ok::<_, rusqlite::Error>(done)
    })();
    let _ = db.execute("DETACH DATABASE b", []);
    done.map_err(said)
}

#[cfg(test)]
mod tests {
    use std::{fs, io::Cursor};

    use serde_json::Value;
    use tempfile::tempdir;

    use super::*;
    use crate::data::library::tests::a_song;
    use rusqlite::Connection;

    fn zipped(entries: &[(&str, &[u8])]) -> Cursor<Vec<u8>> {
        let mut z = ZipWriter::new(Cursor::new(Vec::new()));
        for (name, bytes) in entries {
            z.start_file(*name, SimpleFileOptions::default()).unwrap();
            z.write_all(bytes).unwrap();
        }
        Cursor::new(z.finish().unwrap().into_inner())
    }

    fn filled() -> Library {
        let l = Library::in_memory().unwrap();
        l.ensure_song(&a_song("aaa", "Ed")).unwrap();
        l.set_liked("aaa", Some(1)).unwrap();
        l.set_setting("accent", "peach").unwrap();
        l
    }

    #[test]
    fn what_is_written_comes_back_on_another_pc() {
        let (there, here) = (tempdir().unwrap(), tempdir().unwrap());
        let l = filled();
        let p = l.create_playlist("Gym", &[a_song("bbb", "Sia")]).unwrap();
        fs::write(there.path().join("c-1.jpg"), b"picture").unwrap();
        l.set_playlist_cover(&p, Some(&there.path().join("c-1.jpg").to_string_lossy())).unwrap();
        let mut file = Cursor::new(Vec::new());
        write(&l, there.path(), Some("CODE"), &mut file).unwrap();

        let other = Library::in_memory().unwrap();
        other.ensure_song(&a_song("zzz", "Old")).unwrap();
        other.set_liked("zzz", Some(1)).unwrap();
        let done = restore(&other, here.path(), file).unwrap();
        assert_eq!((done.songs, done.playlists, done.recovery.as_deref()), (2, 1, Some("CODE")));
        assert_eq!(other.liked().unwrap().iter().map(|s| &*s.id).collect::<Vec<_>>(), ["aaa"], "replaced, not added to");
        assert_eq!(other.playlist_songs(&p).unwrap()[0].id, "bbb");
        assert_eq!(other.setting("accent").as_deref(), Some("peach"));
        let cover = other.playlists().unwrap()[0].cover_path.clone().unwrap();
        assert_eq!(Path::new(&cover), here.path().join("c-1.jpg"));
        assert_eq!(fs::read(cover).unwrap(), b"picture");
    }

    #[test]
    fn a_bad_file_leaves_the_library_as_it_was() {
        let dir = tempdir().unwrap();
        let l = filled();
        let mut good = Cursor::new(Vec::new());
        write(&filled(), dir.path(), None, &mut good).unwrap();
        let mut archive = ZipArchive::new(good).unwrap();
        let mut db = Vec::new();
        archive.by_name(WINDOWS_DB).unwrap().read_to_end(&mut db).unwrap();
        let mut newer = db.clone();
        newer[60..64].copy_from_slice(&99u32.to_be_bytes());
        for (why, file) in [
            ("not a zip", Cursor::new(b"hello".to_vec())),
            ("no database", zipped(&[("note.txt", b"x")])),
            ("not SQLite", zipped(&[(WINDOWS_DB, &[0; 200])])),
            ("from a newer Mero", zipped(&[(WINDOWS_DB, &newer)])),
            ("a cover that climbs out", zipped(&[(WINDOWS_DB, &db), ("covers/../evil.jpg", b"x")])),
        ] {
            assert!(restore(&l, dir.path(), file).is_err(), "{why}");
            assert_eq!(l.liked().unwrap().len(), 1, "{why}");
            assert_eq!(l.setting("accent").as_deref(), Some("peach"), "{why}");
        }
    }

    /// A phone's database, made from the tables Room says the phone has.
    fn phone_db(to: &Path) {
        let schema: Value = serde_json::from_str(include_str!("../../../../app/schemas/com.mero.data.db.MeroDatabase/9.json")).unwrap();
        let c = Connection::open(to).unwrap();
        for table in schema["database"]["entities"].as_array().unwrap() {
            let sql = table["createSql"].as_str().unwrap().replace("${TABLE_NAME}", table["tableName"].as_str().unwrap());
            c.execute_batch(&sql).unwrap();
        }
        c.execute_batch(
            "INSERT INTO songs VALUES ('ph1', 'One', 'Ed', 'x', 200, NULL, 1, 50, 60, 3, NULL, NULL, 0);
             INSERT INTO songs VALUES ('ph2', 'Two', 'Sia', '', 100, 'https://i/2', 0, NULL, NULL, 0, 70, NULL, 0);
             INSERT INTO songs VALUES ('local-1', 'Mine', 'Me', '', 90, NULL, 1, 80, NULL, 0, NULL, 'content://9', 0);
             INSERT INTO playlists VALUES ('p1', 'Road', 10, 'file:///data/covers/p1-5.jpg', 'long', NULL, 0);
             INSERT INTO playlist_songs VALUES ('p1', 'ph2', 0);
             INSERT INTO playlist_songs VALUES ('p1', 'local-1', 1);
             INSERT INTO smart_playlists VALUES ('s1', 'On repeat', 'custom', 2, '', 11);
             INSERT INTO play_events VALUES (1, 'ph1', 'ed', 1000, 150000, 200000, 'USER_CHOSE', 0, 1);
             PRAGMA user_version = 9;",
        )
        .unwrap();
    }

    #[test]
    fn a_phone_backup_restores_playlists_likes_and_plays() {
        let dir = tempdir().unwrap();
        phone_db(&dir.path().join("p.db"));
        let db = fs::read(dir.path().join("p.db")).unwrap();
        let l = filled();
        let done = restore(&l, dir.path(), zipped(&[(PHONE_DB, &db), ("prefs/settings.xml", b"<map/>"), ("covers/p1-5.jpg", b"c")])).unwrap();
        assert_eq!((done.songs, done.playlists, done.plays), (2, 1, 1), "files on the phone stay behind");
        assert_eq!(l.liked().unwrap().iter().map(|s| &*s.id).collect::<Vec<_>>(), ["ph1"]);
        let road = &l.playlists().unwrap()[0];
        assert_eq!((&*road.name, road.description.as_deref()), ("Road", Some("long")));
        assert_eq!(Path::new(road.cover_path.as_deref().unwrap()), dir.path().join("p1-5.jpg"));
        assert_eq!(l.playlist_songs("p1").unwrap().iter().map(|s| &*s.id).collect::<Vec<_>>(), ["ph2"]);
        assert_eq!(l.smart_playlists().unwrap()[0].name, "On repeat");
        assert_eq!(l.plays_since(0).unwrap()[0].listened_ms, 150000);
        assert_eq!(l.setting("accent").as_deref(), Some("peach"), "this PC's settings stay");
    }
}
