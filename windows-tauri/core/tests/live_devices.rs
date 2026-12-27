//! Two devices of one Mero ID and what plays on them, through a local share site (MERO_SITE, never the live one).

use std::{sync::{Arc, Mutex}, time::{Duration, Instant}};

use mero_core::{
    data::library::{Library, now_ms},
    social::live::{Bell, Device, Said, Told, stay},
    sync::{api::IdApi, crypto, id::MeroId, state::LibraryState, store::MeroIdStore},
};

/// A device: what it plays, and what it was told.
#[derive(Default)]
struct Mero { bell: Bell, plays: Mutex<Option<Said>>, told: Mutex<Vec<Told>>, sees: Mutex<Vec<Device>> }

fn open(site: &str, token: String) -> Arc<Mero> {
    let (d, site) = (Arc::new(Mero::default()), site.to_owned());
    let it = d.clone();
    tokio::spawn(async move {
        stay(&site, &it.bell, || Some(token.clone()), || it.plays.lock().unwrap().clone(), |t, all| {
            it.told.lock().unwrap().push(t);
            *it.sees.lock().unwrap() = all.to_vec();
        }).await
    });
    d
}

async fn until(what: &str, done: impl Fn() -> bool) {
    let t = Instant::now();
    while !done() {
        assert!(t.elapsed() < Duration::from_secs(8), "waited too long for: {what}");
        tokio::time::sleep(Duration::from_millis(5)).await;
    }
    println!("{what}: {} ms", t.elapsed().as_millis());
}

#[tokio::test]
async fn devices_hear_each_other() {
    let Ok(site) = std::env::var("MERO_SITE") else { return };
    assert!(!site.contains("pages.dev"), "point this at a local site");
    let dir = std::env::temp_dir().join(format!("mero-live-devices-{}", crypto::new_device_id()));
    let id = |name: &str| {
        let state = LibraryState { library: Arc::new(Library::in_memory().unwrap()), covers: dir.join("covers") };
        MeroId::new(IdApi::at(site.clone()), MeroIdStore::new(dir.join(format!("{name}.json"))), state, name.into())
    };
    let (phone_id, pc_id) = (id("Phone"), id("PC (Windows)"));
    phone_id.ensure_and_sync().await.unwrap();
    pc_id.log_in_with_code(&phone_id.account().unwrap().recovery_code).await.unwrap();

    let (phone, pc) = (open(&site, phone_id.account().unwrap().token), open(&site, pc_id.account().unwrap().token));
    until("both connected", || !phone.told.lock().unwrap().is_empty() && !pc.told.lock().unwrap().is_empty()).await;

    let song = Said { video: "dQw4w9WgXcQ".into(), title: "Khat".into(), artist: "Navjot Ahuja".into(), thumb: None, dur: 200_000, pos: 65_000, playing: true, speed: 1., at: now_ms() };
    *phone.plays.lock().unwrap() = Some(song.clone());
    phone.bell.player.notify_one();
    until("the PC sees the phone's song", || pc.sees.lock().unwrap().first().is_some_and(|d| d.title == "Khat" && d.name == "Phone" && d.status == "playing")).await;
    let off = pc.sees.lock().unwrap()[0].position_at(now_ms()) - (65_000 + now_ms() - song.at);
    assert!(off.abs() < 250, "{off} ms apart");

    pc.bell.take.notify_one();
    until("the phone is told to pause", || phone.told.lock().unwrap().contains(&Told::Pause)).await;
    assert!(!pc.told.lock().unwrap().contains(&Told::Pause));

    *phone.plays.lock().unwrap() = None;
    phone.bell.player.notify_one();
    until("the PC sees it stop", || pc.sees.lock().unwrap().is_empty()).await;
    phone_id.turn_off().await.unwrap();
    let _ = std::fs::remove_dir_all(dir);
}
