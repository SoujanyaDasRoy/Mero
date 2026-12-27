//! Friends and group playlists while the app runs: tells friends what plays here (on a change, and a heartbeat), looks at
//! friends every 20 s (so requests and listen asks show up), and while listening along follows the host every 4 s. Any
//! song chosen here by hand ends listening along.

use std::{sync::Arc, time::Duration};

use mero_core::{
    data::local_songs::is_local,
    music::models::Song,
    playback::{engine::Status, recorder::Origin},
    social::{
        friends::{FriendError, FriendsApi, ListenStep, Overview, Presence, Sent, next_step, should_send},
        groups::{GroupError, Groups},
        share::Shares,
    },
};
use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager, State, async_runtime};
use tokio::sync::Mutex;

use crate::{Mero, commands::Failure};

type Answer<T> = Result<T, Failure>;

pub struct Social {
    pub friends: FriendsApi,
    pub groups: Groups,
    pub shares: Shares,
    last: Mutex<Option<Overview>>,
    sent: Mutex<Option<Sent>>,
    listeners: std::sync::atomic::AtomicI64,
    /// The song listening along put on; another one playing means the person chose it.
    expected: Mutex<Option<String>>,
    /// The friend this PC stopped following, until the site has heard it too.
    left: Mutex<Option<i64>>,
    /// True while following a friend who said yes: their player chooses what comes next, so autoplay waits.
    pub following: std::sync::atomic::AtomicBool,
}

impl Social {
    pub fn new(site: String, library: Arc<mero_core::data::library::Library>) -> Self {
        Self {
            friends: FriendsApi::new(site.clone()),
            groups: Groups::new(site.clone(), library),
            shares: Shares::new(site),
            last: Mutex::new(None),
            sent: Mutex::new(None),
            listeners: 0.into(),
            expected: Mutex::new(None),
            left: Mutex::new(None),
            following: false.into(),
        }
    }
}

pub fn token(app: &AppHandle) -> Option<String> {
    let mero = app.state::<Mero>();
    if !mero.sync.allowed {
        return None;
    }
    mero.sync.id.account().map(|a| a.token)
}

/// Title, artist and cover for songs known only by id (a friend added them to a group playlist), four at a time.
pub async fn resolve(app: AppHandle, ids: Vec<String>) -> Vec<Song> {
    use futures::StreamExt;
    futures::stream::iter(ids)
        .map(|id| {
            let app = app.clone();
            async move {
                let mero = app.state::<Mero>();
                mero.yt.radio(&id, None).await.ok()?.songs.into_iter().find(|s| s.id == id)
            }
        })
        .buffer_unordered(4)
        .filter_map(|s| async { s })
        .collect()
        .await
}

/// Every group playlist catches up with its friends; one failing does not stop the others. How many songs arrived.
pub async fn sync_groups(app: &AppHandle) -> usize {
    let mero = app.state::<Mero>();
    let groups: Vec<String> = mero.library.playlists().unwrap_or_default().into_iter().filter(|p| p.group_code.is_some()).map(|p| p.id).collect();
    let mut arrived = 0;
    for id in groups {
        let app2 = app.clone();
        arrived += mero.social.groups.sync(&id, move |ids| resolve(app2.clone(), ids)).await.unwrap_or(0);
    }
    arrived
}

async fn refresh(app: &AppHandle) -> Option<Overview> {
    let token = token(app)?;
    let mut overview = app.state::<Mero>().social.friends.overview(&token).await.ok()?;
    let social = &app.state::<Mero>().social;
    let gone = *social.left.lock().await;
    if gone.is_some() && overview.following.as_ref().map(|f| f.host.id) == gone {
        // the site can lag behind a person who left, or have missed it: it is told again, and never brings the friend back
        overview.following = None;
        let _ = social.friends.end_listen(&token, gone.unwrap_or_default()).await;
    } else {
        *social.left.lock().await = None;
    }
    social.following.store(overview.following.as_ref().is_some_and(|f| f.state == "on"), std::sync::atomic::Ordering::Relaxed);
    *social.last.lock().await = Some(overview.clone());
    let _ = app.emit("friends", &overview);
    Some(overview)
}

