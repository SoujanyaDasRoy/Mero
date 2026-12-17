//! The real YouTube, anonymously. Runs only when MERO_YT=1 and MERO_YTDLP names a yt-dlp.exe.
use std::time::{Duration, Instant};

use mero_core::{music::{fetch::{AudioSource, YouTube}, ytdlp::YtDlp}, playback::decode::Decoder};

#[tokio::test]
async fn songs_are_fetched_whole_and_play() {
    let (Ok(_), Ok(exe)) = (std::env::var("MERO_YT"), std::env::var("MERO_YTDLP")) else { return };
    let yt = YouTube::new(exe.clone().into());
    let dir = tempfile::tempdir().unwrap();
    for id in ["fJ9rUzIMcZQ", "yKNxeF4KMsY", "oud5iUXMP_0", "kb_6Vz-k7Wc", "XA_uBJjutgc", "pyQHOWv2lpQ", "zAkfge4H3zo", "04854XqcfCY", "7pOr3dBFAeY", "34d2f8TYkaE"] {
        let (dest, t) = (dir.path().join(id).with_extension("m4a"), Instant::now());
        yt.fetch(id, &dest).await.unwrap();
        let d = Decoder::open(&dest).unwrap();
        println!("{id}: {:.1}s to fetch, lasts {:?}", t.elapsed().as_secs_f64(), d.duration());
        assert!(d.duration() > Duration::from_secs(60));
    }
    assert_eq!(std::fs::read_dir(dir.path()).unwrap().count(), 10, "something half-written was left behind");

    // the slow way, on its own (it may be refused too, so it gets a few goes)
    let (alone, dest) = (YtDlp { exe: exe.into() }, dir.path().join("alone.m4a"));
    let mut tries = 0;
    while let Err(e) = alone.fetch("fJ9rUzIMcZQ", &dest).await {
        tries += 1;
        assert!(tries < 4, "{e}");
    }
    assert!(Decoder::open(&dest).unwrap().duration() > Duration::from_secs(300));
}
