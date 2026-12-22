//! Podcasts, from where they actually live (PodcastRepository.kt): Apple's public directory finds a show, and the show's own RSS
//! feed lists its episodes. No key, no account, nothing from YouTube. A feed is written by a stranger: only web addresses get through.

use sha1::Digest;

use super::models::Song;

#[derive(Debug, Clone, PartialEq, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Show {
    pub feed: String,
    pub title: String,
    pub author: String,
    pub thumbnail_url: Option<String>,
}

#[derive(Debug, Clone, PartialEq, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Episode {
    /// Its id is "pod:" and a hash of the feed's own id for it, the same as the phone's, so it is the same episode on both.
    pub song: Song,
    /// Where the audio is: the publisher's own file, which does not expire.
    pub url: String,
    pub published_at: Option<i64>,
}

pub fn is_episode(id: &str) -> bool {
    id.starts_with("pod:")
}

/// http or https, and nothing else: not file:, content: or javascript:.
pub fn is_web_url(url: &str) -> bool {
    let lower = url.get(..8).unwrap_or(url).to_ascii_lowercase();
    lower.starts_with("https://") || lower.starts_with("http://")
}

/// Plenty of older feeds still list http, and nearly every host serves the same file over https.
pub fn secure(url: &str) -> String {
    match url.get(..7) {
        Some(head) if head.eq_ignore_ascii_case("http://") => format!("https://{}", &url[7..]),
        _ => url.to_owned(),
    }
}

pub fn parse_directory(body: &str) -> Option<Vec<Show>> {
    let all: serde_json::Value = serde_json::from_str(body).ok()?;
    let text = |e: &serde_json::Value, k: &str| e[k].as_str().map(str::to_owned);
    Some(all["results"].as_array()?.iter().filter_map(|e| {
        let feed = e["feedUrl"].as_str()?.trim().to_owned();
        is_web_url(&feed).then(|| Show {
            feed,
            title: text(e, "collectionName").filter(|t| !t.trim().is_empty()).unwrap_or_else(|| "Untitled podcast".into()),
            author: text(e, "artistName").unwrap_or_default(),
            thumbnail_url: text(e, "artworkUrl600").or_else(|| text(e, "artworkUrl100")),
        })
    }).collect())
}

/// Some feeds carry a decade of episodes; the newest few hundred is what anyone scrolls.
const MAX_EPISODES: usize = 300;
/// A deeper feed is not a feed: it would also overflow the stack when dropped.
const MAX_DEPTH: usize = 64;
const ITUNES: &str = "http://www.itunes.com/dtds/podcast-1.0.dtd";

/// The parts of an XML file this needs: names (without their prefix), attributes, text, children.
#[derive(Default)]
struct Node {
    itunes: bool,
    name: String,
    attrs: Vec<(String, String)>,
    text: String,
    kids: Vec<Node>,
}

impl Node {
    fn attr(&self, key: &str) -> Option<&str> {
        self.attrs.iter().find(|(k, _)| k == key).map(|(_, v)| v.as_str()).filter(|v| !v.trim().is_empty())
    }

    /// A direct child: an item's title must not be mistaken for the channel's, and the channel's image holds a title of its own.
    fn child(&self, name: &str, itunes: bool) -> Option<&Node> {
        self.kids.iter().find(|k| k.name == name && k.itunes == itunes)
    }

    fn text_of(&self, name: &str) -> Option<String> {
        self.child(name, false).map(|k| k.text.trim().to_owned())
    }

    fn first(&self, name: &str) -> Option<&Node> {
        self.kids.iter().find_map(|k| if k.name == name && !k.itunes { Some(k) } else { k.first(name) })
    }
}