/// What plays here, told to friends (unless sharing is off, or it is a file on this PC).
async fn report(app: &AppHandle) {
    let Some(token) = token(app) else { return };
    let mero = app.state::<Mero>();
    let social = &mero.social;
    if social.last.lock().await.as_ref().is_some_and(|o| !o.me.share) {
        return;
    }
    let state = mero.player.state();
    let Some(song) = state.song.clone().filter(|s| !is_local(&s.id)) else { return };
    let playing = state.status == Status::Playing;
    let now = mero_core::data::library::now_ms();
    let pos = state.position_at(now) as i64;
    let mut sent = social.sent.lock().await;
    if !should_send(sent.as_ref(), &song.id, pos, playing, now, social.listeners.load(std::sync::atomic::Ordering::Relaxed)) {
        return;
    }
    *sent = Some(Sent { video: song.id.clone(), pos, playing, at: now });
    drop(sent);
    let presence = Presence { video: song.id, title: song.title, artist: song.artist, thumb: song.thumbnail_url, dur: state.duration_ms as i64, pos, playing, at: 0 };
    match social.friends.put_presence(&token, &presence).await {
        Ok(n) => social.listeners.store(n, std::sync::atomic::Ordering::Relaxed),
        Err(_) => *social.sent.lock().await = None,
    }
}

/// Stops following: over here at once, and the site hears it as soon as it can (`refresh` tells it).
async fn leave(app: &AppHandle, host: i64) {
    let social = &app.state::<Mero>().social;
    *social.left.lock().await = Some(host);
    *social.expected.lock().await = None;
    social.following.store(false, std::sync::atomic::Ordering::Relaxed);
    if let Some(o) = social.last.lock().await.as_mut() {
        o.following = None;
        let _ = app.emit("friends", &*o);
    }
    refresh(app).await;
}

/// Stops following whoever this PC follows, if anyone.
pub async fn stop_following(app: AppHandle) {
    let host = app.state::<Mero>().social.last.lock().await.as_ref().and_then(|o| o.following.as_ref()).map(|f| f.host.id);
    if let Some(host) = host {
        leave(&app, host).await;
    }
}

/// Whether following this friend is over: Stop was pressed, or the person put on something else (which ends it).
async fn has_left(app: &AppHandle, host: i64) -> bool {
    let mero = app.state::<Mero>();
    if mero.social.last.lock().await.as_ref().and_then(|o| o.following.as_ref()).map(|f| f.host.id) != Some(host) {
        return true;
    }
    let state = mero.player.state();
    let chose = match (mero.social.expected.lock().await.as_ref(), state.song.as_ref()) {
        (Some(want), Some(now)) => &now.id != want && state.status != Status::Idle,
        _ => false,
    };
    if chose {
        leave(app, host).await;
    }
    chose
}

