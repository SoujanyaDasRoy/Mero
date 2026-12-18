//! Friends, Listen Along and group playlists against a local share site (MERO_SITE, never the live one).

use std::sync::Arc;

use mero_core::{
    data::library::Library,
    music::models::Song,
    social::{
        friends::{FriendsApi, Presence, parse_friend_link},
        groups::{Groups, parse_link},
    },
    sync::{api::IdApi, crypto, id::MeroId, state::LibraryState, store::MeroIdStore},
};

async fn person(name: &str, site: &str, dir: &std::path::Path) -> (Arc<Library>, String) {
    let library = Arc::new(Library::in_memory().unwrap());
    let state = LibraryState { library: library.clone(), covers: dir.join("covers") };
    let id = MeroId::new(IdApi::at(site.into()), MeroIdStore::new(dir.join(format!("{name}.json"))), state, name.into());
    id.ensure_and_sync().await.unwrap();
    (library, id.account().unwrap().token)
}

fn song(id: &str) -> Song {
    Song { id: id.into(), title: format!("Song {id}"), artist: "Artist".into(), album: String::new(), duration_sec: 200, thumbnail_url: None }
}

#[tokio::test]
async fn friends_listen_along_and_share_a_playlist() {
    let Ok(site) = std::env::var("MERO_SITE") else { return };
    assert!(!site.contains("pages.dev"), "point this at a local site");
    let dir = std::env::temp_dir().join(format!("mero-live-social-{}", crypto::new_device_id()));
    let api = FriendsApi::new(site.clone());
    let (a_lib, a) = person("Asha", &site, &dir).await;
    let (b_lib, b) = person("Bilal", &site, &dir).await;

    // friends by link: B asks with A's link, A accepts
    let a_code = api.overview(&a).await.unwrap().me.code;
    assert_eq!(parse_friend_link(&api.link(&a_code)).as_deref(), Some(&*a_code));
    assert!(!api.ask(&b, &api.link(&a_code)).await.unwrap(), "a request, not yet a friendship");
    let incoming = api.overview(&a).await.unwrap().incoming;
    assert_eq!(incoming.len(), 1);
    api.accept(&a, incoming[0].id).await.unwrap();
    let a_seen_by_b = api.overview(&b).await.unwrap().friends;
    assert_eq!(a_seen_by_b.len(), 1);
    let a_id = a_seen_by_b[0].id;

    // A plays; B sees it, asks to listen along, A says yes, B's poll gives what to follow
    api.set_me(&a, Some("Asha"), Some(true)).await.unwrap();
    let playing = Presence { video: "dQw4w9WgXcQ".into(), title: "Song".into(), artist: "Artist".into(), thumb: None, dur: 213_000, pos: 30_000, playing: true, at: 0 };
    api.put_presence(&a, &playing).await.unwrap();
    let seen = api.overview(&b).await.unwrap().friends[0].presence.clone().unwrap();
    assert_eq!((seen.video.as_str(), seen.playing), ("dQw4w9WgXcQ", true));
    api.ask_to_listen(&b, a_id).await.unwrap();
    let asks = api.overview(&a).await.unwrap().listen_asks;
    assert_eq!(asks.len(), 1);
    api.allow_listen(&a, asks[0].id).await.unwrap();
    let (on, _, host) = api.poll(&b, a_id).await.unwrap().unwrap();
    assert!(on);
    assert_eq!(host.unwrap().video, "dQw4w9WgXcQ");
    assert_eq!(api.put_presence(&a, &playing).await.unwrap(), 1, "A hears one listener");
    api.end_listen(&b, a_id).await.unwrap();
    assert!(!matches!(api.poll(&b, a_id).await.unwrap(), Some((true, _, _))), "listening along ended");

    // a group playlist: A makes it, B joins by link, both edit, both end up the same
    let a_groups = Groups::new(site.clone(), a_lib.clone());
    let b_groups = Groups::new(site.clone(), b_lib.clone());
    let resolve = |ids: Vec<String>| async move { ids.iter().map(|i| song(i)).collect::<Vec<_>>() };
    let list = a_lib.create_playlist("Road trip", &[song("aaaaaaaaaaa"), song("bbbbbbbbbbb")]).unwrap();
    let link = a_groups.make_group(&list).await.unwrap();
    let code = parse_link(&link).unwrap();
    let joined = b_groups.join(&code, resolve).await.unwrap();
    assert_eq!(b_lib.playlist_songs(&joined).unwrap().len(), 2);
    assert_eq!(b_lib.song("aaaaaaaaaaa").unwrap().unwrap().title, "Song aaaaaaaaaaa");
    b_lib.add_to_playlist(&joined, &song("ccccccccccc")).unwrap();
    a_lib.remove_from_playlist(&list, "aaaaaaaaaaa").unwrap();
    b_groups.sync(&joined, resolve).await.unwrap();
    assert_eq!(a_groups.sync(&list, resolve).await.unwrap(), 1, "C arrived at A");
    b_groups.sync(&joined, resolve).await.unwrap();
    let ids = |l: &Library, id: &str| l.playlist_songs(id).unwrap().into_iter().map(|s| s.id).collect::<Vec<_>>();
    assert_eq!(ids(&a_lib, &list), vec!["bbbbbbbbbbb", "ccccccccccc"]);
    assert_eq!(ids(&b_lib, &joined), vec!["bbbbbbbbbbb", "ccccccccccc"]);

    api.remove(&b, a_id).await.unwrap();
    assert!(api.overview(&a).await.unwrap().friends.is_empty());
    let _ = std::fs::remove_dir_all(dir);
}