/// None for anything that is not well-formed XML, that declares a DOCTYPE (a feed is untrusted: no entities of its own), or that is absurdly deep.
fn tree(xml: &str) -> Option<Node> {
    use quick_xml::{NsReader, XmlVersion, escape::resolve_predefined_entity, events::Event, name::ResolveResult};
    let mut reader = NsReader::from_str(xml);
    let mut open = vec![Node::default()];
    loop {
        let (ns, event) = reader.read_resolved_event().ok()?;
        let itunes = matches!(ns, ResolveResult::Bound(n) if n.as_ref() == ITUNES);
        let is_start = matches!(event, Event::Start(_));
        match event {
            Event::Start(e) | Event::Empty(e) => {
                let node = Node {
                    itunes,
                    name: e.local_name().as_ref().to_owned(),
                    attrs: e.attributes().flatten().filter_map(|a| Some((a.key.local_name().as_ref().to_owned(), a.normalized_value(XmlVersion::Implicit1_0).ok()?.into_owned()))).collect(),
                    ..Node::default()
                };
                if is_start {
                    if open.len() > MAX_DEPTH {
                        return None;
                    }
                    open.push(node);
                } else {
                    open.last_mut()?.kids.push(node);
                }
            }
            Event::End(_) => {
                let done = open.pop()?;
                open.last_mut()?.kids.push(done);
            }
            Event::Text(t) => open.last_mut()?.text.push_str(&t.xml10_content()),
            Event::CData(c) => open.last_mut()?.text.push_str(&c.xml10_content()),
            Event::GeneralRef(r) => {
                let mut name = r.xml10_content().into_owned();
                let put = match r.resolve_char_ref() {
                    Ok(Some(c)) => c.to_string(),
                    _ => resolve_predefined_entity(&name).map(str::to_owned).unwrap_or_else(|| { name.insert(0, '&'); name.push(';'); name }),
                };
                open.last_mut()?.text.push_str(&put);
            }
            Event::DocType(_) => return None,
            Event::Eof => break,
            _ => {}
        }
    }
    (open.len() == 1).then(|| open.remove(0))
}

pub fn parse_feed(xml: &str) -> Vec<Episode> {
    let Some(root) = tree(xml) else { return Vec::new() };
    let Some(channel) = root.first("channel") else { return Vec::new() };
    let show = channel.text_of("title").filter(|t| !t.is_empty()).unwrap_or_else(|| "Podcast".into());
    let show_art = channel.child("image", true).and_then(|i| i.attr("href")).map(str::to_owned)
        .or_else(|| channel.first("image").and_then(|i| i.text_of("url")));
    let items = channel.kids.iter().filter(|k| k.name == "item" && !k.itunes).take(MAX_EPISODES);
    items.filter_map(|item| {
        let enclosure = item.first("enclosure")?;
        // web addresses only: a feed is written by a stranger and this is fetched on its say-so
        let audio = enclosure.attrs.iter().find(|(k, _)| k == "url")?.1.trim().to_owned();
        if !is_web_url(&audio) || enclosure.attr("type").is_some_and(|t| !t.starts_with("audio")) {
            return None;
        }
        let guid = item.text_of("guid").filter(|g| !g.is_empty()).unwrap_or_else(|| audio.clone());
        let hash = sha1::Sha1::digest(guid.as_bytes());
        let id: String = hash.iter().map(|b| format!("{b:02x}")).collect();
        Some(Episode {
            song: Song {
                id: format!("pod:{}", &id[..16]),
                title: item.text_of("title").filter(|t| !t.is_empty()).unwrap_or_else(|| "Episode".into()),
                artist: show.clone(),
                album: show.clone(),
                duration_sec: item.child("duration", true).map_or(0, |d| parse_duration(&d.text)),
                thumbnail_url: item.child("image", true).and_then(|i| i.attr("href")).map(str::to_owned).or_else(|| show_art.clone()),
            },
            url: secure(&audio),
            published_at: item.text_of("pubDate").and_then(|d| parse_date(&d)),
        })
    }).collect()
}

/// itunes:duration comes as seconds, MM:SS or HH:MM:SS. Anything else is unknown (0) rather than guessed at.
pub fn parse_duration(raw: &str) -> u32 {
    let parts: Option<Vec<u32>> = raw.trim().split(':').map(|p| p.trim().parse().ok()).collect();
    match parts.as_deref() {
        Some([s]) => *s,
        Some([m, s]) => m * 60 + s,
        Some([h, m, s]) => h * 3600 + m * 60 + s,
        _ => 0,
    }
}

