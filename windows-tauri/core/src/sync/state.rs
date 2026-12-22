//! The library read as sync items, and items from other devices written back into it. Same kinds, keys and values as the
//! phone (docs/sync-format.md §3).

use std::{collections::BTreeMap, path::PathBuf, sync::Arc};

use serde_json::{Value, json};
use sha2::{Digest, Sha256};

use super::crypto::{b64, hex, un_b64};
use crate::{
    data::{
        library::{Library, Play, Playlist, SmartPlaylist, now_ms},
        local_songs::is_not_youtube,
    },
    music::models::Song,
};

pub const SYNCED_PREFS: [&str; 4] = ["accent", "theme_mode", "display_name", "lyrics_scale"];
pub const PLAYS_WINDOW_DAYS: i64 = 180;
const DAY_MS: i64 = 86_400_000;
/// A cover bigger than this is not sent: the site takes blobs up to 400,000 characters.
const COVER_MAX: u64 = 190_000;

/// One thing in the synced library: a kind, the key that names it, and its value as compact JSON text (None = deleted).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SyncItem {
    pub kind: String,
    pub key: String,
    pub value: Option<String>,
}

impl SyncItem {
    pub fn new(kind: &str, key: impl Into<String>, value: Option<&Value>) -> Self {
        Self { kind: kind.into(), key: key.into(), value: value.map(Value::to_string) }
    }

    /// Local bookkeeping only: compares the library with the baseline the site last agreed on.
    pub fn hash(&self) -> String {
        hash_of(&self.kind, &self.key, self.value.as_deref())
    }

    pub fn json(&self, at: i64) -> String {
        let v: Value = self.value.as_deref().and_then(|v| serde_json::from_str(v).ok()).unwrap_or(Value::Null);
        json!({ "k": self.kind, "key": self.key, "v": v, "at": at }).to_string()
    }

    /// Re-written compactly, so the same content always has the same text whoever wrote it.
    pub fn parse(json: &str) -> Option<Self> {
        let o: Value = serde_json::from_str(json).ok()?;
        let v = &o["v"];
        Some(Self { kind: o["k"].as_str()?.into(), key: o["key"].as_str()?.into(), value: (!v.is_null()).then(|| v.to_string()) })
    }
}

pub fn hash_of(kind: &str, key: &str, value: Option<&str>) -> String {
    hex(&Sha256::digest(format!("{kind}\n{key}\n{}", value.unwrap_or("null")).as_bytes()))
}

fn song_json(s: &Song) -> Value {
    json!({ "t": s.title, "a": s.artist, "al": s.album, "d": s.duration_sec, "th": s.thumbnail_url })
}

pub struct LibraryState {
    pub library: Arc<Library>,
    /// Where playlist covers that arrive are written.
    pub covers: PathBuf,
}

