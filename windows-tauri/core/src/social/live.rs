//! What plays on this Mero ID's other devices, as it happens: one connection to the share site, held open while Mero runs
//! (docs/share-site/cloudflare/functions/api/live.js says what goes over it). It comes back by itself when it is lost.

use std::time::{Duration, Instant};

use futures::{FutureExt, SinkExt, StreamExt};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use tokio::{sync::Notify, time::{sleep, timeout}};
use tokio_tungstenite::{connect_async, tungstenite::{Message, client::IntoClientRequest, http::header::AUTHORIZATION}};

/// What plays on this PC, as it is told to the others. `at` is this PC's clock.
#[derive(Debug, Clone, PartialEq)]
pub struct Said {
    pub video: String,
    pub title: String,
    pub artist: String,
    pub thumb: Option<String>,
    pub dur: i64,
    pub pos: i64,
    pub playing: bool,
    pub speed: f32,
    pub at: i64,
}

/// How far off the others may be about where a song is before they are told again.
const DRIFT_MS: i64 = 500;

/// Whether the others need to hear this, or can work it out from what they were last told.
pub fn is_news(last: Option<&Said>, now: Option<&Said>) -> bool {
    match (last, now) {
        (None, None) => false,
        (Some(l), Some(n)) if l.video == n.video && l.playing == n.playing && l.speed == n.speed && l.dur == n.dur => {
            let gone = if l.playing { ((n.at - l.at) as f64 * f64::from(l.speed)) as i64 } else { 0 };
            (n.pos - (l.pos + gone)).abs() > DRIFT_MS
        }
        _ => true,
    }
}

/// What another device plays, as the window draws it: the position is where the song was at `at_ms` on this PC's clock.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Device {
    pub id: i64,
    pub name: String,
    pub video: String,
    pub title: String,
    pub artist: String,
    pub thumbnail_url: Option<String>,
    /// "playing" or "paused".
    pub status: &'static str,
    pub position_ms: i64,
    pub at_ms: i64,
    pub duration_ms: i64,
    pub speed: f32,
}

impl Device {
    pub fn position_at(&self, now_ms: i64) -> i64 {
        let gone = if self.status == "playing" { ((now_ms - self.at_ms).max(0) as f64 * f64::from(self.speed)) as i64 } else { 0 };
        let at = self.position_ms + gone;
        if self.duration_ms > 0 { at.min(self.duration_ms) } else { at }
    }
}

#[derive(Deserialize)]
struct Heard {
    video: String,
    title: String,
    artist: String,
    thumb: Option<String>,
    dur: i64,
    pos: i64,
    playing: bool,
    speed: f32,
    at: i64,
}

#[derive(Deserialize)]
struct Line {
    id: i64,
    name: String,
    now: Option<Heard>,
}

