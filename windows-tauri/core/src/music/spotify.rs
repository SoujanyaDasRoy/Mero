//! A Spotify playlist's titles and artists, and finding each on YouTube Music (ImportRepository.kt). Metadata only: no
//! Spotify audio is ever touched.
//!
//! Since February 2026 Spotify's Web API hands a newer app nothing of someone else's playlist, so there is no key to ask
//! for. What a person can always see is the page Spotify serves for embedding a playlist on a website; its titles and
//! artists are read from that, with no account. It shows the first 100 songs of a longer playlist (`SHOWN`).

use std::future::Future;

use futures::{StreamExt, stream};
use serde_json::Value;

use super::models::Song;

/// How many songs Spotify's public page lists, however long the playlist is.
pub const SHOWN: usize = 100;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Track {
    pub title: String,
    pub artist: String,
}

/// The id in a playlist's web address, its `spotify:playlist:` form, or on its own.
pub fn playlist_id(input: &str) -> Option<String> {
    let input = input.trim();
    let id = match input.strip_prefix("spotify:playlist:") {
        Some(rest) => rest,
        None if input.contains('/') => {
            let after = input.split_once("open.spotify.com/")?.1.split_once("playlist/")?.1;
            after.split(['?', '#', '/']).next()?
        }
        None => input,
    };
    (id.len() == 22 && id.chars().all(|c| c.is_ascii_alphanumeric())).then(|| id.to_owned())
}

/// The playlist's name and songs from the embed page's text, or None if the page holds none (a private or missing
/// playlist, or Spotify changed the page). Only the first artist is kept: it is what finds the song again.
pub fn embed_tracks(html: &str) -> Option<(String, Vec<Track>)> {
    let json = html.split_once(r#"<script id="__NEXT_DATA__" type="application/json">"#)?.1.split_once("</script>")?.0;
    let page: Value = serde_json::from_str(json).ok()?;
    let playlist = &page["props"]["pageProps"]["state"]["data"]["entity"];
    // ponytail: "Tyler, The Creator" is cut to "Tyler"; the search still finds the song. Add if matches suffer.
    let found: Vec<Track> = playlist["trackList"]
        .as_array()?
        .iter()
        .filter_map(|t| {
            let title = t["title"].as_str().filter(|t| !t.is_empty())?;
            Some(Track { title: title.into(), artist: t["subtitle"].as_str().unwrap_or_default().split(',').next().unwrap_or_default().trim().into() })
        })
        .collect();
    (!found.is_empty()).then(|| (playlist["name"].as_str().unwrap_or("Spotify playlist").to_owned(), found))
}

/// Reads a public playlist from Spotify's embed page.
pub async fn playlist(http: &reqwest::Client, id: &str) -> Result<(String, Vec<Track>), String> {
    let answer = http.get(format!("https://open.spotify.com/embed/playlist/{id}")).header("user-agent", "Mozilla/5.0").send().await.map_err(offline)?;
    match answer.status().as_u16() {
        200 => {}
        404 => return Err("Spotify has no such playlist, or it is private.".into()),
        429 => return Err("Spotify asked Mero to slow down. Try again in a little while.".into()),
        other => return Err(format!("Spotify answered {other} for that playlist.")),
    }
    let html = answer.text().await.map_err(offline)?;
    embed_tracks(&html).ok_or_else(|| "Mero couldn't read that playlist. It may be private, empty, or Spotify changed its page.".into())
}

/// Each track's first hit from `search`, four at a time, in the playlist's order; and the ones with none.
pub async fn matched<F: Future<Output = Option<Song>>>(tracks: &[Track], search: impl Fn(String) -> F, progress: impl Fn(usize)) -> (Vec<Song>, Vec<String>) {
    let search = &search;
    let mut hits = stream::iter(tracks.to_vec()).map(|t| async move { let hit = search(format!("{} {}", t.title, t.artist)).await; (t, hit) }).buffered(4);
    let (mut found, mut missing, mut done) = (Vec::<Song>::new(), Vec::new(), 0);
    while let Some((track, hit)) = hits.next().await {
        match hit {
            Some(song) if !found.iter().any(|s| s.id == song.id) => found.push(song),
            Some(_) => {}
            None => missing.push(format!("{} — {}", track.title, track.artist)),
        }
        done += 1;
        progress(done);
    }
    (found, missing)
}

pub fn client() -> reqwest::Client {
    reqwest::Client::new()
}

fn offline(_: reqwest::Error) -> String {
    "Couldn't reach Spotify. Check your connection.".into()
}

#[cfg(test)]
mod tests {
    use std::cell::Cell;

    use super::*;

    const ID: &str = "37i9dQZF1DXcBWIGoYBM5M";

    #[test]
    fn a_playlist_is_known_by_its_address_in_any_form() {
        for given in [ID.to_owned(), format!(" https://open.spotify.com/playlist/{ID}?si=abc "), format!("https://open.spotify.com/intl-de/playlist/{ID}"), format!("spotify:playlist:{ID}")] {
            assert_eq!(playlist_id(&given).as_deref(), Some(ID), "{given}");
        }
        for not in ["", "gym songs", "https://open.spotify.com/album/37i9dQZF1DXcBWIGoYBM5M", "https://open.spotify.com/playlist/short", "https://youtube.com/playlist?list=PL1234567890"] {
            assert_eq!(playlist_id(not), None, "{not}");
        }
    }

    #[test]
    fn the_embed_page_gives_the_name_and_each_songs_first_artist() {
        let page = include_str!("../../../../docs/import-vectors/spotify-embed.html");
        let (name, found) = embed_tracks(page).expect("tracks");
        assert_eq!(name, "Today’s Top Hits");
        let got: Vec<(&str, &str)> = found.iter().map(|t| (&*t.title, &*t.artist)).collect();
        assert_eq!(got, [("Stop The Wedding!", "Ashe"), ("Housewife", "Tate McRae"), ("BbY WOW", "KAROL G"), ("No Artist", "")]);
        assert_eq!(embed_tracks("<html>nothing here</html>"), None);
        assert_eq!(embed_tracks(r#"<script id="__NEXT_DATA__" type="application/json">{"props":{}}</script>"#), None);
    }

    #[tokio::test]
    async fn found_and_missing_are_told_apart_in_order() {
        let list: Vec<Track> = ["a", "nothing", "c", "a"].iter().map(|t| Track { title: (*t).into(), artist: "x".into() }).collect();
        let done = Cell::new(0);
        let (found, missing) = matched(
            &list,
            |q| async move { (!q.starts_with("nothing")).then(|| Song { id: q.split(' ').next().unwrap().into(), title: q.clone(), artist: String::new(), album: String::new(), duration_sec: 0, thumbnail_url: None }) },
            |n| done.set(n),
        )
        .await;
        assert_eq!(found.iter().map(|s| &*s.id).collect::<Vec<_>>(), ["a", "c"], "the same hit is added once");
        assert_eq!(missing, ["nothing — x"]);
        assert_eq!(done.get(), 4);
    }
}