/// An RSS date (RFC 822, with or without the day name, the seconds or the time) in milliseconds.
pub fn parse_date(raw: &str) -> Option<i64> {
    use time::{OffsetDateTime, format_description::well_known::Rfc2822};
    let text = raw.trim();
    let plain = text.split_once(", ").map_or(text, |(_, rest)| rest);
    [text.to_owned(), plain.to_owned(), format!("{plain} 00:00:00 +0000")].iter()
        .find_map(|t| OffsetDateTime::parse(t, &Rfc2822).ok())
        .map(|d| d.unix_timestamp() * 1000)
}


// --- the network ---

use std::{collections::HashMap, path::{Path, PathBuf}, sync::{Arc, Mutex}, time::{Duration, Instant}};

use reqwest::{Client, header::LOCATION, redirect::Policy};
use tokio::io::AsyncWriteExt;

use crate::playback::growing::Progress;

const MAX_REDIRECTS: usize = 6;
/// A feed is a few hundred kilobytes; this is for the one that is not what it says it is.
const MAX_FEED: usize = 30 << 20;
/// Enough to start playing from.
const HEAD_START: u64 = 192 << 10;
/// How many whole episodes stay on disk besides the ones kept.
const KEEP_EPISODES: usize = 5;

fn client() -> Client {
    // redirects by hand: each hop is made https and checked to be a web address
    Client::builder().redirect(Policy::none()).connect_timeout(Duration::from_secs(10)).read_timeout(Duration::from_secs(20)).user_agent("Mero").build().expect("an HTTP client")
}

/// `address` is asked for as it is when `exact`: an episode's address was made https when its feed was read.
async fn get(http: &Client, address: &str, exact: bool) -> Result<reqwest::Response, String> {
    let mut current = if exact { address.to_owned() } else { secure(address) };
    for _ in 0..MAX_REDIRECTS {
        let answer = http.get(&current).send().await.map_err(|e| if e.is_connect() || e.is_timeout() { "Couldn't reach the podcast server. Check your connection.".to_owned() } else { "The podcast server did not answer properly.".to_owned() })?;
        if answer.status().is_redirection() {
            let next = answer.headers().get(LOCATION).and_then(|v| v.to_str().ok()).and_then(|l| answer.url().join(l).ok()).ok_or("The podcast server sent a redirect to nowhere.")?;
            current = secure(next.as_str());
            if !is_web_url(&current) {
                return Err("The podcast server redirected somewhere that is not a web page.".into());
            }
            continue;
        }
        return if answer.status().is_success() { Ok(answer) } else { Err(format!("The podcast server answered {}.", answer.status().as_u16())) };
    }
    Err("Too many redirects fetching the podcast.".into())
}

pub struct Podcasts {
    http: Client,
}

impl Default for Podcasts {
    fn default() -> Self {
        Self { http: client() }
    }
}

impl Podcasts {
    pub async fn search(&self, term: &str) -> Result<Vec<Show>, String> {
        let mut url = reqwest::Url::parse("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=40").expect("a fixed address");
        url.query_pairs_mut().append_pair("term", term.trim());
        let body = get(&self.http, url.as_str(), false).await?.text().await.map_err(|_| "The podcast directory did not answer properly.".to_owned())?;
        parse_directory(&body).ok_or_else(|| "The podcast directory gave an answer Mero couldn't read.".into())
    }

    pub async fn episodes(&self, feed: &str) -> Result<Vec<Episode>, String> {
        if !is_web_url(feed) {
            return Err("That is not a podcast feed address.".into());
        }
        let mut answer = get(&self.http, feed, false).await?;
        let mut body = Vec::new();
        while let Some(chunk) = answer.chunk().await.map_err(|_| "The podcast feed stopped part way.".to_owned())? {
            body.extend_from_slice(&chunk);
            if body.len() > MAX_FEED {
                return Err("That podcast feed is too big to read.".into());
            }
        }
        Ok(parse_feed(&String::from_utf8_lossy(&body)))
    }
}

