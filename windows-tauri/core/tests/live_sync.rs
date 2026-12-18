//! Mero ID and library sync against a real share site: a local `wrangler pages dev` (docs/share-site/cloudflare/README.md),
//! never the live one. Runs only when MERO_SITE is set, e.g. MERO_SITE=http://127.0.0.1:8788. Deletes what it makes.

use std::sync::Arc;

use mero_core::{
    data::library::Library,
    music::models::Song,
    sync::{
        api::{IdApi, IdError},
        crypto,
        id::MeroId,
        state::LibraryState,
        store::MeroIdStore,
    },
};
use serde_json::json;

fn device(name: &str, site: &str, dir: &std::path::Path) -> (Arc<Library>, MeroId) {
    let library = Arc::new(Library::in_memory().unwrap());
    let state = LibraryState { library: library.clone(), covers: dir.join(format!("{name} covers")) };
    let id = MeroId::new(IdApi::at(site.into()), MeroIdStore::new(dir.join(format!("{name}.json"))), state, name.into());
    (library, id)
}

#[tokio::test]
async fn devices_share_a_library_through_the_site() {
    let Ok(site) = std::env::var("MERO_SITE") else { return };
    assert!(!site.contains("pages.dev"), "this test makes and deletes Mero IDs: point it at a local site");
    let dir = std::env::temp_dir().join(format!("mero-live-sync-{}", crypto::new_device_id()));

    // A: likes a song, makes a playlist, picks an accent, and syncs (which makes its Mero ID)
    let (a_lib, a) = device("A PC", &site, &dir);
    let song = Song { id: "dQw4w9WgXcQ".into(), title: "Song ünïcode ✓".into(), artist: "Artist".into(), album: "Album".into(), duration_sec: 213, thumbnail_url: Some("https://i.ytimg.com/x.jpg".into()) };
    a_lib.toggle_liked(&song).unwrap();
    let list = a_lib.create_playlist("Live test", std::slice::from_ref(&song)).unwrap();
    a_lib.put_pref("accent", Some(&json!({ "t": "s", "v": "peach" }))).unwrap();
    a.ensure_and_sync().await.unwrap();
    let code = a.account().unwrap().recovery_code;

    // B: joins with the recovery code and gets all of it; what B has goes the other way
    let (b_lib, b) = device("B PC", &site, &dir);
    let other = Song { id: "kJQP7kiw5Fk".into(), title: "Other".into(), artist: "Someone".into(), album: String::new(), duration_sec: 200, thumbnail_url: None };
    b_lib.toggle_liked(&other).unwrap();
    b.log_in_with_code(&code).await.unwrap();
    let liked: Vec<String> = b_lib.liked().unwrap().into_iter().map(|s| s.id).collect();
    assert!(liked.contains(&"dQw4w9WgXcQ".to_owned()) && liked.contains(&"kJQP7kiw5Fk".to_owned()), "{liked:?}");
    assert_eq!(b_lib.song("dQw4w9WgXcQ").unwrap().unwrap().title, "Song ünïcode ✓");
    assert_eq!(b_lib.playlist_songs(&list).unwrap()[0].id, "dQw4w9WgXcQ");
    assert_eq!(b_lib.setting("accent").as_deref(), Some("peach"));
    a.sync().await.unwrap();
    assert!(a_lib.is_liked("kJQP7kiw5Fk").unwrap(), "B's like reached A");

    // a removal travels as a tombstone
    a_lib.toggle_liked(&song).unwrap();
    a.sync().await.unwrap();
    b.sync().await.unwrap();
    assert!(!b_lib.is_liked("dQw4w9WgXcQ").unwrap());

    // C: username and PIN
    let user = format!("mero.live.{}", &crypto::token_hash(&crypto::new_token())[..8]);
    a.set_credentials(&user, "123456").await.unwrap();
    let (c_lib, c) = device("C PC", &site, &dir);
    c.log_in(&user, "123456").await.unwrap();
    assert_eq!(c_lib.playlist_songs(&list).unwrap().len(), 1);
    assert!(matches!(device("D PC", &site, &dir).1.log_in(&user, "000000").await, Err(IdError::WrongPin { .. })));

    // E: "log in with your phone", with A standing in for the phone
    let (e_lib, e) = device("E PC", &site, &dir);
    let login = e.start_phone_login().await.unwrap();
    assert_eq!((login.code.len(), login.check.len()), (8, 4));
    let http = reqwest::Client::new();
    let phone = a.account().unwrap().token;
    let asked: serde_json::Value = http.get(format!("{site}/api/login/{}", login.code)).bearer_auth(&phone).send().await.unwrap().json().await.unwrap();
    assert_eq!(asked["name"], "E PC");
    let sealed = crypto::seal_to(asked["pub"].as_str().unwrap(), &code).unwrap();
    let approved = http.post(format!("{site}/api/login/{}/approve", login.code)).bearer_auth(&phone).json(&json!({ "sealed": sealed })).send().await.unwrap();
    assert!(approved.status().is_success(), "{}", approved.text().await.unwrap());
    assert!(e.finish_phone_login(login).await.unwrap());
    assert!(e_lib.is_liked("kJQP7kiw5Fk").unwrap());

    let me = a.me().await.unwrap();
    assert_eq!(me.username.as_deref(), Some(&*user));
    assert!(me.sessions.len() >= 4, "{me:?}");

    a.turn_off().await.unwrap();
    assert_eq!(b.me().await, Err(IdError::LoggedOut));
    let _ = std::fs::remove_dir_all(dir);
}
