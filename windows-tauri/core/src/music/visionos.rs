//! YouTube's own player request, as its Vision Pro app makes it: the one client that gives plain audio addresses without running
//! any of YouTube's JavaScript (the client yt-dlp itself uses for that reason). No sign-in, no cookies.

use super::fetch::{Quality, Want};
use std::{future::IntoFuture, path::Path, sync::Mutex, time::Duration};

use reqwest::{Client, RequestBuilder, Response, StatusCode, header::RANGE};
use serde_json::{Value, json};
use tokio::{io::{AsyncSeekExt, AsyncWriteExt}, time::timeout};

use super::fetch::{FetchError, ask_again};
use crate::playback::growing::Progress;

const USER_AGENT: &str = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
/// Some connections go quiet for a minute or more. Nothing arriving for this long ends the try, and the next one is usually fine.
const QUIET: Duration = Duration::from_secs(6);
/// Answers begin within a second. After this long the same is asked again on another connection, without giving up on the first.
const ASK_AGAIN_AFTER: Duration = Duration::from_secs(2);
/// The same in the middle of a song, where carrying on elsewhere costs next to nothing.
const STALLED: Duration = Duration::from_secs(3);
/// YouTube slows down anyone asking for more than this at once.
const PIECE: u64 = 10_000_000;

pub struct VisionOs {
    http: Client,
    /// The anonymous visitor YouTube last served. Kept while it works and dropped when refused. Measured 2026-12-17: one that works
    /// goes on working (240 of 240), about one new one in four is refused, and a refused one stays refused (0 of 120).
    visitor: Mutex<Option<String>>,
}

fn disk(e: std::io::Error) -> FetchError {
    FetchError::Extraction(format!("the song could not be saved: {e}"))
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
        // HTTP/1, so that trying again means another connection. With HTTP/2 every try shared the one that had gone silent, and a
        // song took a minute (measured 2026-12-26). One idle connection at most: a silence kills those too, and with four of them every try got a dead
        // one (21 s).
        Self { http: Client::builder().user_agent(USER_AGENT).http1_only().pool_max_idle_per_host(1).build().expect("an HTTP client"), visitor: Mutex::new(None) }
    }

    async fn answer(&self, question: impl Fn() -> RequestBuilder) -> Result<Response, FetchError> {
        ask_again(ASK_AGAIN_AFTER, || within(question().send())).await
    }

    /// The same for a short answer, read to its end: a connection can also go silent half-way through one.
    async fn words(&self, question: impl Fn() -> RequestBuilder) -> Result<String, FetchError> {
        ask_again(ASK_AGAIN_AFTER, || async { within(within(question().send()).await?.text()).await }).await
    }

    /// One try. It carries on from what an earlier one left at `to`, which `progress` counts.
    pub async fn fetch(&self, video_id: &str, to: &Path, want: Want, progress: &Progress) -> Result<(), FetchError> {
        let known = self.visitor.lock().unwrap().take();
        let visitor = match known {
            Some(v) => v,
            None => self.new_visitor().await?,
        };
        self.fetch_as(&visitor, video_id, to, want, progress).await?;
        *self.visitor.lock().unwrap() = Some(visitor); // only now: a refused one is never used again
        Ok(())
    }

    async fn new_visitor(&self) -> Result<String, FetchError> {
        visitor_in(&self.words(|| self.http.get("https://www.youtube.com/sw.js_data")).await?).ok_or_else(|| FetchError::Extraction("no visitor id".into()))
    }

    async fn fetch_as(&self, visitor: &str, video_id: &str, to: &Path, want: Want, progress: &Progress) -> Result<(), FetchError> {
        let body = json!({
            "videoId": video_id, "contentCheckOk": true, "racyCheckOk": true,
            "context": { "client": {
                "clientName": "VISIONOS", "clientVersion": "1.02", "deviceMake": "Apple", "deviceModel": "RealityDevice17,1", "osName": "visionOS",
                "osVersion": "26.5.23O471", "userAgent": USER_AGENT, "hl": "en", "timeZone": "UTC", "utcOffsetMinutes": 0, "visitorData": visitor,
            } },
        });
        let answer = self.words(|| self.http.post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").json(&body)
            .header("X-YouTube-Client-Name", "101").header("X-YouTube-Client-Version", "1.02")
            .header("X-Goog-Visitor-Id", visitor).header("Origin", "https://www.youtube.com")).await?;
        let (url, size) = best_audio(&serde_json::from_str(&answer).map_err(|e| FetchError::Extraction(e.to_string()))?, want)?;
        self.download(&url, size, to, progress).await
    }

    async fn download(&self, url: &str, size: u64, to: &Path, progress: &Progress) -> Result<(), FetchError> {
        let got = progress.written();
        let mut file = tokio::fs::OpenOptions::new().create(true).write(true).truncate(got == 0).open(to).await.map_err(disk)?;
        if got == 0 {
            progress.set_total(size);
        } else if progress.total() != size || file.metadata().await.map_err(disk)?.len() != got {
            return Err(FetchError::Extraction("the rest is of another file".into()));
        }
        file.seek(std::io::SeekFrom::Start(got)).await.map_err(disk)?;
        let came = self.pieces(url, got, size, &mut file, progress).await;
        file.flush().await.map_err(disk)?; // even when it broke off: the next try carries on from here
        came
    }

    async fn pieces(&self, url: &str, mut got: u64, size: u64, file: &mut tokio::fs::File, progress: &Progress) -> Result<(), FetchError> {
        while got < size {
            let range = format!("bytes={got}-{}", (got + PIECE).min(size) - 1);
            let mut piece = self.answer(|| self.http.get(url).header(RANGE, &range)).await?;
            if piece.status() != StatusCode::PARTIAL_CONTENT {
                return Err(FetchError::Extraction(piece.status().to_string()));
            }
            let before = got;
            // when it goes silent, the rest is asked for on another connection, as long as this one brought something
            while let Ok(bytes) = timeout(STALLED, piece.chunk()).await {
                let Some(bytes) = bytes.map_err(|e| FetchError::Extraction(e.without_url().to_string()))? else { break };
                file.write_all(&bytes).await.map_err(disk)?;
                got += bytes.len() as u64;
                progress.wrote(bytes.len() as u64);
            }
            if got == before {
                return Err(FetchError::Extraction("the song stopped short".into()));
            }
        }
        Ok(())
    }
}