/// An episode's audio, ready or on its way.
pub enum Audio {
    Whole(PathBuf),
    /// Still downloading: `part` is what there is so far, and `path` is where the whole file will be.
    Growing { part: PathBuf, path: PathBuf, progress: Arc<Progress> },
}

/// Episodes are long, so they have a folder of their own (a song cache that holds a few hundred megabytes of talk is not a song cache)
/// and play while they download.
pub struct Episodes {
    http: Client,
    folder: PathBuf,
    running: Arc<Mutex<HashMap<String, Arc<Progress>>>>,
}

fn extension_of(url: &str) -> &'static str {
    let path = url.split(['?', '#']).next().unwrap_or(url).to_ascii_lowercase();
    ["mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "mp4"].into_iter().find(|e| path.ends_with(&format!(".{e}"))).unwrap_or("mp3")
}

impl Episodes {
    pub fn new(folder: PathBuf) -> Self {
        // what a crash left half way is of no use: it is fetched again
        for f in std::fs::read_dir(&folder).into_iter().flatten().flatten() {
            if f.path().extension().is_some_and(|e| e == "part") {
                let _ = std::fs::remove_file(f.path());
            }
        }
        Self { http: client(), folder, running: Default::default() }
    }

    fn safe(id: &str) -> String {
        id.chars().filter(|c| c.is_alphanumeric() || matches!(c, '-' | '_')).collect()
    }

    fn whole_file(&self, safe: &str) -> Option<PathBuf> {
        std::fs::read_dir(&self.folder).ok()?.flatten().map(|f| f.path()).find(|p| p.file_stem().is_some_and(|s| s == safe) && p.extension().is_some_and(|e| e != "part"))
    }

