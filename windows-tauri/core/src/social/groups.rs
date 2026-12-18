//! Group playlists: one playlist, the same on every member's device. Each edit is a step in the group's log on the share
//! site; edits made here wait in the library's outbox until the site accepts them. A failed sync changes nothing: the
//! playlist is only "not up to date yet". The phone's GroupSync, step for step.

use std::{
    collections::{HashMap, HashSet},
    sync::Arc,
    time::Duration,
};

use reqwest::{Client, StatusCode};
use serde::Deserialize;
use serde_json::json;
use tokio::sync::Mutex;

use crate::data::library::{Library, OutboxStep};

pub const MAX_STEPS: usize = 1000;
pub const MAX_NAME: usize = 80;

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum GroupError {
    #[error("That group playlist doesn't exist anymore.")]
    Gone,
    /// The site refused what was sent: sending it again as it is will never work.
    #[error("Mero's share site refused that change.")]
    Rejected,
    #[error("Couldn't reach Mero's share site. Check your connection.")]
    Network,
    #[error("Add a song first.")]
    Empty,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct Step {
    pub seq: i64,
    pub kind: String,
    pub value: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Page {
    pub name: String,
    #[serde(default)]
    pub has_cover: bool,
    pub head: i64,
    pub steps: Vec<Step>,
    #[serde(default)]
    pub more: bool,
}

/// A group playlist after merging: the newest name if the steps renamed it, whether to fetch a new cover, how many songs are new.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Merged {
    pub song_ids: Vec<String>,
    pub name: Option<String>,
    pub cover_changed: bool,
    pub added: usize,
}

/// Applies the site's steps (in seq order), then this PC's pending ones, to the local songs. The newest step about a song
/// decides whether it is in; songs already here keep this PC's order, new ones go to the end.
pub fn merge(local: &[String], steps: &[Step], pending: &[(String, Option<String>)]) -> Merged {
    let mut order: Vec<String> = local.to_vec();
    let (mut name, mut cover) = (None, false);
    let all = steps.iter().map(|s| (s.kind.as_str(), s.value.as_deref())).chain(pending.iter().map(|(k, v)| (k.as_str(), v.as_deref())));
    for (kind, value) in all {
        match (kind, value) {
            ("add", Some(v)) if !order.iter().any(|o| o == v) => order.push(v.into()),
            ("remove", Some(v)) => order.retain(|o| o != v),
            ("rename", v) => name = v.map(str::to_owned),
            ("cover", _) => cover = true,
            _ => {}
        }
    }
    let before: HashSet<&String> = local.iter().collect();
    let added = order.iter().filter(|i| !before.contains(i)).count();
    Merged { song_ids: order, name, cover_changed: cover, added }
}

/// The group code in https://<site>/g/<code> or mero://g/<code>, or None for anything else.
pub fn parse_link(text: &str) -> Option<String> {
    let t = text.trim().trim_end_matches('/');
    let web = t.starts_with("https://") || t.starts_with("http://");
    let code = t.strip_prefix("mero://g/").or_else(|| if web { t.rsplit_once("/g/").map(|(_, c)| c) } else { None })?;
    (code.len() == 8 && code.chars().all(|c| c.is_ascii_alphanumeric())).then(|| code.to_owned())
}

/// False for a step the site could never accept; those are dropped rather than left to block the outbox.
fn sendable(s: &OutboxStep) -> bool {
    let value = s.value.as_deref().map(str::trim).unwrap_or_default();
    match s.kind.as_str() {
        "add" | "remove" => !value.is_empty(),
        "rename" => !value.is_empty() && value.chars().count() <= MAX_NAME,
        _ => false,
    }
}

pub struct Groups {
    http: Client,
    pub site: String,
    library: Arc<Library>,
    /// One sync per playlist at a time.
    locks: std::sync::Mutex<HashMap<String, Arc<Mutex<()>>>>,
}

impl Groups {
    pub fn new(site: String, library: Arc<Library>) -> Self {
        Self { http: Client::builder().timeout(Duration::from_secs(20)).build().expect("a client"), site, library, locks: Default::default() }
    }

    pub fn link(&self, code: &str) -> String {
        format!("{}/g/{code}", self.site)
    }

    fn lock_for(&self, id: &str) -> Arc<Mutex<()>> {
        self.locks.lock().unwrap().entry(id.into()).or_default().clone()
    }

    async fn call(&self, req: reqwest::RequestBuilder) -> Result<serde_json::Value, GroupError> {
        let res = req.send().await.map_err(|_| GroupError::Network)?;
        match res.status() {
            StatusCode::OK => res.json().await.map_err(|_| GroupError::Network),
            StatusCode::NOT_FOUND => Err(GroupError::Gone),
            StatusCode::BAD_REQUEST => Err(GroupError::Rejected),
            _ => Err(GroupError::Network),
        }
    }

    async fn steps(&self, code: &str, since: i64) -> Result<Page, GroupError> {
        let v = self.call(self.http.get(format!("{}/api/g/{code}?since={since}", self.site))).await?;
        serde_json::from_value(v).map_err(|_| GroupError::Network)
    }

    async fn fetch_all(&self, code: &str, since: i64) -> Result<Vec<Page>, GroupError> {
        let (mut pages, mut from) = (Vec::new(), since);
        loop {
            let page = self.steps(code, from).await?;
            from = page.steps.last().map_or(from, |s| s.seq);
            let more = page.more && !page.steps.is_empty();
            pages.push(page);
            if !more {
                return Ok(pages);
            }
        }
    }

    async fn send(&self, code: &str, steps: &[OutboxStep]) -> Result<i64, GroupError> {
        let mut head = 0;
        for chunk in steps.chunks(MAX_STEPS) {
            let body = json!({ "steps": chunk.iter().map(|s| json!({ "opId": s.op_id, "kind": s.kind, "value": s.value })).collect::<Vec<_>>() });
            head = self.call(self.http.post(format!("{}/api/g/{code}/steps", self.site)).json(&body)).await?["head"].as_i64().ok_or(GroupError::Network)?;
        }
        Ok(head)
    }

    /// Sends this PC's steps and clears them. A step the site would refuse is dropped first; if the site still refuses the
    /// batch, they go one by one and only the refused one is dropped, so one bad step never stops a playlist syncing.
    async fn send_outbox(&self, id: &str, code: &str) -> Result<(), GroupError> {
        let steps = self.library.outbox(id).map_err(|_| GroupError::Network)?;
        let (good, bad): (Vec<OutboxStep>, Vec<OutboxStep>) = steps.into_iter().filter(|s| s.kind != "cover").partition(sendable);
        let _ = self.library.clear_outbox(&bad.iter().map(|s| s.op_id.clone()).collect::<Vec<_>>());
        if good.is_empty() {
            return Ok(());
        }
        match self.send(code, &good).await {
            Ok(_) => {}
            Err(GroupError::Rejected) => {
                for step in &good {
                    match self.send(code, std::slice::from_ref(step)).await {
                        Ok(_) | Err(GroupError::Rejected) => {}
                        Err(e) => return Err(e),
                    }
                    let _ = self.library.clear_outbox(std::slice::from_ref(&step.op_id));
                }
                return Ok(());
            }
            Err(e) => return Err(e),
        }
        let _ = self.library.clear_outbox(&good.into_iter().map(|s| s.op_id).collect::<Vec<_>>());
        Ok(())
    }

    /// Turns a playlist into a group playlist; the link to send friends.
    pub async fn make_group(&self, id: &str) -> Result<String, GroupError> {
        let gate = self.lock_for(id);
        let _one = gate.lock().await;
        let playlist = self.library.playlist(id).ok().flatten().ok_or(GroupError::Gone)?;
        if let Some(code) = playlist.group_code {
            return Ok(self.link(&code));
        }
        let uploaded: Vec<String> = self.library.playlist_songs(id).unwrap_or_default().into_iter().map(|s| s.id).collect();
        if uploaded.is_empty() {
            return Err(GroupError::Empty);
        }
        let name: String = playlist.name.trim().chars().take(MAX_NAME).collect();
        let first: Vec<&String> = uploaded.iter().take(MAX_STEPS).collect();
        let made = self.call(self.http.post(format!("{}/api/g", self.site)).json(&json!({ "name": name, "ids": first }))).await?;
        let code = made["code"].as_str().ok_or(GroupError::Network)?.to_owned();
        let mut head = made["head"].as_i64().unwrap_or(0);
        let rest: Vec<OutboxStep> = uploaded.iter().skip(MAX_STEPS).map(|s| OutboxStep { op_id: crate::sync::crypto::new_token(), kind: "add".into(), value: Some(s.clone()) }).collect();
        if !rest.is_empty() {
            head = self.send(&code, &rest).await?;
        }
        // edits made while the group was being made had no group to go to: queue the difference now
        let _ = self.library.set_group(id, Some(&code), head);
        let now: Vec<String> = self.library.playlist_songs(id).unwrap_or_default().into_iter().map(|s| s.id).collect();
        for s in now.iter().filter(|s| !uploaded.contains(s)) {
            let _ = self.library.queue_step(id, "add", Some(s));
        }
        for s in uploaded.iter().filter(|s| !now.contains(s)) {
            let _ = self.library.queue_step(id, "remove", Some(s));
        }
        Ok(self.link(&code))
    }

    /// What a group link holds, without joining it: its name and song ids.
    pub async fn preview(&self, code: &str) -> Result<(String, Vec<String>), GroupError> {
        let pages = self.fetch_all(code, 0).await?;
        let steps: Vec<Step> = pages.iter().flat_map(|p| p.steps.clone()).collect();
        Ok((pages[0].name.clone(), merge(&[], &steps, &[]).song_ids))
    }

    /// Joins the group behind the code; the local playlist's id (the one already here if joined before).
    pub async fn join<F, Fut>(&self, code: &str, resolve: F) -> Result<String, GroupError>
    where
        F: Fn(Vec<String>) -> Fut,
        Fut: Future<Output = Vec<crate::music::models::Song>>,
    {
        if let Some(have) = self.library.playlist_by_group(code).ok().flatten() {
            return Ok(have.id);
        }
        let pages = self.fetch_all(code, 0).await?;
        let id = self.library.create_playlist(&pages[0].name, &[]).map_err(|_| GroupError::Network)?;
        let _ = self.library.set_group(&id, Some(code), 0);
        if let Err(e) = self.apply(&id, code, &pages, resolve).await {
            let _ = self.library.delete_playlist(&id);
            return Err(e);
        }
        Ok(id)
    }

    /// Sends this PC's edits and takes in everyone else's; how many songs arrived.
    pub async fn sync<F, Fut>(&self, id: &str, resolve: F) -> Result<usize, GroupError>
    where
        F: Fn(Vec<String>) -> Fut,
        Fut: Future<Output = Vec<crate::music::models::Song>>,
    {
        let gate = self.lock_for(id);
        let _one = gate.lock().await;
        let Some(playlist) = self.library.playlist(id).ok().flatten() else { return Ok(0) };
        let Some(code) = playlist.group_code else { return Ok(0) };
        self.send_outbox(id, &code).await?;
        let pages = self.fetch_all(&code, playlist.group_seq).await?;
        Ok(self.apply(id, &code, &pages, resolve).await?.added)
    }

    /// Stops syncing; the songs stay as an ordinary playlist.
    pub async fn leave(&self, id: &str) {
        let gate = self.lock_for(id);
        let _one = gate.lock().await;
        let _ = self.library.set_group(id, None, 0);
        let _ = self.library.clear_outbox_of(id);
    }

    /// Fetches details for songs this PC has not got (outside any transaction), then merges and writes the playlist.
    async fn apply<F, Fut>(&self, id: &str, code: &str, pages: &[Page], resolve: F) -> Result<Merged, GroupError>
    where
        F: Fn(Vec<String>) -> Fut,
        Fut: Future<Output = Vec<crate::music::models::Song>>,
    {
        let l = &self.library;
        let steps: Vec<Step> = pages.iter().flat_map(|p| p.steps.clone()).collect();
        let here: Vec<String> = l.playlist_songs(id).unwrap_or_default().into_iter().map(|s| s.id).collect();
        let mut wanted: Vec<String> = steps.iter().filter(|s| s.kind == "add").filter_map(|s| s.value.clone()).chain(here.iter().cloned()).collect();
        wanted.sort();
        wanted.dedup();
        let unknown: Vec<String> = wanted.into_iter().filter(|w| l.needs_details(w).unwrap_or(true)).collect();
        if !unknown.is_empty() {
            // one that cannot be looked up still gets a row (apply_group makes it), shown as unavailable
            for song in resolve(unknown).await {
                let _ = l.fill_placeholder(&song);
            }
        }
        let pending: Vec<(String, Option<String>)> = l.outbox(id).unwrap_or_default().into_iter().filter(|s| s.kind != "cover").map(|s| (s.kind, s.value)).collect();
        let here: Vec<String> = l.playlist_songs(id).unwrap_or_default().into_iter().map(|s| s.id).collect();
        let merged = merge(&here, &steps, &pending);
        let seq = steps.last().map_or_else(|| l.playlist(id).ok().flatten().map_or(0, |p| p.group_seq), |s| s.seq);
        l.apply_group(id, &merged.song_ids, merged.name.as_deref(), code, seq).map_err(|_| GroupError::Network)?;
        Ok(merged)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn step(seq: i64, kind: &str, value: &str) -> Step {
        Step { seq, kind: kind.into(), value: Some(value.into()) }
    }

    fn ids(v: &[&str]) -> Vec<String> {
        v.iter().map(|s| (*s).to_owned()).collect()
    }

    #[test]
    fn the_newest_step_about_a_song_decides() {
        let m = merge(&ids(&["a", "b"]), &[step(1, "add", "c"), step(2, "remove", "a"), step(3, "add", "a"), step(4, "rename", "Road trip")], &[]);
        assert_eq!(m.song_ids, ids(&["b", "c", "a"]));
        assert_eq!((m.name.as_deref(), m.added, m.cover_changed), (Some("Road trip"), 1, false));
    }

    #[test]
    fn this_pcs_pending_edits_go_last() {
        let m = merge(&ids(&["a"]), &[step(1, "remove", "a")], &[("add".into(), Some("a".into()))]);
        assert_eq!(m.song_ids, ids(&["a"]));
    }

    #[test]
    fn reads_group_links() {
        assert_eq!(parse_link("https://meroapp.pages.dev/g/Ab12Cd34").as_deref(), Some("Ab12Cd34"));
        assert_eq!(parse_link("mero://g/Ab12Cd34/").as_deref(), Some("Ab12Cd34"));
        assert_eq!(parse_link("https://meroapp.pages.dev/f/Ab12Cd34"), None);
        assert_eq!(parse_link("Ab12Cd34"), None);
    }

    #[test]
    fn steps_the_site_would_refuse_are_not_sent() {
        let s = |kind: &str, value: Option<&str>| OutboxStep { op_id: "x".into(), kind: kind.into(), value: value.map(str::to_owned) };
        assert!(sendable(&s("add", Some("dQw4w9WgXcQ"))));
        assert!(!sendable(&s("add", None)));
        assert!(!sendable(&s("rename", Some(&"x".repeat(81)))));
        assert!(!sendable(&s("cover", None)));
    }
}
