//! The real YouTube, anonymously. Runs only when MERO_YT=1 and MERO_YTDLP names a yt-dlp.exe.
use std::time::{Duration, Instant};

use mero_core::{music::{fetch::{AudioSource, Want, YouTube}, ytdlp::YtDlp}, playback::decode::Decoder};

#[tokio::test]
async fn songs_are_fetched_whole_and_play() {
    let (Ok(_), Ok(exe)) = (std::env::var("MERO_YT"), std::env::var("MERO_YTDLP")) else { return };
    let yt = YouTube::new(exe.clone().into());
    let dir = tempfile::tempdir().unwrap();
    for id in ["fJ9rUzIMcZQ", "yKNxeF4KMsY", "oud5iUXMP_0", "kb_6Vz-k7Wc", "XA_uBJjutgc", "pyQHOWv2lpQ", "zAkfge4H3zo", "04854XqcfCY", "7pOr3dBFAeY", "34d2f8TYkaE"] {
        let (dest, t) = (dir.path().join(id).with_extension("m4a"), Instant::now());
        yt.fetch(id, &dest, Want::default(), &Default::default()).await.unwrap();
        let d = Decoder::open(&dest).unwrap();
        println!("{id}: {:.1}s to fetch, lasts {:?}", t.elapsed().as_secs_f64(), d.duration());
        assert!(d.duration() > Duration::from_secs(60));
    }
    assert_eq!(std::fs::read_dir(dir.path()).unwrap().count(), 10, "something half-written was left behind");

    // the slow way, on its own (it may be refused too, so it gets a few goes)
    let (alone, dest) = (YtDlp::new(exe.into()), dir.path().join("alone.m4a"));
    let mut tries = 0;
    while let Err(e) = alone.fetch("fJ9rUzIMcZQ", &dest).await {
        tries += 1;
        assert!(tries < 4, "{e}");
    }
    assert!(Decoder::open(&dest).unwrap().duration() > Duration::from_secs(300));
}

/// How reliable fetching is, over 60 songs of every kind. Runs only when MERO_YT=many.
#[tokio::test]
async fn sixty_songs_of_every_kind_arrive() {
    use mero_core::music::{innertube::InnerTube, models::ItemKind};
    let (Ok("many"), Ok(exe)) = (std::env::var("MERO_YT").as_deref(), std::env::var("MERO_YTDLP")) else { return };
    let (search, yt, dir) = (InnerTube::new("IN".into()), YouTube::new(exe.into()), tempfile::tempdir().unwrap());
    let kinds = [
        "arijit singh hits", "kumar sanu 90s", "kishore kumar", "lata mangeshkar old", "ap dhillon", "anirudh tamil", "telugu hits", "bengali rabindra sangeet", "ghazal jagjit singh", "bhajan",
        "global hits", "beatles", "jazz 1959", "classical piano", "metal", "kpop", "lofi instrumental", "indie folk unsigned", "ambient drone", "podcast theme",
    ];
    let (mut took, mut failed) = (Vec::new(), Vec::new());
    for kind in kinds {
        for song in search.search(kind, ItemKind::Song).await.unwrap().into_iter().take(3) {
            let (dest, t) = (dir.path().join(&song.id).with_extension("m4a"), Instant::now());
            match yt.fetch(&song.id, &dest, Want::default(), &Default::default()).await {
                Ok(()) => {
                    took.push(t.elapsed().as_secs_f64());
                    Decoder::open(&dest).unwrap_or_else(|e| panic!("{} came but does not play: {e}", song.id));
                }
                Err(e) => failed.push(format!("{} ({kind}): {e}", song.id)),
            }
            tokio::time::sleep(Duration::from_millis(1500)).await;
        }
    }
    took.sort_by(f64::total_cmp);
    println!("{} of {} arrived; median {:.1}s, nine in ten under {:.1}s, slowest {:.1}s; failed: {failed:?}", took.len(), took.len() + failed.len(), took[took.len() / 2], took[took.len() * 9 / 10], took[took.len() - 1]);
    assert!(failed.len() * 30 <= took.len() + failed.len(), "more than one in thirty failed");
}

/// Opus comes from YouTube in a WebM file: it has to open, say how long it is, and seek. Runs only when MERO_YT=1.
#[tokio::test]
async fn an_opus_song_is_fetched_decodes_and_seeks() {
    if std::env::var("MERO_YT").is_err() {
        return;
    }
    let dir = tempfile::tempdir().unwrap();
    let dest = dir.path().join("opus.m4a");
    let want = Want::from_words(Some("opus"), Some("high"));
    YouTube::new(std::env::var("MERO_YTDLP").unwrap_or_default().into()).fetch("fJ9rUzIMcZQ", &dest, want, &Default::default()).await.unwrap();
    assert_eq!(&std::fs::read(&dest).unwrap()[..4], [0x1a, 0x45, 0xdf, 0xa3], "not the WebM asked for");
    let mut d = Decoder::open(&dest).unwrap();
    assert!(d.duration() > Duration::from_secs(300), "{:?}", d.duration());
    d.seek(Duration::from_secs(200)).unwrap();
    let mut left = 0;
    while let Some(chunk) = d.next_chunk() {
        left += chunk.len();
    }
    let seconds = left as f64 / (d.sample_rate() as f64 * d.channels() as f64);
    let expected = d.duration().as_secs_f64() - 200.;
    assert!((seconds - expected).abs() < 2., "{seconds} left, {expected} expected");
}

/// Bad moments: the way to YouTube goes silent while Mero is open, then one connection in four does. Runs only when MERO_BAD names
/// a proxy that can do that (it is told on its own address), with HTTPS_PROXY set to the same.
#[tokio::test]
async fn songs_still_come_quickly_when_connections_go_silent() {
    let (Ok(bad), Ok(exe)) = (std::env::var("MERO_BAD"), std::env::var("MERO_YTDLP")) else { return };
    let tell = async |what: &str| reqwest::Client::builder().no_proxy().build().unwrap().get(format!("{bad}{what}")).send().await.unwrap().text().await.unwrap();
    let (yt, dir) = (YouTube::new(exe.into()), tempfile::tempdir().unwrap());
    let fetch = async |id: &str| {
        let (dest, t) = (dir.path().join(id).with_extension("m4a"), Instant::now());
        let ended = yt.fetch(id, &dest, Want::default(), &Default::default()).await;
        (t.elapsed().as_secs_f64(), ended)
    };
    println!("all well: {:?}", fetch("fJ9rUzIMcZQ").await);
    // several at once, so that several connections are left open and all of them go silent
    println!("at once: {:?}", tokio::join!(fetch("34d2f8TYkaE"), fetch("7pOr3dBFAeY"), fetch("04854XqcfCY"), fetch("zAkfge4H3zo")));
    tell("/freeze").await;
    let silent = fetch("yKNxeF4KMsY").await;
    println!("after going silent: {silent:?}");
    assert!(silent.0 < 10.);
    tell("/p/25").await;
    let mut took = Vec::new();
    for id in ["oud5iUXMP_0", "kb_6Vz-k7Wc", "XA_uBJjutgc", "pyQHOWv2lpQ", "zAkfge4H3zo", "04854XqcfCY", "7pOr3dBFAeY", "34d2f8TYkaE"] {
        let (t, ended) = fetch(id).await;
        println!("one in four silent: {t:.1}s {ended:?}");
        took.push(t);
    }
    print!("proxy: {}", tell("/ok").await);
    assert!(took.iter().all(|t| *t < 10.), "{took:?}");
}
