//! YouTube Music's anonymous web API (WEB_REMIX): no sign-in, no cookies, no account of any kind (CLAUDE.md 1).
//! Only the calls the screens need. Reading the answers is `parsers`' job, so it can be tested on saved ones.

use std::time::Duration;

use reqwest::{Client, Url};
use serde_json::{Value, json};
use tokio::time::sleep;

use super::{models::*, parsers};

const KEY: &str = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"; // the public key every browser sends, not a secret
const VERSION: &str = "1.20220606.03.00";
const USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/74.0.3729.157 Safari/537.36";
/// Most answers take under a second but some connections stall for ten. Every call here only reads, so asking again is harmless.
const ASK_AGAIN_AFTER: Duration = Duration::from_millis(2500);

#[derive(Debug, Clone, thiserror::Error)]
pub enum YtError {
    #[error("no connection")]
    Network,
    /// Too many questions from this connection: YouTube turns it away for a while.
    #[error("YouTube is turning this connection away for now")]
    Refused,
    #[error("YouTube Music answered in a way Mero does not understand: {0}")]
    Answer(String),
}

impl From<reqwest::Error> for YtError {
    fn from(e: reqwest::Error) -> Self {
        if e.is_connect() || e.is_timeout() { return Self::Network; }
        if e.status().is_some_and(|s| matches!(s.as_u16(), 403 | 429)) { return Self::Refused; }
        Self::Answer(e.without_url().to_string())
    }
}

pub struct InnerTube {
    http: Client,
    /// Two letters, such as IN: charts and Home depend on it.
    region: String,
}

impl InnerTube {
    pub fn new(region: String) -> Self {
        Self { http: Client::builder().user_agent(USER_AGENT).timeout(Duration::from_secs(20)).build().expect("an HTTP client"), region }
    }

    async fn ask(&self, url: &Url, body: &Value) -> Result<Value, YtError> {
        let request = self.http.post(url.clone()).json(body)
            .header("Referer", "https://music.youtube.com/")
            .header("x-origin", "https://music.youtube.com")
            .header("X-Goog-Api-Format-Version", "1")
            .header("X-YouTube-Client-Name", "WEB_REMIX")
            .header("X-YouTube-Client-Version", VERSION);
        Ok(request.send().await?.error_for_status()?.json().await?)
    }

    async fn post(&self, endpoint: &str, mut body: Value, query: &[(&str, &str)]) -> Result<Value, YtError> {
        body["context"] = json!({ "client": { "clientName": "WEB_REMIX", "clientVersion": VERSION, "gl": self.region, "hl": "en" } });
        let mut url = Url::parse(&format!("https://music.youtube.com/youtubei/v1/{endpoint}?key={KEY}&prettyPrint=false")).expect("a fixed address");
        url.query_pairs_mut().extend_pairs(query);
        let mut first = std::pin::pin!(self.ask(&url, &body));
        tokio::select! {
            answer = &mut first => return answer,
            () = sleep(ASK_AGAIN_AFTER) => {}
        }
        let mut second = std::pin::pin!(self.ask(&url, &body));
        tokio::select! {
            answer = &mut first => if answer.is_ok() { answer } else { second.await },
            answer = &mut second => if answer.is_ok() { answer } else { first.await },
        }
    }

    pub async fn search(&self, query: &str, kind: ItemKind) -> Result<Vec<SearchItem>, YtError> {
        Ok(self.search_page(query, kind, None).await?.items)
    }

    /// A page of results; pass the last page's continuation for the next one.
    pub async fn search_page(&self, query: &str, kind: ItemKind, continuation: Option<&str>) -> Result<SearchPage, YtError> {
        if let Some(token) = continuation {
            let query = [("ctoken", token), ("continuation", token), ("type", "next")];
            return Ok(parsers::search_page(&self.post("search", json!({}), &query).await?, kind));
        }
        let filter = match kind {
            ItemKind::Song => "EgWKAQIIAWoKEAkQBRAKEAMQBA==",
            ItemKind::Album => "EgWKAQIYAWoKEAkQChAFEAMQBA==",
            ItemKind::Artist => "EgWKAQIgAWoKEAkQChAFEAMQBA==",
            ItemKind::Playlist => "EgeKAQQoADgBagwQDhAKEAMQBRAJEAQ=",
        };
        Ok(parsers::search_page(&self.post("search", json!({ "query": query, "params": filter }), &[]).await?, kind))
    }

