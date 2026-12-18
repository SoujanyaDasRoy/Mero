//! A playlist as a `.mero` file, the same file the phone writes and reads.

use std::collections::HashSet;

use serde_json::{Map, Value, json};

use crate::{
    data::local_songs::is_local,
    music::{fetch::is_video_id, models::Song},
};

pub const EXTENSION: &str = "mero";
const MAX_SONGS: usize = 2_000;
const MAX_TEXT: usize = 300;

#[derive(Debug, Clone, PartialEq)]
pub struct SharedPlaylist {
    pub name: String,
    pub description: Option<String>,
    pub songs: Vec<Song>,
}

pub fn encode(name: &str, description: Option<&str>, songs: &[Song]) -> String {
    let songs: Vec<Value> = songs.iter().filter(|s| !is_local(&s.id) && is_video_id(&s.id)).map(|s| {
        let mut o = Map::new();
        o.insert("id".into(), s.id.clone().into());
        o.insert("title".into(), s.title.clone().into());
        o.insert("artist".into(), s.artist.clone().into());
        if !s.album.is_empty() {
            o.insert("album".into(), s.album.clone().into());
        }
        if s.duration_sec > 0 {
            o.insert("durationSec".into(), s.duration_sec.into());
        }
        if let Some(art) = &s.thumbnail_url {
            o.insert("thumbnailUrl".into(), art.clone().into());
        }
        Value::Object(o)
    })
    .collect();
    let mut root = json!({ "mero": "playlist", "version": 1, "name": name, "songs": songs });
    if let Some(d) = description.filter(|d| !d.trim().is_empty()) {
        root["description"] = d.into();
    }
    root.to_string()
}

/// None for anything that is not a playlist this version of Mero understands.
pub fn decode(text: &str) -> Option<SharedPlaylist> {
    let root: Value = serde_json::from_str(text).ok()?;
    let text_of = |v: &Value, key: &str| -> Option<String> {
        let t: String = v.get(key)?.as_str()?.trim().chars().take(MAX_TEXT).collect();
        (!t.is_empty()).then_some(t)
    };
    if root["mero"].as_str() != Some("playlist") || root["version"].as_i64()? > 1 {
        return None;
    }
    let mut seen = HashSet::new();
    let songs = root["songs"].as_array()?.iter().take(MAX_SONGS).filter_map(|o| {
        let id = text_of(o, "id").filter(|i| is_video_id(i))?;
        Some(Song {
            title: text_of(o, "title")?,
            artist: text_of(o, "artist").unwrap_or_default(),
            album: text_of(o, "album").unwrap_or_default(),
            duration_sec: o["durationSec"].as_i64().unwrap_or(0).clamp(0, 24 * 3600) as u32,
            thumbnail_url: text_of(o, "thumbnailUrl").filter(|u| u.starts_with("https://")),
            id,
        })
    })
    .filter(|s| seen.insert(s.id.clone()))
    .collect();
    Some(SharedPlaylist { name: text_of(&root, "name")?, description: text_of(&root, "description"), songs })
}

pub fn file_name(playlist: &str) -> String {
    let safe: String = playlist.trim().chars().filter(|c| c.is_alphanumeric() || " _.-".contains(*c)).collect();
    let safe: String = safe.trim().chars().take(60).collect();
    format!("{}.{EXTENSION}", if safe.is_empty() { "Mero playlist" } else { &safe })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(id: &str) -> Song {
        Song { id: id.into(), title: "T".into(), artist: "A".into(), album: "Al".into(), duration_sec: 90, thumbnail_url: Some("https://x/t.jpg".into()) }
    }

    #[test]
    fn a_file_reads_back_as_written_without_local_songs() {
        let text = encode("Road trip", Some("for friends"), &[song("aaaaaaaaaaa"), song("local-12345")]);
        let back = decode(&text).unwrap();
        assert_eq!(back, SharedPlaylist { name: "Road trip".into(), description: Some("for friends".into()), songs: vec![song("aaaaaaaaaaa")] });
        let v: Value = serde_json::from_str(&text).unwrap();
        assert_eq!((v["mero"].as_str(), v["version"].as_i64()), (Some("playlist"), Some(1)));
    }

    #[test]
    fn other_files_and_newer_versions_are_refused() {
        for no in ["", "{}", r#"{"mero":"playlist","version":2,"name":"x","songs":[]}"#, r#"{"mero":"backup","version":1,"name":"x","songs":[]}"#, r#"{"mero":"playlist","version":1,"name":" ","songs":[]}"#] {
            assert_eq!(decode(no), None, "{no}");
        }
    }

    #[test]
    fn untrusted_values_are_cut_down_to_size() {
        let songs: Vec<Value> = (0..2_100).map(|i| json!({ "id": format!("{i:011}"), "title": "t", "thumbnailUrl": "http://x/t.jpg" }))
            .chain([json!({ "id": "short", "title": "t" })]).collect();
        let mut all = vec![json!({ "id": "short", "title": "t" })];
        all.extend(songs);
        let back = decode(&json!({ "mero": "playlist", "version": 1, "name": "n".repeat(400), "songs": all }).to_string()).unwrap();
        assert_eq!(back.name.len(), 300);
        assert_eq!(back.songs.len(), 1_999); // the first 2000 entries are read, and one of them has no real id
        assert!(back.songs.iter().all(|s| s.thumbnail_url.is_none() && s.id.len() == 11));
    }

    #[test]
    fn file_names_are_safe() {
        assert_eq!(file_name("AC/DC: live"), "ACDC live.mero");
        assert_eq!(file_name("  ??? "), "Mero playlist.mero");
    }
}