impl LibraryState {
    pub fn snapshot(&self, device: &str, now: i64) -> Vec<SyncItem> {
        let l = &self.library;
        let mut items = Vec::new();
        for (s, at) in l.liked_at().unwrap_or_default().into_iter().filter(|(s, _)| !is_not_youtube(&s.id)) {
            let mut o = song_json(&s);
            o["at"] = json!(at);
            items.push(SyncItem::new("like", &s.id, Some(&o)));
        }
        for s in l.downloaded().unwrap_or_default().into_iter().filter(|s| !is_not_youtube(&s.id)) {
            items.push(SyncItem::new("dl", &s.id, Some(&song_json(&s))));
        }
        let playlists = l.playlists().unwrap_or_default();
        for p in &playlists {
            items.push(SyncItem::new("pl.meta", &p.id, Some(&json!({ "name": p.name, "desc": p.description, "created": p.created_at, "group": p.group_code }))));
            let cover = p.cover_path.as_ref().filter(|c| std::fs::metadata(c).is_ok_and(|m| m.len() <= COVER_MAX)).and_then(|c| std::fs::read(c).ok());
            if let Some(jpeg) = cover {
                items.push(SyncItem::new("pl.cover", &p.id, Some(&json!({ "jpeg": b64(&jpeg) }))));
            }
        }
        let grouped: Vec<&str> = playlists.iter().filter(|p| p.group_code.is_some()).map(|p| p.id.as_str()).collect();
        for e in l.playlist_entries().unwrap_or_default().into_iter().filter(|e| !grouped.contains(&e.playlist_id.as_str()) && !is_not_youtube(&e.song.id)) {
            let mut o = song_json(&e.song);
            o["pos"] = json!(e.position);
            items.push(SyncItem::new("pl.song", format!("{}\n{}", e.playlist_id, e.song.id), Some(&o)));
        }
        for s in l.smart_playlists().unwrap_or_default() {
            items.push(SyncItem::new("smart", &s.id, Some(&json!({ "name": s.name, "rule": s.rule, "min": s.min_play_count, "artist": s.artist_filter, "created": s.created_at }))));
        }
        let mut days: BTreeMap<i64, Vec<Play>> = BTreeMap::new();
        for p in l.own_plays_since(now - PLAYS_WINDOW_DAYS * DAY_MS).unwrap_or_default() {
            days.entry(p.started_at_ms / DAY_MS).or_default().push(p);
        }
        for (day, mut plays) in days {
            plays.sort_by_key(|p| p.started_at_ms);
            let rows: Vec<Value> = plays.iter().map(|p| json!([p.track_id, p.artist_key, p.started_at_ms, p.listened_ms, p.duration_ms, p.origin, p.restarted])).collect();
            items.push(SyncItem::new("plays", format!("{device}\n{day}"), Some(&Value::Array(rows))));
        }
        for (id, at, artist) in l.nopes() {
            items.push(SyncItem::new("nope", id, Some(&json!({ "at": at, "a": artist }))));
        }
        for k in SYNCED_PREFS {
            if let Ok(Some(v)) = l.pref(k) {
                items.push(SyncItem::new("pref", k, Some(&v)));
            }
        }
        items
    }

    /// True if this device keeps the item in its own snapshot; false for things only other devices own (their plays).
    pub fn is_own(item: &SyncItem, device: &str) -> bool {
        item.kind != "plays" || item.key.starts_with(&format!("{device}\n"))
    }

    /// Writes an item from another device into this library.
    pub fn apply(&self, item: &SyncItem, device: &str) {
        let l = &self.library;
        let v: Option<Value> = item.value.as_deref().and_then(|t| serde_json::from_str(t).ok());
        let obj = v.as_ref().filter(|v| v.is_object());
        let text = |o: &Value, k: &str| o[k].as_str().unwrap_or_default().to_owned();
        let ensure = |id: &str, o: &Value| {
            let song = Song { id: id.into(), title: text(o, "t"), artist: text(o, "a"), album: text(o, "al"), duration_sec: o["d"].as_u64().unwrap_or(0) as u32, thumbnail_url: o["th"].as_str().filter(|t| !t.is_empty()).map(str::to_owned) };
            let _ = l.ensure_song(&song);
        };
        let _ = match (item.kind.as_str(), obj) {
            ("like", None) => l.set_liked(&item.key, None),
            ("like", Some(o)) => {
                ensure(&item.key, o);
                l.set_liked(&item.key, Some(o["at"].as_i64().filter(|a| *a > 0).unwrap_or_else(now_ms)))
            }
            ("pl.meta", None) => {
                self.delete_cover(&item.key);
                l.delete_playlist(&item.key)
            }
            ("pl.meta", Some(o)) => {
                let old = l.playlist(&item.key).ok().flatten();
                let group = o["group"].as_str().filter(|g| !g.is_empty()).map(str::to_owned);
                // a group new to this device starts from the beginning of the group's log
                let seq = old.as_ref().filter(|p| p.group_code == group).map_or(0, |p| p.group_seq);
                l.put_playlist(&Playlist {
                    id: item.key.clone(),
                    name: text(o, "name"),
                    description: o["desc"].as_str().map(str::to_owned),
                    created_at: o["created"].as_i64().unwrap_or_else(now_ms),
                    cover_path: old.and_then(|p| p.cover_path),
                    group_code: group,
                    group_seq: seq,
                })
            }
            ("pl.song", o) => match item.key.split_once('\n') {
                Some((list, song)) => match o {
                    None => l.drop_from_playlist(list, song),
                    Some(o) => {
                        ensure(song, o);
                        l.put_playlist_song(list, song, o["pos"].as_i64().unwrap_or(0))
                    }
                },
                None => Ok(()),
            },
            ("pl.cover", None) => {
                self.delete_cover(&item.key);
                l.set_playlist_cover(&item.key, None)
            }
            ("pl.cover", Some(o)) => match self.save_cover(&item.key, o["jpeg"].as_str().unwrap_or_default()) {
                Some(path) => l.set_playlist_cover(&item.key, Some(&path)),
                None => Ok(()),
            },
            ("smart", None) => l.delete_smart_playlist(&item.key),
            ("smart", Some(o)) => l.put_smart_playlist(&SmartPlaylist {
                id: item.key.clone(),
                name: text(o, "name"),
                rule: text(o, "rule"),
                min_play_count: o["min"].as_i64().unwrap_or(0),
                artist_filter: text(o, "artist"),
                created_at: o["created"].as_i64().unwrap_or_else(now_ms),
            }),
            ("plays", _) => self.apply_plays(item, v.as_ref(), device),
            ("pref", _) => l.put_pref(&item.key, v.as_ref()),
            ("nope", None) => l.set_nope(&item.key, None),
            ("nope", Some(o)) => l.set_nope(&item.key, Some((o["a"].as_str().unwrap_or_default(), o["at"].as_i64().unwrap_or_else(now_ms)))),
            _ => Ok(()), // "dl": a download chosen on another device is fetched only by an explicit click
        };
    }