#[derive(Deserialize)]
#[serde(tag = "t", rename_all = "lowercase")]
enum News {
    Hi { at: i64, devices: Vec<Line> },
    Device { at: i64, #[serde(flatten)] line: Line },
    Pause,
    Lib,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Told {
    /// The list of devices changed.
    Devices,
    /// Another device plays on from here: this one goes quiet.
    Pause,
    /// Another device changed the library.
    Library,
}

/// Takes in one message from the site, sent at `at` on its clock and read at `here` on this PC's. None: nothing in it for us.
fn hear(devices: &mut Vec<Device>, text: &str, here: i64) -> Option<Told> {
    let device = |l: Line, at: i64| {
        let n = l.now?;
        let mut d = Device {
            id: l.id, name: l.name, video: n.video, title: n.title, artist: n.artist, thumbnail_url: n.thumb,
            status: if n.playing { "playing" } else { "paused" }, position_ms: n.pos, at_ms: n.at, duration_ms: n.dur, speed: n.speed,
        };
        (d.position_ms, d.at_ms) = (d.position_at(at), here);
        Some(d)
    };
    match serde_json::from_str(text).ok()? {
        News::Hi { at, devices: all } => *devices = all.into_iter().filter_map(|l| device(l, at)).collect(),
        News::Device { at, line } => {
            devices.retain(|d| d.id != line.id);
            devices.extend(device(line, at));
        }
        News::Pause => return Some(Told::Pause),
        News::Lib => return Some(Told::Library),
    }
    Some(Told::Devices)
}

fn address(site: &str) -> String {
    format!("ws{}/api/live", site.trim_start_matches("http"))
}

/// The two things that make the connection speak up.
#[derive(Default)]
pub struct Bell {
    /// The player changed; what of it is news is worked out here.
    pub player: Notify,
    /// This PC plays on from another device: the others are told to pause.
    pub take: Notify,
}

const PING_EVERY: Duration = Duration::from_secs(30);
const CONNECT_WITHIN: Duration = Duration::from_secs(15);
const LONGEST_WAIT: Duration = Duration::from_secs(60);
/// The site's word for "the same device connected again" (docs/share-site/live).
const REPLACED: u16 = 4000;

/// Stays connected for as long as the app runs. `token` is this device's Mero ID (None: there is none, or it is off), `now` what
/// plays here, and `told` hears the news with the devices as they are.
pub async fn stay(site: &str, bell: &Bell, token: impl Fn() -> Option<String>, now: impl Fn() -> Option<Said>, told: impl Fn(Told, &[Device])) {
    let mut wait = Duration::from_secs(1);
    loop {
        let Some(mine) = token() else {
            sleep(Duration::from_secs(5)).await;
            continue;
        };
        let since = Instant::now();
        let ended = connection(site, &mine, bell, &token, &now, &told).await;
        told(Told::Devices, &[]); // not known any more
        wait = match ended {
            Some(REPLACED) => LONGEST_WAIT, // two Meros with one Mero ID token must not keep throwing each other out
            _ if since.elapsed() > LONGEST_WAIT => Duration::from_secs(1),
            _ => (wait * 2).min(LONGEST_WAIT),
        };
        sleep(wait + Duration::from_millis(fastrand::u64(..1_000))).await;
    }
}

/// One connection, until it ends; the site's reason, if it gave one.
async fn connection(site: &str, mine: &str, bell: &Bell, token: &impl Fn() -> Option<String>, now: &impl Fn() -> Option<Said>, told: &impl Fn(Told, &[Device])) -> Option<u16> {
    let mut request = address(site).into_client_request().ok()?;
    request.headers_mut().insert(AUTHORIZATION, format!("Bearer {mine}").parse().ok()?);
    let (mut ws, _) = timeout(CONNECT_WITHIN, connect_async(request)).await.ok()?.ok()?;
    let (mut devices, mut said) = (Vec::new(), None);
    let mut ping = tokio::time::interval(PING_EVERY);
    let mut answered = true;
    bell.player.notify_one(); // what plays here is told at once
    told(Told::Library, &devices); // something may have changed meanwhile
    let _ = bell.take.notified().now_or_never(); // asked while there was no connection: too late now, it would silence someone out of the blue
    loop {
        tokio::select! {
            message = ws.next() => {
                answered = true;
                match message?.ok()? {
                    Message::Text(text) => if let Some(news) = hear(&mut devices, &text, crate::data::library::now_ms()) { told(news, &devices) },
                    Message::Close(why) => return why.map(|w| w.code.into()),
                    _ => {}
                }
            }
            () = bell.player.notified() => {
                let new = now();
                if is_news(said.as_ref(), new.as_ref()) {
                    let line = match &new {
                        Some(s) => json!({ "t": "now", "video": s.video, "title": s.title, "artist": s.artist, "thumb": s.thumb, "dur": s.dur, "pos": s.pos, "playing": s.playing, "speed": s.speed }),
                        None => json!({ "t": "now", "video": Value::Null }),
                    };
                    ws.send(Message::text(line.to_string())).await.ok()?;
                    said = new;
                }
            }
            () = bell.take.notified() => ws.send(Message::text(r#"{"t":"take"}"#)).await.ok()?,
            _ = ping.tick() => {
                // silence since the last one: the line is dead (sleep, a changed network), however open it looks. And a Mero ID
                // that was turned off or changed must not go on speaking.
                if !std::mem::take(&mut answered) || token().as_deref() != Some(mine) {
                    return None;
                }
                ws.send(Message::text("ping")).await.ok()?;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn said(video: &str, pos: i64, playing: bool, at: i64) -> Said {
        Said { video: video.into(), title: "T".into(), artist: "A".into(), thumb: None, dur: 200_000, pos, playing, speed: 1., at }
    }

    #[test]
    fn says_only_what_the_others_cannot_work_out() {
        let last = Some(said("v1", 10_000, true, 0));
        assert!(!is_news(last.as_ref(), Some(&said("v1", 15_000, true, 5_000))), "it just played on");
        assert!(is_news(last.as_ref(), Some(&said("v1", 60_000, true, 5_000))), "a jump");
        assert!(is_news(last.as_ref(), Some(&said("v1", 10_000, true, 5_000))), "it stood still while loading");
        assert!(is_news(last.as_ref(), Some(&said("v1", 14_000, true, 5_000))), "it took a second to start");
        assert!(is_news(last.as_ref(), Some(&said("v1", 15_000, false, 5_000))), "a pause");
        assert!(is_news(last.as_ref(), Some(&said("v2", 0, true, 5_000))));
        assert!(is_news(last.as_ref(), None), "nothing plays any more");
        assert!(is_news(None, last.as_ref()));
        assert!(!is_news(None, None));
        assert!(is_news(Some(&Said { dur: 0, ..said("v1", 0, true, 0) }), Some(&said("v1", 500, true, 500))), "a length that became known");
        let paused = Some(said("v1", 10_000, false, 0));
        assert!(!is_news(paused.as_ref(), Some(&said("v1", 10_000, false, 90_000))));
        let mut fast = said("v1", 20_000, true, 5_000);
        fast.speed = 2.;
        assert!(is_news(last.as_ref(), Some(&fast)));
        let began_fast = Some(Said { speed: 2., ..said("v1", 10_000, true, 0) });
        assert!(!is_news(began_fast.as_ref(), Some(&fast)), "twice the speed goes twice as far");
    }

    #[test]
    fn keeps_the_list_of_devices() {
        let mut devices = Vec::new();
        let now = |pos: i64, playing: bool, at: i64| json!({ "video": "v1", "title": "T", "artist": "A", "thumb": null, "dur": 200000, "pos": pos, "playing": playing, "speed": 1, "at": at });
        // the phone said 10 s at 1,000 on the site's clock; it is 4,000 there now, and 777,000 on this PC
        let hi = json!({ "t": "hi", "at": 4000, "devices": [{ "id": 7, "name": "SM-A556E", "now": now(10_000, true, 1000) }] }).to_string();
        assert_eq!(hear(&mut devices, &hi, 777_000), Some(Told::Devices));
        assert_eq!((devices.len(), devices[0].id, &*devices[0].name, devices[0].position_ms, devices[0].at_ms), (1, 7, "SM-A556E", 13_000, 777_000));
        assert_eq!(devices[0].position_at(779_000), 15_000);

        let paused = json!({ "t": "device", "at": 9000, "id": 7, "name": "SM-A556E", "now": now(20_000, false, 9000) }).to_string();
        assert_eq!(hear(&mut devices, &paused, 800_000), Some(Told::Devices));
        assert_eq!((devices.len(), devices[0].status, devices[0].position_at(900_000)), (1, "paused", 20_000));

        let gone = json!({ "t": "device", "at": 9500, "id": 7, "name": "SM-A556E", "now": null }).to_string();
        assert_eq!(hear(&mut devices, &gone, 800_000), Some(Told::Devices));
        assert!(devices.is_empty());

        assert_eq!(hear(&mut devices, r#"{"t":"pause"}"#, 0), Some(Told::Pause));
        assert_eq!(hear(&mut devices, r#"{"t":"lib"}"#, 0), Some(Told::Library));
        for odd in ["pong", "", r#"{"t":"something new"}"#, r#"{"t":"device","id":7}"#, r#"{"t":"device","at":1,"id":7,"name":"x","now":{"video":3}}"#] {
            assert_eq!(hear(&mut devices, odd, 0), None, "{odd}");
        }
        assert!(devices.is_empty());
    }

    #[test]
    fn a_song_never_runs_past_its_end() {
        let d = Device { id: 1, name: "P".into(), video: "v".into(), title: String::new(), artist: String::new(), thumbnail_url: None, status: "playing", position_ms: 199_000, at_ms: 0, duration_ms: 200_000, speed: 1. };
        assert_eq!(d.position_at(60_000), 200_000);
    }

    #[test]
    fn finds_the_address() {
        assert_eq!(address("https://meroapp.pages.dev"), "wss://meroapp.pages.dev/api/live");
        assert_eq!(address("http://127.0.0.1:8788"), "ws://127.0.0.1:8788/api/live");
    }
}