/// While listening along: one step towards the host's player.
async fn follow(app: &AppHandle) {
    let Some(token) = token(app) else { return };
    let mero = app.state::<Mero>();
    let social = &mero.social;
    let Some(host) = social.last.lock().await.as_ref().and_then(|o| o.following.clone()) else { return };
    let host = host.host.id;
    if has_left(app, host).await {
        return;
    }
    let Ok(poll) = social.friends.poll(&token, host).await else { return };
    // the person may have picked a song, or pressed Stop, while the site was answering
    if has_left(app, host).await {
        return;
    }
    let Some((true, site_now, presence)) = poll else {
        if poll.is_none() {
            *social.expected.lock().await = None;
            refresh(app).await;
        }
        return;
    };
    let state = mero.player.state();
    let mut expected = social.expected.lock().await;
    let my_song = state.song.as_ref().map(|s| s.id.as_str());
    if let (Some(p), Some(mine)) = (&presence, my_song)
        && p.video == mine
    {
        *expected = Some(mine.to_owned());
    }
    let now = mero_core::data::library::now_ms();
    let my_pos = state.position_at(now) as i64;
    match next_step(presence.as_ref(), site_now, my_song, my_pos, state.status == Status::Playing) {
        ListenStep::Play { video, at_ms, playing } => {
            let p = presence.expect("a step to play comes from a presence");
            *expected = Some(video.clone());
            let song = Song { id: video, title: p.title, artist: p.artist, album: String::new(), duration_sec: (p.dur / 1000) as u32, thumbnail_url: p.thumb };
            mero.player.play(&[song], 0, Origin::ListenAlong);
            if at_ms > 2_000 {
                mero.player.seek(Duration::from_millis(at_ms as u64 + 1_000)); // loading takes about a second
            }
            if !playing {
                mero.player.pause();
            }
        }
        ListenStep::Seek(at) => mero.player.seek(Duration::from_millis(at as u64)),
        ListenStep::Pause | ListenStep::HostGone => mero.player.pause(),
        ListenStep::Resume(at) => {
            mero.player.seek(Duration::from_millis(at as u64));
            mero.player.resume();
        }
        ListenStep::Nothing => {}
    }
}

pub fn start(app: AppHandle) {
    let a = app.clone();
    async_runtime::spawn(async move {
        loop {
            refresh(&a).await;
            // 10 s: a friend asking to listen along should not wait long for an answer
            tokio::time::sleep(Duration::from_secs(if crate::quiet::is() { 20 } else { 10 })).await;
        }
    });
    let a = app.clone();
    async_runtime::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(if crate::quiet::is() { 8 } else { 2 })).await;
            report(&a).await;
        }
    });
    // every 2 s, so a new song on the friend's side starts here within a couple of seconds
    async_runtime::spawn(async move {
        loop {
            tokio::time::sleep(Duration::from_secs(2)).await;
            let following = app.state::<Mero>().social.last.lock().await.as_ref().is_some_and(|o| o.following.as_ref().is_some_and(|f| f.state == "on"));
            if following {
                follow(&app).await;
            }
        }
    });
}

// --- commands ---

fn fail(e: FriendError) -> Failure {
    Failure(e.to_string())
}