    fn apply_plays(&self, item: &SyncItem, rows: Option<&Value>, device: &str) -> rusqlite::Result<()> {
        let Some((from, day)) = item.key.split_once('\n') else { return Ok(()) };
        let Ok(day) = day.parse::<i64>() else { return Ok(()) };
        if from == device {
            return Ok(());
        }
        self.library.delete_device_plays(from, day * DAY_MS, (day + 1) * DAY_MS)?;
        let plays: Vec<Play> = rows
            .and_then(Value::as_array)
            .into_iter()
            .flatten()
            .filter_map(|r| {
                Some(Play {
                    track_id: r[0].as_str()?.into(),
                    artist_key: r[1].as_str()?.into(),
                    started_at_ms: r[2].as_i64()?,
                    listened_ms: r[3].as_i64()?,
                    duration_ms: r[4].as_i64()?,
                    origin: r[5].as_str()?.into(),
                    restarted: r[6].as_bool()?,
                    device: Some(from.into()),
                })
            })
            .collect();
        self.library.add_plays(&plays)
    }

    fn save_cover(&self, playlist: &str, jpeg_b64: &str) -> Option<String> {
        let jpeg = un_b64(jpeg_b64).ok()?;
        let name: String = playlist.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-').collect();
        let path = self.covers.join(format!("{name}-{}.jpg", now_ms()));
        std::fs::create_dir_all(&self.covers).and_then(|()| std::fs::write(&path, jpeg)).ok()?;
        self.delete_cover(playlist);
        Some(path.to_string_lossy().into_owned())
    }

    fn delete_cover(&self, playlist: &str) {
        if let Some(old) = self.library.playlist(playlist).ok().flatten().and_then(|p| p.cover_path) {
            let _ = std::fs::remove_file(old);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn not_interested_travels_as_a_nope_item() {
        let a = LibraryState { library: Arc::new(Library::in_memory().unwrap()), covers: std::env::temp_dir() };
        a.library.set_nope("dQw4w9WgXcQ", Some(("rick astley", 1_000))).unwrap();
        let item = a.snapshot("pc", 2_000).into_iter().find(|i| i.kind == "nope").expect("a nope item");
        assert_eq!((item.key.as_str(), item.value.as_deref()), ("dQw4w9WgXcQ", Some(r#"{"at":1000,"a":"rick astley"}"#)));

        let b = LibraryState { library: Arc::new(Library::in_memory().unwrap()), covers: std::env::temp_dir() };
        b.apply(&item, "phone");
        assert_eq!(b.library.nopes(), vec![("dQw4w9WgXcQ".to_owned(), 1_000, "rick astley".to_owned())]);
        b.apply(&SyncItem { value: None, ..item }, "phone");
        assert!(b.library.nopes().is_empty());
    }
}
