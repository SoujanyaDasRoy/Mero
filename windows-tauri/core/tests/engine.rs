//! The whole player through the real speakers, quietly, with four-second tones for songs. Runs only when MERO_AUDIO=1.
use std::{fs, io::Write, path::Path, sync::{Arc, Mutex, atomic::{AtomicUsize, Ordering::SeqCst}}, thread::sleep, time::{Duration, Instant}};

use mero_core::{
    data::library::Library,
    music::{audio_cache::AudioCache, fetch::{AudioSource, FetchError, Want, part_of}, models::Song},
    playback::{engine::{Change, Engine, Status}, growing::Progress, queue::Repeat, recorder::Origin},
};

const MS: fn(u64) -> Duration = Duration::from_millis;

/// Any id is a tone that takes a tenth of a second to arrive, except "broken", and "slow" which takes a minute.
struct Tones(Arc<AtomicUsize>);

impl AudioSource for Tones {
    async fn fetch(&self, id: &str, dest: &Path, _: Want, _: &Progress) -> Result<(), FetchError> {
        self.0.fetch_add(1, SeqCst);
        tokio::time::sleep(if id == "slow" { Duration::from_secs(60) } else { MS(100) }).await;
        if id == "broken" {
            return Err(FetchError::Extraction("403".into()));
        }
        fs::copy(Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/tones/tone.m4a"), dest).unwrap();
        Ok(())
    }
}

fn songs(ids: &[&str]) -> Vec<Song> {
    ids.iter().map(|id| Song { id: (*id).into(), title: (*id).into(), artist: "A".into(), album: String::new(), duration_sec: 4, thumbnail_url: None }).collect()
}

#[test]
fn the_player_plays_a_queue() {
    if std::env::var("MERO_AUDIO").is_err() {
        return;
    }
    let dir = tempfile::tempdir().unwrap();
    let runtime = tokio::runtime::Runtime::new().unwrap();
    let (fetches, changes) = (Arc::new(AtomicUsize::new(0)), Arc::new(Mutex::new(Vec::new())));
    let seen = changes.clone();
    let cache = AudioCache::new(Tones(fetches.clone()), dir.path().join("cache"), dir.path().join("kept"), 1 << 30);
    let library = Arc::new(Library::in_memory().unwrap());
    let e = Engine::new(cache, library.clone(), runtime.handle().clone(), move |c| seen.lock().unwrap().push(c));
    e.set_volume(0.05);
    let now = || e.state().song.map(|s| s.id).unwrap_or_default();
    let until = |what: &str, done: &dyn Fn() -> bool| {
        let t = Instant::now();
        while !done() {
            assert!(t.elapsed() < Duration::from_secs(8), "waited too long for: {what}; {:?}", e.state());
            sleep(MS(10));
        }
    };
    let playing = |id: &str| until(&format!("{id} playing"), &|| now() == id && e.state().status == Status::Playing);

    e.play(&songs(&["a", "b", "c"]), 0, Origin::Chosen);
    assert_eq!((e.state().status, &*now()), (Status::Loading, "a"));
    playing("a");
    until("b fetched ahead", &|| fetches.load(SeqCst) == 2);
    e.seek(MS(3600));
    playing("b"); // a ended by itself
    assert!(e.state().position_ms < 1000);

    e.seek(MS(3500));
    e.previous(); // past three seconds: back to the beginning of b
    assert_eq!(&*now(), "b");
    assert!(e.state().position_ms < 500);
    e.previous(); // and now to a
    playing("a");

    e.toggle();
    assert_eq!(e.state().status, Status::Paused);
    sleep(MS(60));
    let held = e.state().position_ms;
    sleep(MS(300));
    assert_eq!(e.state().position_ms, held);
    e.resume();

    // a spot asked for while the song still loads is where it starts
    e.play(&songs(&["from-the-middle"]), 0, Origin::Chosen);
    e.seek(MS(2000));
    assert_eq!(e.state().position_ms, 2000);
    playing("from-the-middle");
    assert!((2000..2800).contains(&e.state().position_ms), "{:?}", e.state());
    e.play(&songs(&["hushed"]), 0, Origin::Chosen);
    e.pause(); // while it loads
    until("hushed waiting", &|| e.state().status == Status::Paused);
    sleep(MS(300));
    assert!(e.state().position_ms < 200, "{:?}", e.state());
    e.resume();
    playing("hushed");

    // a slow song does not hold up the next one asked for
    e.play(&songs(&["slow"]), 0, Origin::Chosen);
    sleep(MS(100));
    assert_eq!(e.state().status, Status::Loading);
    e.play(&songs(&["broken", "d"]), 0, Origin::Chosen);
    until("broken to fail", &|| e.state().status == Status::Failed);
    assert_eq!(e.state().error.as_deref(), Some("Couldn't get this song from YouTube."));
    e.next();
    playing("d");

    // d is last: it is running out, and ends idle unless something repeats
    assert!(e.is_running_out());
    e.set_repeat(Repeat::One);
    assert!(!e.is_running_out());
    e.seek(MS(3700));
    sleep(MS(900));
    playing("d");
    e.set_repeat(Repeat::Off);
    e.seek(MS(3700));
    until("the end", &|| e.state().status == Status::Idle);
    e.toggle(); // play after the end plays it again
    playing("d");

    let at = e.queue().index.unwrap();
    e.add(songs(&["x"]), Origin::AutoQueue);
    assert!(!e.is_running_out());
    e.remove(at); // the one playing
    playing("x");
    sleep(MS(400)); // heard for a moment, so it counts as a play
    while e.queue().index.is_some() {
        e.remove(0);
    }
    assert_eq!((e.state().status, e.state().song), (Status::Idle, None));
    assert!(changes.lock().unwrap().contains(&Change::Queue));

    // what was heard is written down, with who chose it
    let plays = library.plays_since(0).unwrap();
    assert!(plays.iter().any(|p| p.track_id == "x" && p.origin == "AUTO_QUEUE"), "{plays:?}");
    assert!(plays.iter().all(|p| p.listened_ms > 0 && p.listened_ms <= p.duration_ms), "{plays:?}"); // never more than the song, and nothing unheard
    assert!(plays.iter().any(|p| p.track_id == "a" && p.origin == "USER_CHOSE"), "{plays:?}");

    // and the next start picks up where this one stopped
    e.play(&songs(&["a", "b"]), 0, Origin::Chosen);
    playing("a");
    e.next();
    playing("b");
    e.seek(MS(2000));
    let kept = e.resume_point().unwrap();
    let again = Engine::new(AudioCache::new(Tones(fetches), dir.path().join("cache"), dir.path().join("kept"), 1 << 30), library, runtime.handle().clone(), |_| {});
    again.set_volume(0.05);
    again.restore(kept);
    let s = again.state();
    assert_eq!((s.status, s.song.unwrap().id.as_str(), s.position_ms / 100), (Status::Idle, "b", 20));
    e.pause();
    again.toggle();
    sleep(MS(500));
    let s = again.state();
    assert!(s.status == Status::Playing && (2000..3000).contains(&s.position_ms), "{s:?}");
}

/// A minute of a quiet tone that comes in two parts: ten seconds of it at once, the rest after `wait`, or never if it `breaks`.
struct Long {
    wait: Duration,
    breaks: bool,
}

impl AudioSource for Long {
    async fn fetch(&self, _: &str, dest: &Path, _: Want, progress: &Progress) -> Result<(), FetchError> {
        let sound: Vec<u8> = (0..44_100 * 60).flat_map(|n| (((n as f32 * 0.06).sin() * 3000.) as i16).to_le_bytes()).collect();
        let size = sound.len() as u32;
        let head = [b"RIFF", &(size + 36).to_le_bytes()[..], b"WAVEfmt ", &16u32.to_le_bytes(), &[1, 0, 1, 0], &44_100u32.to_le_bytes(), &88_200u32.to_le_bytes(), &[2, 0, 16, 0], b"data", &size.to_le_bytes()].concat();
        let all = [head, sound].concat();
        let (first, rest) = all.split_at(882_000);
        progress.set_total(all.len() as u64);
        let Ok(mut file) = fs::File::create(part_of(dest)) else { return Err(FetchError::Network) }; // the test is over
        file.write_all(first).unwrap();
        progress.wrote(first.len() as u64);
        tokio::time::sleep(self.wait).await;
        if self.breaks {
            return Err(FetchError::Network);
        }
        file.write_all(rest).unwrap();
        progress.wrote(rest.len() as u64);
        drop(file);
        fs::rename(part_of(dest), dest).unwrap();
        Ok(())
    }
}

#[test]
fn a_long_song_plays_while_it_comes_and_says_so_when_it_stops_coming() {
    if std::env::var("MERO_AUDIO").is_err() {
        return;
    }
    let runtime = tokio::runtime::Runtime::new().unwrap();
    let player = |wait: u64, breaks| {
        let dir = tempfile::tempdir().unwrap();
        let cache = AudioCache::new(Long { wait: MS(wait), breaks }, dir.path().join("cache"), dir.path().join("kept"), 1 << 30);
        let e = Engine::new(cache, Arc::new(Library::in_memory().unwrap()), runtime.handle().clone(), |_| {});
        e.set_volume(0.03);
        (dir, e)
    };
    let until = |e: &Engine<Long>, what: &str, most: u64, done: &dyn Fn() -> bool| {
        let t = Instant::now();
        while !done() {
            assert!(t.elapsed() < MS(most), "waited too long for: {what}; {:?}", e.state());
            sleep(MS(10));
        }
    };

    let (_dir, e) = player(3000, false);
    e.play(&songs(&["long"]), 0, Origin::Chosen);
    until(&e, "it to play before it is whole", 1500, &|| e.state().status == Status::Playing);
    assert_eq!(e.state().duration_ms / 1000, 60);
    e.seek(MS(40_000)); // not here yet
    sleep(MS(500));
    let held = e.state().position_ms;
    assert_eq!(held, 40_000, "it waits there");
    until(&e, "the sound to carry on", 5000, &|| e.state().position_ms > 40_200);

    // brought back from last time at a place that has not come yet: the player answers while it waits
    let (_dir, e) = player(3000, false);
    e.play(&songs(&["long", "other"]), 0, Origin::Chosen);
    until(&e, "it to play", 1500, &|| e.state().status == Status::Playing);
    e.seek(MS(30_000));
    let kept = e.resume_point().unwrap();
    let (_dir, e) = player(3000, false);
    e.restore(kept);
    e.toggle();
    sleep(MS(500));
    let t = Instant::now();
    assert_eq!(e.state().position_ms, 30_000);
    assert!(t.elapsed() < MS(100), "the player froze");
    until(&e, "it to play from there", 6000, &|| e.state().status == Status::Playing && e.state().position_ms > 30_200);

    let (_dir, e) = player(1000, true);
    e.play(&songs(&["long", "other"]), 0, Origin::Chosen);
    until(&e, "it to play", 1500, &|| e.state().status == Status::Playing);
    e.seek(MS(9000));
    until(&e, "it to fail", 5000, &|| e.state().status == Status::Failed);
    let s = e.state();
    assert_eq!((s.song.unwrap().id.as_str(), s.position_ms / 1000), ("long", 9), "it keeps its place and does not skip on");
    assert!(s.error.unwrap().contains("stopped"));
}
