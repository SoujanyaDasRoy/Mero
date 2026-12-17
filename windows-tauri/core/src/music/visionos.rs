//! YouTube's own player request, as its Vision Pro app makes it: the one client that gives plain audio addresses without running
//! any of YouTube's JavaScript (the client yt-dlp itself uses for that reason). No sign-in, no cookies.

use std::{future::IntoFuture, path::Path, sync::Mutex, time::Duration};

use reqwest::{Client, StatusCode, header::RANGE};
use serde_json::{Value, json};
use tokio::{io::AsyncWriteExt, time::timeout};

use super::fetch::FetchError;

const USER_AGENT: &str = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
/// Some connections go quiet for a minute or more. Nothing arriving for this long ends the try, and the next one is usually fine.
const QUIET: Duration = Duration::from_secs(6);
/// YouTube slows down anyone asking for more than this at once.
const PIECE: u64 = 10_000_000;

pub struct VisionOs {
    http: Client,
    /// The anonymous visitor YouTube last served. Kept while it works and dropped when refused. Measured 2026-12-17: one that works
    /// goes on working (240 of 240), about one new one in four is refused, and a refused one stays refused (0 of 120).
    visitor: Mutex<Option<String>>,
}

async fn within<T>(work: impl IntoFuture<Output = reqwest::Result<T>>) -> Result<T, FetchError> {
    match timeout(QUIET, work).await {
        Ok(Ok(v)) => Ok(v),
        Ok(Err(e)) if e.is_connect() => Err(FetchError::Network),
        Ok(Err(e)) => Err(FetchError::Extraction(e.without_url().to_string())), // the address must not end up in a log
        Err(_) => Err(FetchError::Extraction("the connection went quiet".into())),
    }
}

impl VisionOs {
    pub fn new() -> Self {
        Self { http: Client::builder().user_agent(USER_AGENT).build().expect("an HTTP client"), visitor: Mutex::new(None) }
    }

    /// One try.
    pub async fn fetch(&self, video_id: &str, to: &Path) -> Result<(), FetchError> {
        let known = self.visitor.lock().unwrap().take();
        let visitor = match known {
            Some(v) => v,
            None => self.new_visitor().await?,
        };
        self.fetch_as(&visitor, video_id, to).await?;
        *self.visitor.lock().unwrap() = Some(visitor); // only now: a refused one is never used again
        Ok(())
    }

    async fn new_visitor(&self) -> Result<String, FetchError> {
        let answer = within(self.http.get("https://www.youtube.com/sw.js_data").send()).await?;
        visitor_in(&within(answer.text()).await?).ok_or_else(|| FetchError::Extraction("no visitor id".into()))
    }

    async fn fetch_as(&self, visitor: &str, video_id: &str, to: &Path) -> Result<(), FetchError> {
        let body = json!({
            "videoId": video_id, "contentCheckOk": true, "racyCheckOk": true,
            "context": { "client": {
                "clientName": "VISIONOS", "clientVersion": "1.02", "deviceMake": "Apple", "deviceModel": "RealityDevice17,1", "osName": "visionOS",
                "osVersion": "26.5.23O471", "userAgent": USER_AGENT, "hl": "en", "timeZone": "UTC", "utcOffsetMinutes": 0, "visitorData": visitor,
            } },
        });
        let answer = self.http.post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").json(&body)
            .header("X-YouTube-Client-Name", "101").header("X-YouTube-Client-Version", "1.02")
            .header("X-Goog-Visitor-Id", visitor).header("Origin", "https://www.youtube.com").send();
        let (url, size) = best_audio(&within(within(answer).await?.json()).await?)?;
        self.download(&url, size, to).await
    }

    async fn download(&self, url: &str, size: u64, to: &Path) -> Result<(), FetchError> {
        let disk = |e: std::io::Error| FetchError::Extraction(format!("the song could not be saved: {e}"));
        let mut file = tokio::fs::File::create(to).await.map_err(disk)?;
        let mut got = 0;
        while got < size {
            let range = format!("bytes={got}-{}", (got + PIECE).min(size) - 1);
            let mut piece = within(self.http.get(url).header(RANGE, range).send()).await?;
            if piece.status() != StatusCode::PARTIAL_CONTENT {
                return Err(FetchError::Extraction(piece.status().to_string()));
            }
            let before = got;
            while let Some(bytes) = within(piece.chunk()).await? {
                file.write_all(&bytes).await.map_err(disk)?;
                got += bytes.len() as u64;
            }
            if got == before {
                return Err(FetchError::Extraction("the song stopped short".into()));
            }
        }
        file.flush().await.map_err(disk)
    }
}

/// The visitor id in YouTube's service-worker data: the first quoted string that begins "Cg" and is long enough to be one.
fn visitor_in(text: &str) -> Option<String> {
    text.split('"').find(|s| s.starts_with("Cg") && s.len() > 20).map(str::to_owned)
}

/// The best AAC, which every Windows PC decodes the same way: (address, bytes). Or YouTube's own reason why there is none.
fn best_audio(answer: &Value) -> Result<(String, u64), FetchError> {
    answer["streamingData"]["adaptiveFormats"].as_array().into_iter().flatten()
        .filter(|f| f["mimeType"].as_str().is_some_and(|m| m.starts_with("audio/mp4")))
        .filter_map(|f| Some((f["bitrate"].as_u64()?, f["url"].as_str()?.to_owned(), f["contentLength"].as_str()?.parse().ok()?)))
        .max_by_key(|f| f.0)
        .map(|(_, url, size)| (url, size))
        .ok_or_else(|| {
            let status = &answer["playabilityStatus"];
            let reason = status["reason"].as_str().unwrap_or("no audio offered").to_owned();
            // "Sign in to confirm you're not a bot" is about this visitor, not the song: the next one may be let through.
            if status["status"] == "LOGIN_REQUIRED" { FetchError::Extraction(reason) } else { FetchError::Unavailable(reason) }
        })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_best_aac_wins_over_a_higher_opus() {
        let f = |mime: &str, bitrate: u64| json!({ "mimeType": mime, "bitrate": bitrate, "url": format!("u{bitrate}"), "contentLength": "7" });
        let answer = json!({ "streamingData": { "adaptiveFormats": [f("audio/webm; codecs=\"opus\"", 160), f("audio/mp4; codecs=\"mp4a.40.5\"", 48), f("audio/mp4; codecs=\"mp4a.40.2\"", 128), f("video/mp4", 900)] } });
        assert_eq!(best_audio(&answer), Ok(("u128".into(), 7)));
    }

    #[test]
    fn a_song_that_cannot_be_had_says_why() {
        assert_eq!(best_audio(&json!({ "playabilityStatus": { "status": "ERROR", "reason": "Video unavailable" } })), Err(FetchError::Unavailable("Video unavailable".into())));
        assert_eq!(best_audio(&json!({ "playabilityStatus": { "status": "LOGIN_REQUIRED", "reason": "Sign in" } })), Err(FetchError::Extraction("Sign in".into())));
        assert!(best_audio(&json!({ "streamingData": { "adaptiveFormats": [{ "mimeType": "audio/mp4", "bitrate": 1, "signatureCipher": "x" }] } })).is_err());
    }

    #[test]
    fn the_visitor_id_is_found() {
        assert_eq!(visitor_in(r#")]}'[["yt.sw.adr",null,[[["Cg","en"],"CgtABCDEFGHIJKLMNOP%3D%3D",1]]]]"#).as_deref(), Some("CgtABCDEFGHIJKLMNOP%3D%3D"));
        assert_eq!(visitor_in("<html>"), None);
    }
}
