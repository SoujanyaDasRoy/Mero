//! Playlists shared as a link: the short meroapp.pages.dev/p/<code> (kept 30 days) and the older one that carries every
//! song in the address. The phone's ShareLink and ShareApi.

use std::time::Duration;

use base64::prelude::*;
use reqwest::{Client, StatusCode, Url};
use serde::Deserialize;
use serde_json::json;

use crate::{data::local_songs::is_local, music::fetch::is_video_id};

/// The most songs a short link holds, and the most the old long one does.
pub const MAX_SONGS: usize = 500;
const MAX_LONG: usize = 150;
const MAX_NAME: usize = 80;
/// The site takes 200 KiB.
const MAX_COVER: usize = 200 * 1024;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SharedLink {
    Short(String),
    Long { name: String, ids: Vec<String> },
}

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum ShareError {
    #[error("That link has expired.")]
    Expired,
    #[error("Couldn't reach Mero's share site. Check your connection.")]
    Network,
    #[error("There are no YouTube songs here to share.")]
    Empty,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct RemotePlaylist {
    pub name: String,
    pub ids: Vec<String>,
    #[serde(default)]
    pub cover: bool,
}

pub fn parse_shared(text: &str) -> Option<SharedLink> {
    let url = Url::parse(text.trim()).ok()?;
    let host = url.host_str().unwrap_or_default().to_lowercase();
    let segments: Vec<&str> = url.path_segments().map(|s| s.filter(|p| !p.is_empty()).collect()).unwrap_or_default();
    let code = |c: &&str| c.len() == 8 && c.chars().all(|c| c.is_ascii_alphanumeric());
    match (url.scheme(), &*host, &segments[..]) {
        ("https", "meroapp.pages.dev", ["p", c]) | ("mero", "p", [c]) if code(c) => Some(SharedLink::Short((*c).into())),
        ("https", "soujanyadasroy.github.io", ["playlist"]) => {
            let query = |key: &str| url.query_pairs().find(|(k, _)| k == key).map(|(_, v)| v.into_owned());
            let packed = query("s").filter(|s| !s.is_empty() && s.len() % 11 == 0 && s.len() <= 11 * MAX_LONG && s.is_ascii())?;
            let ids: Vec<String> = packed.as_bytes().chunks(11).map(|c| String::from_utf8_lossy(c).into_owned()).collect();
            if !ids.iter().all(|i| is_video_id(i)) {
                return None;
            }
            let name: String = query("n").unwrap_or_default().trim().chars().take(MAX_NAME).collect();
            Some(SharedLink::Long { name: if name.is_empty() { "Shared playlist".into() } else { name }, ids: once_each(ids) })
        }
        _ => None,
    }
}

pub struct Shares {
    http: Client,
    pub site: String,
}

impl Shares {
    pub fn new(site: String) -> Self {
        Self { http: Client::builder().timeout(Duration::from_secs(20)).build().expect("a client"), site }
    }

    pub async fn fetch(&self, code: &str) -> Result<RemotePlaylist, ShareError> {
        let res = self.http.get(format!("{}/api/p/{code}", self.site)).send().await.map_err(|_| ShareError::Network)?;
        match res.status() {
            StatusCode::NOT_FOUND => return Err(ShareError::Expired),
            s if !s.is_success() => return Err(ShareError::Network),
            _ => {}
        }
        let mut list: RemotePlaylist = res.json().await.map_err(|_| ShareError::Network)?;
        list.name = list.name.trim().chars().take(MAX_NAME).collect();
        list.ids.retain(|i| is_video_id(i));
        list.ids.truncate(MAX_SONGS);
        Ok(list)
    }

    pub async fn cover(&self, code: &str) -> Option<Vec<u8>> {
        let res = self.http.get(format!("{}/c/{code}.jpg", self.site)).send().await.ok()?.error_for_status().ok()?;
        res.bytes().await.ok().map(|b| b.to_vec()).filter(|b| b.len() <= MAX_COVER)
    }

    /// Puts a playlist on the share site; the link to give friends. A cover the site would refuse is left out.
    pub async fn publish(&self, name: &str, ids: &[String], cover: Option<&[u8]>) -> Result<String, ShareError> {
        let ids: Vec<&String> = shareable(ids).into_iter().take(MAX_SONGS).collect();
        if ids.is_empty() {
            return Err(ShareError::Empty);
        }
        let name: String = name.trim().chars().take(MAX_NAME).collect();
        let mut body = json!({ "name": if name.is_empty() { "Shared playlist" } else { &name }, "ids": ids });
        if let Some(jpeg) = cover.filter(|c| c.len() <= MAX_COVER && c.starts_with(&[0xff, 0xd8, 0xff])) {
            body["cover"] = BASE64_STANDARD.encode(jpeg).into();
        }
        #[derive(Deserialize)]
        struct Made {
            code: String,
        }
        let res = self.http.post(format!("{}/api/p", self.site)).json(&body).send().await.map_err(|_| ShareError::Network)?;
        let made: Made = res.error_for_status().map_err(|_| ShareError::Network)?.json().await.map_err(|_| ShareError::Network)?;
        Ok(format!("{}/p/{}", self.site, made.code))
    }
}

/// Only real YouTube songs, each once: what a link can carry.
fn shareable(ids: &[String]) -> Vec<&String> {
    let mut seen = std::collections::HashSet::new();
    ids.iter().filter(|i| !is_local(i) && is_video_id(i) && seen.insert(i.as_str())).collect()
}

fn once_each(ids: Vec<String>) -> Vec<String> {
    let mut seen = std::collections::HashSet::new();
    ids.into_iter().filter(|i| seen.insert(i.clone())).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};

    #[test]
    fn short_links_are_eight_letters_on_meros_own_site() {
        assert_eq!(parse_shared(" https://meroapp.pages.dev/p/Ab12Cd34 "), Some(SharedLink::Short("Ab12Cd34".into())));
        assert_eq!(parse_shared("mero://p/Ab12Cd34"), Some(SharedLink::Short("Ab12Cd34".into())));
        for no in ["http://meroapp.pages.dev/p/Ab12Cd34", "https://example.com/p/Ab12Cd34", "https://meroapp.pages.dev/p/Ab12Cd3", "https://meroapp.pages.dev/g/Ab12Cd34", "hello"] {
            assert_eq!(parse_shared(no), None, "{no}");
        }
    }

    #[test]
    fn long_links_carry_every_song() {
        let link = "https://soujanyadasroy.github.io/playlist/?n=Road%20trip&s=aaaaaaaaaaabbbbbbbbbbb";
        assert_eq!(parse_shared(link), Some(SharedLink::Long { name: "Road trip".into(), ids: vec!["aaaaaaaaaaa".into(), "bbbbbbbbbbb".into()] }));
        assert_eq!(parse_shared("https://soujanyadasroy.github.io/playlist/?s=aaaaaaaaaaa"), Some(SharedLink::Long { name: "Shared playlist".into(), ids: vec!["aaaaaaaaaaa".into()] }));
        assert_eq!(parse_shared("https://soujanyadasroy.github.io/playlist/?n=x&s=aaaaaaaaaaaa"), None);
        assert_eq!(parse_shared(&format!("https://soujanyadasroy.github.io/playlist/?s={}", "a".repeat(11 * 151))), None);
    }

    #[test]
    fn a_link_carries_youtube_songs_once() {
        let ids: Vec<String> = ["aaaaaaaaaaa", "local-12345", "aaaaaaaaaaa", "bbbbbbbbbbb"].map(String::from).to_vec();
        assert_eq!(shareable(&ids), [&ids[0], &ids[3]]);
    }

    fn site_answering(response: &'static str) -> String {
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let site = format!("http://{}", server.local_addr().unwrap());
        std::thread::spawn(move || {
            let (mut c, _) = server.accept().unwrap();
            let _ = c.read(&mut [0; 4096]);
            let _ = c.write_all(response.as_bytes());
        });
        site
    }

    #[tokio::test]
    async fn a_gone_link_says_it_expired() {
        let site = site_answering("HTTP/1.1 404 Not Found\r\ncontent-length: 0\r\nconnection: close\r\n\r\n");
        assert_eq!(Shares::new(site).fetch("Ab12Cd34").await, Err(ShareError::Expired));
    }

    #[tokio::test]
    async fn a_fetched_playlist_keeps_only_real_songs() {
        let site = site_answering("HTTP/1.1 200 OK\r\nconnection: close\r\n\r\n{\"name\":\" Gym \",\"ids\":[\"aaaaaaaaaaa\",\"bad\"],\"cover\":true}");
        assert_eq!(Shares::new(site).fetch("Ab12Cd34").await, Ok(RemotePlaylist { name: "Gym".into(), ids: vec!["aaaaaaaaaaa".into()], cover: true }));
    }
}