    pub async fn suggest(&self, input: &str) -> Result<Vec<String>, YtError> {
        Ok(parsers::suggestions(&self.post("music/get_search_suggestions", json!({ "input": input }), &[]).await?))
    }

    /// "What plays after this": YouTube Music's own radio for a song. Pass a page's continuation for more.
    pub async fn radio(&self, video_id: &str, continuation: Option<&str>) -> Result<RadioPage, YtError> {
        let mut body = json!({ "videoId": video_id, "playlistId": format!("RDAMVM{video_id}") });
        if let Some(c) = continuation {
            body["continuation"] = c.into();
        }
        Ok(parsers::radio(&self.post("next", body, &[]).await?))
    }

    async fn browse(&self, id: &str) -> Result<Value, YtError> {
        self.post("browse", json!({ "browseId": id }), &[]).await
    }

    pub async fn artist(&self, id: &str) -> Result<ArtistPage, YtError> {
        Ok(parsers::artist(id, &self.browse(id).await?))
    }

    pub async fn album(&self, id: &str) -> Result<CollectionPage, YtError> {
        Ok(parsers::collection(id, &self.browse(id).await?))
    }

    /// A playlist whole: the first page, then up to nine more (YouTube sends about a hundred songs at a time).
    pub async fn playlist(&self, id: &str) -> Result<CollectionPage, YtError> {
        let answer = self.browse(&format!("VL{id}")).await?;
        let mut page = parsers::collection(id, &answer);
        let mut next = parsers::playlist_continuation(&answer);
        for _ in 0..9 {
            let Some(token) = next.take() else { break };
            let query = [("ctoken", &*token), ("continuation", &*token), ("type", "next")];
            let Ok(more) = self.post("browse", json!({ "continuation": token }), &query).await else { break }; // what came before is still worth having
            let songs = parsers::playlist_more(&more);
            if songs.is_empty() {
                break;
            }
            page.songs.extend(songs);
            next = parsers::playlist_continuation(&more);
        }
        let mut seen = std::collections::HashSet::new();
        page.songs.retain(|s| seen.insert(s.id.clone()));
        Ok(page)
    }

    /// Home shelves: the first page, then up to `extra` more that YouTube Music offers (anonymous Home is only one shelf on page one).
    pub async fn home(&self, extra: usize) -> Result<Vec<Shelf>, YtError> {
        let mut page = self.browse("FEmusic_home").await?;
        let mut shelves = parsers::home(&page);
        for _ in 0..extra {
            let Some(token) = parsers::home_continuation(&page) else { break };
            let query = [("ctoken", &*token), ("continuation", &*token), ("type", "next")];
            let Ok(next) = self.post("browse", json!({ "continuation": token }), &query).await else { break }; // what came before is still worth showing
            shelves.extend(parsers::home(&next));
            page = next;
        }
        Ok(shelves)
    }
}

#[cfg(test)]
mod tests {
    use std::io::{Read, Write};

    use super::*;

    async fn answered(status: &str) -> YtError {
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let at = server.local_addr().unwrap();
        let reply = format!("HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        std::thread::spawn(move || {
            let (mut to, _) = server.accept().unwrap();
            let _ = to.read(&mut [0; 2048]);
            let _ = to.write_all(reply.as_bytes());
        });
        Client::builder().no_proxy().build().unwrap().get(format!("http://{at}")).send().await.unwrap().error_for_status().unwrap_err().into()
    }

    #[tokio::test]
    async fn being_turned_away_is_not_an_unreadable_answer() {
        assert!(matches!(answered("403 Forbidden").await, YtError::Refused));
        assert!(matches!(answered("429 Too Many Requests").await, YtError::Refused));
        assert!(matches!(answered("500 Internal Server Error").await, YtError::Answer(_)));
    }
}
