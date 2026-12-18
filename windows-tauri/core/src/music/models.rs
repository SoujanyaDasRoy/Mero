use std::sync::LazyLock;

use regex_lite::Regex;
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Song {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_sec: u32,
    pub thumbnail_url: Option<String>,
}

impl Song {
    /// The artist a song is filed under: the first one named, in small letters (the phone's primaryArtist).
    pub fn artist_key(&self) -> String {
        let end = [",", "&", " x ", " feat", " ft."].iter().filter_map(|by| self.artist.find(by)).min().unwrap_or(self.artist.len());
        self.artist[..end].trim().to_lowercase()
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ItemKind {
    Song,
    Album,
    Artist,
    Playlist,
}

/// One row of any list: a song, album, artist or playlist, with the id its page opens with.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SearchItem {
    pub kind: ItemKind,
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
    pub song: Option<Song>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Shelf {
    pub title: String,
    pub items: Vec<SearchItem>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ArtistPage {
    pub id: String,
    pub name: String,
    pub description: Option<String>,
    pub subscribers: Option<String>,
    pub thumbnail_url: Option<String>,
    pub top_songs: Vec<Song>,
    pub shelves: Vec<Shelf>,
}

/// An album or a playlist: a header and its songs in order.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CollectionPage {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
    pub songs: Vec<Song>,
}

/// One page of search results, and where the next one is (none on the last).
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SearchPage {
    pub items: Vec<SearchItem>,
    pub continuation: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct RadioPage {
    pub songs: Vec<Song>,
    pub continuation: Option<String>,
}

/// Googleusercontent art carries its size in the address ("=w60-h60-l90-rj"); ask for a square of `px`. Other addresses are left alone.
pub fn artwork(url: &str, px: u32) -> String {
    static SIZED: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"=w\d+-h\d+[^/]*$").unwrap());
    SIZED.replace(url, format!("=w{px}-h{px}-l90-rj")).into_owned()
}
