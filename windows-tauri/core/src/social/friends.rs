//! Friends, what they play, and Listen Along: the share site's routes and the two small rules that decide when to tell
//! the site what plays here and what a follower's player should do. Every call needs this device's Mero ID token.

use std::time::Duration;

use reqwest::{Client, Method};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum FriendError {
    #[error("Turn on Mero ID in Settings to add friends.")]
    LoggedOut,
    #[error("No one on Mero has that username or friend link.")]
    Unknown,
    #[error("They keep what they play private, so there's nothing to listen along to.")]
    Private,
    #[error("That's your own friend link.")]
    Yourself,
    #[error("Mero's share site is busy. Try again in a bit.")]
    Busy,
    #[error("Couldn't reach Mero. Check your connection.")]
    Network,
}

/// What a friend is playing, as the site reports it. `at` is the site's clock when it was reported.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Presence {
    pub video: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub artist: String,
    pub thumb: Option<String>,
    #[serde(default)]
    pub dur: i64,
    #[serde(default)]
    pub pos: i64,
    #[serde(default)]
    pub playing: bool,
    #[serde(default)]
    pub at: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Person {
    pub id: i64,
    pub name: String,
    pub username: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Friend {
    pub id: i64,
    pub name: String,
    pub username: Option<String>,
    pub sharing: bool,
    pub presence: Option<Presence>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MeInFriends {
    pub code: String,
    pub name: Option<String>,
    pub username: Option<String>,
    pub share: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Following {
    #[serde(flatten)]
    pub host: Person,
    /// "on" once the host said yes; "asked" before.
    pub state: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Overview {
    pub now: i64,
    pub me: MeInFriends,
    pub friends: Vec<Friend>,
    #[serde(default)]
    pub incoming: Vec<Person>,
    #[serde(default)]
    pub outgoing: Vec<Person>,
    #[serde(default)]
    pub listen_asks: Vec<Person>,
    #[serde(default)]
    pub listeners: Vec<Person>,
    pub following: Option<Following>,
}

/// A friend link (https://<site>/f/CODE, mero://f/CODE) or the bare 8-letter code: the code.
pub fn parse_friend_link(text: &str) -> Option<String> {
    let t = text.trim().trim_end_matches('/');
    let code = t.rsplit_once("/f/").map_or(t, |(_, c)| c);
    (code.len() == 8 && code.chars().all(|c| c.is_ascii_alphanumeric())).then(|| code.to_owned())
}

pub struct FriendsApi {
    http: Client,
    pub site: String,
}

impl FriendsApi {
    pub fn new(site: String) -> Self {
        Self { http: Client::builder().timeout(Duration::from_secs(20)).build().expect("a client"), site }
    }

    pub fn link(&self, code: &str) -> String {
        format!("{}/f/{code}", self.site)
    }

    async fn send(&self, method: Method, path: &str, token: &str, body: Option<Value>) -> Result<Value, FriendError> {
        let mut req = self.http.request(method, format!("{}{path}", self.site)).bearer_auth(token);
        if let Some(b) = body {
            req = req.json(&b);
        }
        let res = req.send().await.map_err(|_| FriendError::Network)?;
        let status = res.status().as_u16();
        let text = res.text().await.map_err(|_| FriendError::Network)?;
        let json: Option<Value> = serde_json::from_str(&text).ok();
        match status {
            // a 200 that isn't JSON (a site page where the route should be) is a failure, not an empty answer
            200..300 => json.or_else(|| text.trim().is_empty().then_some(Value::Null)).ok_or(FriendError::Network),
            401 => Err(FriendError::LoggedOut),
            404 => Err(FriendError::Unknown),
            403 => Err(FriendError::Private),
            400 if json.as_ref().is_some_and(|j| j["error"] == "self") => Err(FriendError::Yourself),
            429 => Err(FriendError::Busy),
            _ => Err(FriendError::Network),
        }
    }

    pub async fn overview(&self, token: &str) -> Result<Overview, FriendError> {
        serde_json::from_value(self.send(Method::GET, "/api/friends", token, None).await?).map_err(|_| FriendError::Network)
    }

    pub async fn set_me(&self, token: &str, name: Option<&str>, share: Option<bool>) -> Result<(), FriendError> {
        let mut body = json!({});
        if let Some(n) = name {
            body["name"] = json!(n);
        }
        if let Some(s) = share {
            body["share"] = json!(s);
        }
        self.send(Method::PUT, "/api/friends/me", token, Some(body)).await.map(drop)
    }

    /// Asks by friend link or username. True when that made a friendship (they had asked first).
    pub async fn ask(&self, token: &str, code_or_username: &str) -> Result<bool, FriendError> {
        let text = code_or_username.trim().trim_start_matches('@');
        // a link is a code; bare text could be either: a username first, then the same text as a code
        let tries = match parse_friend_link(text) {
            Some(code) if text.contains('/') => vec![json!({ "code": code })],
            _ => vec![json!({ "username": text.to_lowercase() }), json!({ "code": text })],
        };
        let last = tries.len() - 1;
        for (i, body) in tries.into_iter().enumerate() {
            match self.send(Method::POST, "/api/friends", token, Some(body)).await {
                Ok(v) => return Ok(v["state"] == "friends"),
                Err(FriendError::Unknown) if i < last => {}
                Err(e) => return Err(e),
            }
        }
        unreachable!("the last try returns")
    }

    pub async fn accept(&self, token: &str, id: i64) -> Result<(), FriendError> {
        self.send(Method::POST, &format!("/api/friends/{id}"), token, None).await.map(drop)
    }

    pub async fn remove(&self, token: &str, id: i64) -> Result<(), FriendError> {
        self.send(Method::DELETE, &format!("/api/friends/{id}"), token, None).await.map(drop)
    }

    /// Tells friends what plays here; how many listen along.
    pub async fn put_presence(&self, token: &str, p: &Presence) -> Result<i64, FriendError> {
        let body = json!({ "video": p.video, "title": p.title, "artist": p.artist, "thumb": p.thumb, "dur": p.dur, "pos": p.pos, "playing": p.playing });
        Ok(self.send(Method::PUT, "/api/presence", token, Some(body)).await?["listeners"].as_i64().unwrap_or(0))
    }

    pub async fn ask_to_listen(&self, token: &str, host: i64) -> Result<(), FriendError> {
        self.send(Method::POST, &format!("/api/listen/{host}"), token, None).await.map(drop)
    }

    pub async fn allow_listen(&self, token: &str, follower: i64) -> Result<(), FriendError> {
        self.send(Method::POST, &format!("/api/listen/{follower}/ok"), token, None).await.map(drop)
    }

    pub async fn end_listen(&self, token: &str, other: i64) -> Result<(), FriendError> {
        self.send(Method::DELETE, &format!("/api/listen/{other}"), token, None).await.map(drop)
    }

    /// The follower's poll: None when it has ended (declined, stopped, or no longer friends).
    pub async fn poll(&self, token: &str, host: i64) -> Result<Option<(bool, i64, Option<Presence>)>, FriendError> {
        match self.send(Method::GET, &format!("/api/listen/{host}"), token, None).await {
            Ok(v) => Ok(Some((v["state"] == "on", v["now"].as_i64().unwrap_or(0), serde_json::from_value(v["presence"].clone()).ok()))),
            Err(FriendError::Unknown) => Ok(None),
            Err(e) => Err(e),
        }
    }
}

// --- Listen Along ---

pub const TOLERANCE_MS: i64 = 3_000;
/// The host reports every 10 s while someone listens along; this much silence means it went away.
pub const STALE_AFTER_MS: i64 = 75_000;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ListenStep {
    Nothing,
    /// Put on the host's song, from here, playing or not.
    Play { video: String, at_ms: i64, playing: bool },
    Seek(i64),
    Pause,
    Resume(i64),
    HostGone,
}

/// Given the host's last report and this player, the one thing to do now. The host's spot runs on from its report while it
/// plays (on the site's clock, so this computer's clock does not matter); within three seconds is in step.
pub fn next_step(host: Option<&Presence>, site_now: i64, my_song: Option<&str>, my_pos: i64, my_playing: bool) -> ListenStep {
    let Some(h) = host else { return ListenStep::Nothing };
    if h.playing && site_now - h.at > STALE_AFTER_MS {
        return ListenStep::HostGone;
    }
    let mut spot = if h.playing { h.pos + (site_now - h.at).max(0) } else { h.pos };
    if h.dur > 0 {
        spot = spot.min((h.dur - 1_000).max(0));
    }
    if my_song != Some(&*h.video) {
        ListenStep::Play { video: h.video.clone(), at_ms: spot, playing: h.playing }
    } else if !h.playing && my_playing {
        ListenStep::Pause
    } else if h.playing && !my_playing {
        ListenStep::Resume(spot)
    } else if (my_pos - spot).abs() > TOLERANCE_MS {
        ListenStep::Seek(spot)
    } else {
        ListenStep::Nothing
    }
}

/// What was last told to the site.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Sent {
    pub video: String,
    pub pos: i64,
    pub playing: bool,
    pub at: i64,
}

pub const HEARTBEAT_MS: i64 = 60_000;
pub const LISTENED_HEARTBEAT_MS: i64 = 10_000;
pub const SEEK_JUMP_MS: i64 = 4_000;

/// When to tell the site what plays here: on a change, and a heartbeat while playing (every 10 s when friends listen along).
pub fn should_send(last: Option<&Sent>, video: &str, pos: i64, playing: bool, now: i64, listeners: i64) -> bool {
    let Some(last) = last else { return true };
    if last.video != video || last.playing != playing {
        return true;
    }
    if !playing {
        return false;
    }
    let elapsed = now - last.at;
    (pos - (last.pos + elapsed)).abs() > SEEK_JUMP_MS || elapsed >= if listeners > 0 { LISTENED_HEARTBEAT_MS } else { HEARTBEAT_MS }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn host(pos: i64, playing: bool, at: i64) -> Presence {
        Presence { video: "v1".into(), title: "T".into(), artist: "A".into(), thumb: None, dur: 200_000, pos, playing, at }
    }

    #[test]
    fn follows_the_host_on_the_sites_clock() {
        let h = host(10_000, true, 1_000);
        assert_eq!(next_step(Some(&h), 6_000, None, 0, false), ListenStep::Play { video: "v1".into(), at_ms: 15_000, playing: true });
        assert_eq!(next_step(Some(&h), 6_000, Some("v1"), 14_000, true), ListenStep::Nothing);
        assert_eq!(next_step(Some(&h), 6_000, Some("v1"), 9_000, true), ListenStep::Seek(15_000));
        assert_eq!(next_step(Some(&h), 6_000, Some("v1"), 15_000, false), ListenStep::Resume(15_000));
        assert_eq!(next_step(Some(&host(10_000, false, 1_000)), 6_000, Some("v1"), 10_000, true), ListenStep::Pause);
        assert_eq!(next_step(Some(&h), 1_000 + STALE_AFTER_MS + 1, Some("v1"), 0, true), ListenStep::HostGone);
        assert_eq!(next_step(Some(&host(199_900, true, 0)), 50_000, None, 0, false), ListenStep::Play { video: "v1".into(), at_ms: 199_000, playing: true });
    }

    #[test]
    fn reports_changes_and_a_heartbeat() {
        let last = Sent { video: "v1".into(), pos: 0, playing: true, at: 0 };
        assert!(should_send(None, "v1", 0, true, 0, 0));
        assert!(should_send(Some(&last), "v2", 0, true, 1_000, 0));
        assert!(!should_send(Some(&last), "v1", 5_000, true, 5_000, 0));
        assert!(should_send(Some(&last), "v1", 5_000, true, 5_000 + LISTENED_HEARTBEAT_MS, 1));
        assert!(should_send(Some(&last), "v1", 30_000, true, 5_000, 0), "a seek");
        assert!(should_send(Some(&last), "v1", 5_000, true, HEARTBEAT_MS, 0));
    }

    #[test]
    fn reads_friend_links() {
        assert_eq!(parse_friend_link("https://meroapp.pages.dev/f/Ab12Cd34").as_deref(), Some("Ab12Cd34"));
        assert_eq!(parse_friend_link("mero://f/Ab12Cd34").as_deref(), Some("Ab12Cd34"));
        assert_eq!(parse_friend_link("Ab12Cd34").as_deref(), Some("Ab12Cd34"));
        assert_eq!(parse_friend_link("someone"), None);
    }
}