fn need(app: &AppHandle) -> Answer<String> {
    token(app).ok_or_else(|| fail(FriendError::LoggedOut))
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct FriendsNow {
    overview: Option<Overview>,
    link: Option<String>,
    signed_in: bool,
}

#[tauri::command]
pub async fn friends(app: AppHandle, mero: State<'_, Mero>) -> Answer<FriendsNow> {
    let overview = match token(&app) {
        Some(_) => refresh(&app).await.or(mero.social.last.lock().await.clone()),
        None => None,
    };
    Ok(FriendsNow { link: overview.as_ref().map(|o| mero.social.friends.link(&o.me.code)), signed_in: token(&app).is_some(), overview })
}

/// Runs one change, then reads friends again so the page shows it.
async fn change<F: Future<Output = Result<(), FriendError>>>(app: &AppHandle, work: F) -> Answer<()> {
    work.await.map_err(fail)?;
    refresh(app).await;
    Ok(())
}

#[tauri::command]
pub async fn friend_ask(app: AppHandle, mero: State<'_, Mero>, who: String) -> Answer<bool> {
    let t = need(&app)?;
    let made = mero.social.friends.ask(&t, &who).await.map_err(fail)?;
    refresh(&app).await;
    Ok(made)
}

#[tauri::command]
pub async fn friend_accept(app: AppHandle, mero: State<'_, Mero>, id: i64) -> Answer<()> {
    let t = need(&app)?;
    change(&app, mero.social.friends.accept(&t, id)).await
}

#[tauri::command]
pub async fn friend_remove(app: AppHandle, mero: State<'_, Mero>, id: i64) -> Answer<()> {
    let t = need(&app)?;
    change(&app, mero.social.friends.remove(&t, id)).await
}

#[tauri::command]
pub async fn friend_profile(app: AppHandle, mero: State<'_, Mero>, name: Option<String>, share: Option<bool>) -> Answer<()> {
    let t = need(&app)?;
    change(&app, mero.social.friends.set_me(&t, name.as_deref(), share)).await
}

#[tauri::command]
pub async fn listen_ask(app: AppHandle, mero: State<'_, Mero>, host: i64) -> Answer<()> {
    let t = need(&app)?;
    *mero.social.left.lock().await = None;
    *mero.social.expected.lock().await = None;
    change(&app, mero.social.friends.ask_to_listen(&t, host)).await
}

#[tauri::command]
pub async fn listen_allow(app: AppHandle, mero: State<'_, Mero>, follower: i64) -> Answer<()> {
    let t = need(&app)?;
    *mero.social.sent.lock().await = None; // the new listener hears where this player is at once
    change(&app, mero.social.friends.allow_listen(&t, follower)).await
}

#[tauri::command]
pub async fn listen_end(app: AppHandle, mero: State<'_, Mero>, other: i64) -> Answer<()> {
    let t = need(&app)?;
    if mero.social.last.lock().await.as_ref().and_then(|o| o.following.as_ref()).is_some_and(|f| f.host.id == other) {
        leave(&app, other).await;
        return Ok(());
    }
    change(&app, mero.social.friends.end_listen(&t, other)).await
}

fn group_fail(e: GroupError) -> Failure {
    Failure(e.to_string())
}

/// Shares a playlist as a group playlist; the link for friends.
#[tauri::command]
pub async fn group_make(app: AppHandle, mero: State<'_, Mero>, id: String) -> Answer<String> {
    mero.sync.allowed.then_some(()).ok_or_else(|| Failure("Group playlists are off in this test copy of Mero.".into()))?;
    let link = mero.social.groups.make_group(&id).await.map_err(group_fail)?;
    mero.changed(&app);
    Ok(link)
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GroupPreview {
    code: String,
    name: String,
    count: usize,
}

#[tauri::command]
pub async fn group_preview(mero: State<'_, Mero>, link: String) -> Answer<Option<GroupPreview>> {
    let Some(code) = mero_core::social::groups::parse_link(&link) else { return Ok(None) };
    let (name, ids) = mero.social.groups.preview(&code).await.map_err(group_fail)?;
    Ok(Some(GroupPreview { code, name, count: ids.len() }))
}

/// Joins a group playlist; the local playlist's id.
#[tauri::command]
pub async fn group_join(app: AppHandle, mero: State<'_, Mero>, code: String) -> Answer<String> {
    mero.sync.allowed.then_some(()).ok_or_else(|| Failure("Group playlists are off in this test copy of Mero.".into()))?;
    let app2 = app.clone();
    let id = mero.social.groups.join(&code, move |ids| resolve(app2.clone(), ids)).await.map_err(group_fail)?;
    mero.changed(&app);
    Ok(id)
}

#[tauri::command]
pub async fn group_leave(app: AppHandle, mero: State<'_, Mero>, id: String) -> Answer<()> {
    mero.social.groups.leave(&id).await;
    mero.changed(&app);
    Ok(())
}

#[tauri::command]
pub async fn group_sync(app: AppHandle, mero: State<'_, Mero>, id: String) -> Answer<usize> {
    mero.sync.allowed.then_some(()).ok_or_else(|| Failure("Group playlists are off in this test copy of Mero.".into()))?;
    let app2 = app.clone();
    let n = mero.social.groups.sync(&id, move |ids| resolve(app2.clone(), ids)).await.map_err(group_fail)?;
    let _ = app.emit("library", ());
    Ok(n)
}

#[tauri::command]
pub fn group_link(mero: State<Mero>, id: String) -> Option<String> {
    mero.library.playlist(&id).ok().flatten()?.group_code.map(|c| mero.social.groups.link(&c))
}
