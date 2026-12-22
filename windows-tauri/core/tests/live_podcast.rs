//! The real directory and a real long episode. Runs only when MERO_NET=1.
use std::time::{Duration, Instant};

use mero_core::{music::podcast::{Audio, Episodes, Podcasts}, playback::decode::Decoder};

#[tokio::test]
async fn a_real_long_episode_is_found_and_plays_within_seconds() {
    if std::env::var("MERO_NET").is_err() {
        return;
    }
    let podcasts = Podcasts::default();
    let shows = podcasts.search("Lex Fridman Podcast").await.unwrap();
    assert!(!shows.is_empty());
    let show = &shows[0];
    println!("show: {} / {} / {}", show.title, show.author, show.feed);
    let episodes = podcasts.episodes(&show.feed).await.unwrap();
    assert!(episodes.len() > 20, "{} episodes", episodes.len());
    let longest = episodes.iter().take(30).max_by_key(|e| e.song.duration_sec).unwrap();
    println!("{} episodes; longest of the newest: {:?} {}s from {}", episodes.len(), longest.song.title, longest.song.duration_sec, longest.url);
    assert!(longest.published_at.is_some());

    let dir = tempfile::tempdir().unwrap();
    let store = Episodes::new(dir.path().join("episodes"));
    let began = Instant::now();
    let audio = store.open(&longest.song.id, &longest.url).await.unwrap();
    let (part, path, progress) = match audio {
        Audio::Growing { part, path, progress } => (part, path, progress),
        Audio::Whole(_) => panic!("a long episode was not all there at once"),
    };
    let p = progress.clone();
    let heard = tokio::task::spawn_blocking(move || {
        let mut d = Decoder::open_growing(&part, &path, p, path.extension().and_then(|e| e.to_str())).unwrap();
        let first = d.next_chunk().map(|c| c.len());
        (first, d.duration())
    })
    .await
    .unwrap();
    println!("sound after {:?}; decoder says {:?}; {} bytes so far", began.elapsed(), heard.1, progress.written());
    assert!(heard.0.is_some_and(|n| n > 0));
    assert!(began.elapsed() < Duration::from_secs(5), "took {:?}", began.elapsed());
}
