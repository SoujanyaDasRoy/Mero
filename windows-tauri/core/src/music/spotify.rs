//! A Spotify playlist's titles and artists, and finding each on YouTube Music (ImportRepository.kt). Metadata only: no
//! Spotify audio is ever touched.

use std::future::Future;

use futures::{StreamExt, stream};
use serde_json::Value;

use super::models::Song;

const MAX_PAGES: usize = 10;
const MAX_TRACKS: usize = 500;
/// What Spotify's rules of February 2026 come to.
pub const WITHHELD: &str = "Spotify wouldn't hand over that playlist's songs. It no longer lets newer apps read playlists without their owner signing in.";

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

/// Reads every page of a playlist through `get`, which fetches one address.
pub async fn tracks<F: Future<Output = Result<Value, String>>>(id: &str, get: impl Fn(String) -> F) -> Result<Vec<Track>, String> {
    const API: &str = "https://api.spotify.com/";
    let mut next = Some(format!("{API}v1/playlists/{id}/tracks?limit=100&fields=next,items(track(name,artists(name)))"));
    let mut found = Vec::new();
    for _ in 0..MAX_PAGES {
        let Some(url) = next.take() else { break };
        let page = get(url).await?;
        for row in page["items"].as_array().into_iter().flatten() {
            // newer answers call it "item"
            let track = if row["track"].is_object() { &row["track"] } else { &row["item"] };
            let Some(title) = track["name"].as_str().filter(|t| !t.is_empty()) else { continue };
            found.push(Track { title: title.into(), artist: track["artists"][0]["name"].as_str().unwrap_or_default().into() });
        }
        next = page["next"].as_str().filter(|u| u.starts_with(API)).map(str::to_owned);
    }
    found.truncate(MAX_TRACKS);
    if found.is_empty() {
        return Err(WITHHELD.into());
    }
    Ok(found)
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

/// A sign-in as the app itself (no person's account).
pub async fn token(http: &reqwest::Client, id: &str, secret: &str) -> Result<String, String> {
    let answer = http.post("https://accounts.spotify.com/api/token").basic_auth(id, Some(secret)).header("content-type", "application/x-www-form-urlencoded").body("grant_type=client_credentials").send().await.map_err(offline)?;
    if !answer.status().is_success() {
        return Err("Spotify didn't accept that client id and secret.".into());
    }
    let body: Value = answer.json().await.map_err(offline)?;
    body["access_token"].as_str().map(str::to_owned).ok_or_else(|| "Spotify didn't answer as expected.".into())
}

pub async fn get(http: &reqwest::Client, token: &str, url: String) -> Result<Value, String> {
    let answer = http.get(url).bearer_auth(token).send().await.map_err(offline)?;
    match answer.status().as_u16() {
        200 => answer.json().await.map_err(offline),
        401 | 403 => Err(WITHHELD.into()),
        404 => Err("Spotify has no such playlist, or it is private.".into()),
        429 => Err("Spotify asked Mero to slow down. Try again in a little while.".into()),
        other => Err(format!("Spotify answered {other} for that playlist.")),
    }
}

fn offline(_: reqwest::Error) -> String {
    "Couldn't reach Spotify. Check your connection.".into()
}

#[cfg(test)]
mod tests {
    use std::cell::Cell;

    use serde_json::json;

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

    #[tokio::test]
    async fn pages_are_followed_and_stop_at_ten() {
        let asked = Cell::new(0);
        let got = tracks(ID, |_| {
            asked.set(asked.get() + 1);
            let n = asked.get();
            async move {
                Ok(json!({ "next": "https://api.spotify.com/v1/more", "items": [
                    { "track": { "name": format!("Song {n}"), "artists": [{ "name": "Ed" }, { "name": "Sia" }] } },
                    { "track": null }
                ] }))
            }
        })
        .await
        .unwrap();
        assert_eq!((asked.get(), got.len()), (10, 10));
        assert_eq!(got[0], Track { title: "Song 1".into(), artist: "Ed".into() });
    }

    #[tokio::test]
    async fn a_playlist_with_nothing_readable_says_why_and_a_next_page_elsewhere_is_not_followed() {
        assert_eq!(tracks(ID, |_| async { Ok(json!({ "name": "only metadata" })) }).await, Err(WITHHELD.into()));
        let asked = Cell::new(0);
        let got = tracks(ID, |_| {
            asked.set(asked.get() + 1);
            async { Ok(json!({ "next": "https://evil.example/steal", "items": [{ "item": { "name": "A", "artists": [] } }] })) }
        })
        .await
        .unwrap();
        assert_eq!((asked.get(), got.len()), (1, 1), "the token goes to Spotify only");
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
