use std::{path::{Path, PathBuf}, time::Duration};

use mero_core::playback::decode::{DecodeError, Decoder};

const KINDS: [&str; 8] = ["tone.mp3", "tone.m4a", "tone-dash.m4a", "tone.mp4", "tone.flac", "tone.wav", "tone.ogg", "tone.opus"];

fn tone(name: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/tones").join(name)
}

/// Everything left in the file, as (seconds, the pitch heard in the left channel).
fn listen(d: &mut Decoder) -> (f64, f64) {
    let (rate, channels) = (d.sample_rate() as f64, d.channels());
    let mut left = Vec::new();
    while let Some(chunk) = d.next_chunk() {
        left.extend(chunk.iter().step_by(channels).copied());
    }
    let middle = &left[left.len() / 4..left.len() * 3 / 4];
    let crossings = middle.windows(2).filter(|w| w[0] < 0. && w[1] >= 0.).count() as f64;
    (left.len() as f64 / rate, crossings * rate / middle.len() as f64)
}

#[test]
fn every_kind_of_file_plays_whole_and_in_tune() {
    for kind in KINDS {
        let mut d = Decoder::open(&tone(kind)).unwrap_or_else(|e| panic!("{kind}: {e}"));
        let said = d.duration().as_secs_f64();
        let (seconds, pitch) = listen(&mut d);
        assert!((said - 4.).abs() < 0.15, "{kind} says it lasts {said}s");
        assert!((seconds - 4.).abs() < 0.15, "{kind} played {seconds}s");
        assert!((pitch - 1000.).abs() < 5., "{kind} sounded at {pitch} Hz");
    }
}

#[test]
fn a_seek_lands_where_asked_forwards_and_back() {
    for kind in KINDS {
        let mut d = Decoder::open(&tone(kind)).unwrap();
        for at in [3.0, 1.0, 0.0] {
            d.seek(Duration::from_secs_f64(at)).unwrap_or_else(|e| panic!("{kind} at {at}: {e}"));
            let (left, _) = listen(&mut d);
            assert!((left - (4. - at)).abs() < 0.15, "{kind}: after seeking to {at}s, {left}s were left");
        }
    }
}

#[test]
fn a_missing_file_and_a_file_that_is_not_music_say_so() {
    assert!(matches!(Decoder::open(&tone("gone.mp3")), Err(DecodeError::Missing)));
    assert!(matches!(Decoder::open(Path::new(file!()).file_name().map(|_| Path::new(env!("CARGO_MANIFEST_DIR")).join("Cargo.toml")).as_deref().unwrap()), Err(DecodeError::Unsupported(_))));
}

/// Real songs this PC already has. Runs only when MERO_CACHE names a folder of them.
#[test]
fn songs_from_youtube_decode_to_their_full_length() {
    let Ok(dir) = std::env::var("MERO_CACHE") else { return };
    for file in std::fs::read_dir(dir).unwrap().flatten() {
        let mut d = Decoder::open(&file.path()).unwrap_or_else(|e| panic!("{:?}: {e}", file.file_name()));
        let (said, t) = (d.duration().as_secs_f64(), std::time::Instant::now());
        let (seconds, _) = listen(&mut d);
        println!("{:?} {} Hz {}ch says {said:.1}s played {seconds:.1}s decoded in {:.2?}", file.file_name(), d.sample_rate(), d.channels(), t.elapsed());
        assert!((said - seconds).abs() < 1., "{:?} says {said} but played {seconds}", file.file_name());
    }
}