    pub async fn open(&self, id: &str, url: &str) -> Result<Audio, String> {
        if !is_web_url(url) {
            return Err("This episode has no web address to play from.".into());
        }
        let safe = Self::safe(id);
        if let Some(path) = self.whole_file(&safe) {
            return Ok(Audio::Whole(path));
        }
        std::fs::create_dir_all(&self.folder).map_err(|e| format!("The episode could not be saved: {e}"))?;
        let (part, path) = (self.folder.join(format!("{safe}.part")), self.folder.join(format!("{safe}.{}", extension_of(url))));
        // under the lock: who is already downloading it, or the place held for whoever starts
        let (progress, fresh) = {
            let mut running = self.running.lock().unwrap_or_else(|e| e.into_inner());
            running.retain(|_, p| !p.has_failed());
            match running.get(id) {
                Some(p) => (p.clone(), false),
                None => {
                    let progress = Arc::new(Progress::default());
                    running.insert(id.to_owned(), progress.clone());
                    (progress, true)
                }
            }
        };
        if fresh && let Err(e) = self.start(id, url, &part, &path, progress.clone()).await {
            self.running.lock().unwrap_or_else(|e| e.into_inner()).remove(id);
            return Err(e);
        }
        let began = Instant::now();
        while progress.written() < HEAD_START && !progress.is_done() && !progress.has_failed() {
            if began.elapsed() > Duration::from_secs(40) {
                return Err("The episode is taking too long to start.".into());
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
        if progress.has_failed() {
            return Err("The episode stopped downloading. Check your connection.".into());
        }
        Ok(if progress.is_done() { Audio::Whole(path) } else { Audio::Growing { part, path, progress } })
    }

    async fn start(&self, id: &str, url: &str, part: &Path, path: &Path, progress: Arc<Progress>) -> Result<(), String> {
        let mut answer = get(&self.http, url, true).await?;
        progress.set_total(answer.content_length().unwrap_or(0));
        let mut file = tokio::fs::File::create(part).await.map_err(|e| format!("The episode could not be saved: {e}"))?;
        let (id, part, path, running, folder) = (id.to_owned(), part.to_owned(), path.to_owned(), self.running.clone(), self.folder.clone());
        tokio::spawn(async move {
            let copied = async {
                while let Some(chunk) = answer.chunk().await.map_err(drop)? {
                    file.write_all(&chunk).await.map_err(drop)?;
                    progress.wrote(chunk.len() as u64);
                }
                file.flush().await.map_err(drop)
            }
            .await;
            drop(file);
            if copied.is_ok() && tokio::fs::rename(&part, &path).await.is_ok() {
                progress.finish();
                trim(&folder, &path);
            } else {
                progress.fail();
                let _ = tokio::fs::remove_file(&part).await;
            }
            running.lock().unwrap_or_else(|e| e.into_inner()).remove(&id);
        });
        Ok(())
    }

    /// The whole file, waiting for the rest of it to come.
    pub async fn whole(&self, id: &str, url: &str) -> Result<PathBuf, String> {
        match self.open(id, url).await? {
            Audio::Whole(path) => Ok(path),
            Audio::Growing { path, progress, .. } => {
                while !progress.is_done() {
                    if progress.has_failed() {
                        return Err("The episode stopped downloading. Check your connection.".into());
                    }
                    tokio::time::sleep(Duration::from_millis(100)).await;
                }
                Ok(path)
            }
        }
    }

    pub fn size(&self) -> u64 {
        std::fs::read_dir(&self.folder).into_iter().flatten().flatten().filter_map(|f| f.metadata().ok()).filter(|m| m.is_file()).map(|m| m.len()).sum()
    }

    /// Empties the folder, sparing the episode that is playing.
    pub fn clear(&self, playing: Option<&str>) {
        let spare = playing.map(Self::safe);
        for f in std::fs::read_dir(&self.folder).into_iter().flatten().flatten() {
            if f.path().file_stem().and_then(|s| s.to_str()).map(str::to_owned) != spare {
                let _ = std::fs::remove_file(f.path());
            }
        }
    }
}

/// The newest few whole episodes stay; the rest are fetched again if ever wanted.
fn trim(folder: &Path, newest: &Path) {
    let mut all: Vec<(std::time::SystemTime, PathBuf)> = std::fs::read_dir(folder).into_iter().flatten().flatten()
        .filter(|f| f.path() != newest && f.path().extension().is_some_and(|e| e != "part"))
        .filter_map(|f| Some((f.metadata().ok()?.modified().ok()?, f.path()))).collect();
    all.sort();
    let excess = all.len().saturating_sub(KEEP_EPISODES - 1);
    for (_, old) in all.into_iter().take(excess) {
        let _ = std::fs::remove_file(old);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const EPISODE: &str = r#"<item><title>Episode One</title><guid>abc-123</guid><pubDate>Tue, 02 Sep 2025 06:00:00 +0000</pubDate>
        <itunes:duration>1:02:03</itunes:duration><enclosure url="https://cdn.example.invalid/one.mp3" type="audio/mpeg" length="1"/></item>"#;

    fn feed(items: &str) -> String {
        format!(r#"<?xml version="1.0" encoding="UTF-8"?><rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
            <title>The Show</title><itunes:image href="https://example.invalid/show.jpg"/>
            <image><url>https://example.invalid/fallback.jpg</url><title>Logo</title></image>{items}</channel></rss>"#)
    }

    #[test]
    fn an_episode_is_read_into_something_playable() {
        let e = parse_feed(&feed(EPISODE)).remove(0);
        assert_eq!((&*e.song.title, &*e.song.artist, &*e.song.album, e.song.duration_sec), ("Episode One", "The Show", "The Show", 3723));
        assert_eq!((&*e.url, e.song.thumbnail_url.as_deref()), ("https://cdn.example.invalid/one.mp3", Some("https://example.invalid/show.jpg")));
        assert_eq!(e.published_at, Some(1_756_792_800_000));
        assert_eq!(e.song.id, "pod:a00eada80f974d94", "the phone's id: the first 16 hex of SHA-1 of the guid");
    }

    #[test]
    fn a_missing_guid_falls_back_to_the_audio_address() {
        let no_guid = feed(&EPISODE.replace("<guid>abc-123</guid>", ""));
        assert_eq!(parse_feed(&no_guid)[0].song.id, parse_feed(&no_guid)[0].song.id);
        assert_ne!(parse_feed(&no_guid)[0].song.id, parse_feed(&feed(EPISODE))[0].song.id);
    }

    #[test]
    fn http_is_upgraded_and_an_episode_picture_beats_the_show_picture() {
        let own = EPISODE.replace("https://cdn", "http://cdn").replace("<guid>", r#"<itunes:image href="https://example.invalid/ep.jpg"/><guid>"#);
        let e = parse_feed(&feed(&own)).remove(0);
        assert_eq!((&*e.url, e.song.thumbnail_url.as_deref()), ("https://cdn.example.invalid/one.mp3", Some("https://example.invalid/ep.jpg")));
    }

    #[test]
    fn items_without_audio_are_left_out() {
        let others = r#"<item><title>Video</title><enclosure url="https://cdn.example.invalid/v.mp4" type="video/mp4"/></item><item><title>Show notes</title></item>"#;
        assert_eq!(parse_feed(&feed(&format!("{others}{EPISODE}"))).len(), 1);
    }

    #[test]
    fn only_web_addresses_get_through_and_a_feed_cannot_define_entities() {
        for bad in ["file:///C:/Users/x/library.db", "content://com.mero/secret", "javascript:alert(1)", "jar:file:///x.jar!/a.mp3"] {
            assert!(parse_feed(&feed(&EPISODE.replace("https://cdn.example.invalid/one.mp3", bad))).is_empty(), "{bad}");
        }
        let bomb = feed(EPISODE).replace("<rss", r#"<!DOCTYPE rss [<!ENTITY a "aaaa">]><rss"#);
        assert!(parse_feed(&bomb).is_empty());
        assert!(parse_feed("not a feed").is_empty());
        assert!(parse_feed(&"<a>".repeat(100_000)).is_empty());
    }

    #[test]
    fn text_is_read_with_its_entities_and_cdata() {
        let odd = EPISODE.replace("Episode One", "Q&amp;A &#8212; <![CDATA[part <2>]]>").replace("one.mp3\"", "one.mp3?a=1&amp;b=2\"");
        let e = parse_feed(&feed(&odd)).remove(0);
        assert_eq!((&*e.song.title, &*e.url), ("Q&A \u{2014} part <2>", "https://cdn.example.invalid/one.mp3?a=1&b=2"));
    }

    #[test]
    fn durations_in_all_three_shapes_and_nonsense_is_unknown() {
        assert_eq!(["95", "1:35", "01:01:35", "", "about an hour", "1:2:3:4"].map(parse_duration), [95, 95, 3695, 0, 0, 0]);
    }

    #[test]
    fn dates_with_and_without_the_day_name() {
        for good in ["Tue, 02 Sep 2025 06:00:00 +0000", "02 Sep 2025 06:00:00 +0000", "Tue, 02 Sep 2025 06:00:00 GMT", "Tue, 2 Sep 2025 06:00 +0000", "Tue, 02 Sep 2025"] {
            assert!(parse_date(good).is_some(), "{good}");
        }
        assert_eq!((parse_date("sometime last week"), parse_date("")), (None, None));
    }

    #[test]
    fn a_show_without_a_web_feed_is_left_out_of_the_directory() {
        let body = r#"{"resultCount":3,"results":[{"collectionName":"Show A","artistName":"Host A","feedUrl":"https://feeds.example.invalid/a","artworkUrl600":"https://img/a600.jpg"},
            {"collectionName":"No Feed","artistName":"Nobody"},{"collectionName":"Local","feedUrl":"file:///etc/hosts"}]}"#;
        let shows = parse_directory(body).unwrap();
        assert_eq!(shows, [Show { feed: "https://feeds.example.invalid/a".into(), title: "Show A".into(), author: "Host A".into(), thumbnail_url: Some("https://img/a600.jpg".into()) }]);
    }
}
