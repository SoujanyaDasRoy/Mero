//! An episode plays while it is still downloading, with no network but this machine's.
use std::{io::Write, time::{Duration, Instant}};

use mero_core::{music::podcast::{Audio, Episodes}, playback::decode::Decoder};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::TcpListener};

/// 16-bit stereo silence: `seconds` of it, in a WAV file.
fn wav(seconds: u32) -> Vec<u8> {
    let data = seconds * 44_100 * 4;
    let mut w = Vec::new();
    w.extend(b"RIFF");
    w.extend((36 + data).to_le_bytes());
    w.extend(b"WAVEfmt ");
    w.extend(16u32.to_le_bytes());
    for v in [1u16, 2] { w.extend(v.to_le_bytes()); }
    w.extend(44_100u32.to_le_bytes());
    w.extend((44_100u32 * 4).to_le_bytes());
    for v in [4u16, 16] { w.extend(v.to_le_bytes()); }
    w.extend(b"data");
    w.extend(data.to_le_bytes());
    w.resize(w.len() + data as usize, 0);
    w
}

/// Serves `body` to whoever asks, a piece at a time, `gap` apart.
async fn serve(body: Vec<u8>, gap: Duration) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = format!("http://{}/episode.wav", listener.local_addr().unwrap());
    tokio::spawn(async move {
        loop {
            let (mut socket, _) = listener.accept().await.unwrap();
            let body = body.clone();
            tokio::spawn(async move {
                let mut ask = [0; 1024];
                let _ = socket.read(&mut ask).await;
                let head = format!("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len());
                if socket.write_all(head.as_bytes()).await.is_err() { return; }
                for piece in body.chunks(64 << 10) {
                    tokio::time::sleep(gap).await;
                    if socket.write_all(piece).await.is_err() { return; }
                }
            });
        }
    });
    address
}

#[tokio::test]
async fn an_episode_starts_long_before_it_has_all_arrived_and_ends_up_whole() {
    let body = wav(40); // 7 MB, sent over about 5 seconds
    let size = body.len() as u64;
    let url = serve(body, Duration::from_millis(45)).await;
    let dir = tempfile::tempdir().unwrap();
    let episodes = Episodes::new(dir.path().join("episodes"));

    let began = Instant::now();
    let Audio::Growing { part, path, progress } = episodes.open("pod:abc", &url).await.unwrap() else { panic!("it had not all come yet") };
    assert!(began.elapsed() < Duration::from_millis(1500), "took {:?} to start", began.elapsed());

    let started = tokio::task::spawn_blocking(move || {
        let mut d = Decoder::open_growing(&part, &path, progress.clone(), Some("wav")).unwrap();
        assert_eq!(d.duration().as_secs(), 40);
        let mut samples = 0;
        for _ in 0..200 {
            samples += d.next_chunk().expect("sound").len();
        }
        // a jump to a place that has not arrived waits there, and then has sound
        d.seek(Duration::from_secs(30)).unwrap();
        assert!(d.next_chunk().is_some_and(|c| !c.is_empty()));
        (samples, progress.is_done())
    });
    let (samples, _) = started.await.unwrap();
    assert!(samples > 0);

    // the rest comes, and the file is whole under its own name
    let whole = episodes.whole("pod:abc", &url).await.unwrap();
    assert_eq!(std::fs::metadata(&whole).unwrap().len(), size);
    assert!(matches!(episodes.open("pod:abc", &url).await.unwrap(), Audio::Whole(_)), "asked again, it is not fetched again");
    assert_eq!(std::fs::read_dir(dir.path().join("episodes")).unwrap().count(), 1, "no half-written file left over");
    assert!(episodes.size() >= size);
    episodes.clear(None);
    assert_eq!(episodes.size(), 0);
    let _ = std::io::stdout().flush();
}

#[tokio::test]
async fn an_address_that_is_not_the_web_is_refused_and_a_dead_server_says_so() {
    let dir = tempfile::tempdir().unwrap();
    let episodes = Episodes::new(dir.path().join("episodes"));
    assert!(episodes.open("pod:x", "file:///C:/Windows/notepad.exe").await.is_err());
    assert!(episodes.open("pod:y", "http://127.0.0.1:1/none.mp3").await.is_err());
    assert_eq!(std::fs::read_dir(dir.path().join("episodes")).map(|d| d.count()).unwrap_or(0), 0);
}