/// The visitor id in YouTube's service-worker data: the first quoted string that begins "Cg" and is long enough to be one.
fn visitor_in(text: &str) -> Option<String> {
    text.split('"').find(|s| s.starts_with("Cg") && s.len() > 20).map(str::to_owned)
}

/// The file asked for, as the phone chooses it (FormatSelection.kt): the wanted codec's own size for the quality, else that
/// codec's best, else anything that is audio. (address, bytes), or YouTube's own reason why there is none.
fn best_audio(answer: &Value, want: Want) -> Result<(String, u64), FetchError> {
    let preferred = match want.quality {
        Quality::High => 251,
        Quality::Medium => 250,
        Quality::Low => 249,
    };
    let codec = |mime: &str| if want.opus { mime.starts_with("audio/webm") } else { mime.starts_with("audio/mp4") };
    answer["streamingData"]["adaptiveFormats"].as_array().into_iter().flatten()
        .filter_map(|f| {
            let mime = f["mimeType"].as_str().filter(|m| m.starts_with("audio/"))?;
            let rank = (codec(mime), f["itag"].as_u64() == Some(preferred), f["bitrate"].as_u64()?);
            Some((rank, f["url"].as_str()?.to_owned(), f["contentLength"].as_str()?.parse().ok()?))
        })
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
        assert_eq!(best_audio(&answer, Want::default()), Ok(("u128".into(), 7)));
    }

    #[test]
    fn the_codec_and_quality_asked_for_are_chosen_and_missing_ones_fall_back() {
        let f = |itag: u64, mime: &str, bitrate: u64| json!({ "itag": itag, "mimeType": mime, "bitrate": bitrate, "url": format!("u{itag}"), "contentLength": "7" });
        let all = |formats: Vec<Value>| json!({ "streamingData": { "adaptiveFormats": formats } });
        let both = all(vec![f(249, "audio/webm", 50), f(250, "audio/webm", 70), f(251, "audio/webm", 160), f(139, "audio/mp4", 48), f(140, "audio/mp4", 128)]);
        let pick = |a: &Value, codec, quality| best_audio(a, Want::from_words(Some(codec), Some(quality))).unwrap().0;
        assert_eq!([pick(&both, "opus", "high"), pick(&both, "opus", "medium"), pick(&both, "opus", "low"), pick(&both, "aac", "low")], ["u251", "u250", "u249", "u140"]);
        assert_eq!(pick(&all(vec![f(140, "audio/mp4", 128)]), "opus", "high"), "u140", "no Opus: the AAC there is");
        assert_eq!(pick(&all(vec![f(251, "audio/webm", 160)]), "aac", "high"), "u251");
    }

    #[test]
    fn a_song_that_cannot_be_had_says_why() {
        assert_eq!(best_audio(&json!({ "playabilityStatus": { "status": "ERROR", "reason": "Video unavailable" } }), Want::default()), Err(FetchError::Unavailable("Video unavailable".into())));
        assert_eq!(best_audio(&json!({ "playabilityStatus": { "status": "LOGIN_REQUIRED", "reason": "Sign in" } }), Want::default()), Err(FetchError::Extraction("Sign in".into())));
        assert!(best_audio(&json!({ "streamingData": { "adaptiveFormats": [{ "mimeType": "audio/mp4", "bitrate": 1, "signatureCipher": "x" }] } }), Want::default()).is_err());
    }

    #[tokio::test]
    async fn a_download_that_breaks_off_carries_on_from_there() {
        use std::io::{Read, Write};
        let song: Vec<u8> = (0..200_000u32).map(|n| (n % 251) as u8).collect();
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", server.local_addr().unwrap());
        let whole = song.clone();
        // the first answer breaks off after 70,000 bytes; the second gives what was asked for
        let asked = std::thread::spawn(move || {
            [70_000, usize::MAX].map(|most| {
                let (mut to, _) = server.accept().unwrap();
                let mut buf = [0; 4096];
                let n = to.read(&mut buf).unwrap();
                let head = String::from_utf8_lossy(&buf[..n]).to_lowercase();
                let from: usize = head.split("bytes=").nth(1).unwrap().split('-').next().unwrap().parse().unwrap();
                let rest = &whole[from..];
                write!(to, "HTTP/1.1 206 Partial Content\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", rest.len()).unwrap();
                to.write_all(&rest[..rest.len().min(most)]).unwrap();
                from
            })
        });
        let dir = tempfile::tempdir().unwrap();
        let (to, progress) = (dir.path().join("a.part"), Progress::default());
        let v = VisionOs { http: Client::builder().no_proxy().build().unwrap(), visitor: Mutex::new(None) };
        assert!(v.download(&url, 200_000, &to, &progress).await.is_err());
        assert_eq!(progress.written(), std::fs::metadata(&to).unwrap().len());
        v.download(&url, 200_000, &to, &progress).await.unwrap();
        assert!(std::fs::read(&to).unwrap() == song, "the two halves do not make the song");
        assert_eq!(asked.join().unwrap(), [0, 70_000]);
        assert!(v.download(&url, 300_000, &to, &progress).await.is_err(), "another file must not be joined on to this one");
    }

    /// A server whose first connection never answers; later ones answer "hello".
    fn silent_at_first() -> String {
        use std::io::{Read, Write};
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let at = format!("http://{}", server.local_addr().unwrap());
        std::thread::spawn(move || {
            let mut silent = Vec::new();
            for (n, to) in server.incoming().enumerate() {
                let mut to = to.unwrap();
                if n == 0 {
                    silent.push(to); // held open, saying nothing
                    continue;
                }
                let _ = to.read(&mut [0; 4096]);
                let _ = to.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello");
            }
        });
        at
    }

    #[tokio::test]
    async fn a_connection_that_says_nothing_is_not_waited_out() {
        let (at, v, t) = (silent_at_first(), VisionOs::new(), std::time::Instant::now());
        let answer = v.answer(|| v.http.get(&at)).await.unwrap();
        assert_eq!(answer.text().await.unwrap(), "hello");
        assert!(t.elapsed() < Duration::from_secs(4), "{:?}", t.elapsed());
    }

    #[test]
    fn the_visitor_id_is_found() {
        assert_eq!(visitor_in(r#")]}'[["yt.sw.adr",null,[[["Cg","en"],"CgtABCDEFGHIJKLMNOP%3D%3D",1]]]]"#).as_deref(), Some("CgtABCDEFGHIJKLMNOP%3D%3D"));
        assert_eq!(visitor_in("<html>"), None);
    }
}
