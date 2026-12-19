//! Through the real speakers, quietly. Runs only when MERO_AUDIO=1.
use std::{path::Path, sync::mpsc, thread::sleep, time::Duration};

use mero_core::playback::{decode::Decoder, equalizer::EqSettings, output::{Sound, Output, OutputEvent, devices}};

const MS: fn(u64) -> Duration = Duration::from_millis;

#[test]
fn a_song_plays_pauses_seeks_and_says_when_it_ends() {
    if std::env::var("MERO_AUDIO").is_err() {
        return;
    }
    let d = Decoder::open(&Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/tones/tone.m4a")).unwrap();
    let (tx, rx) = mpsc::channel();
    let o = Output::start(d, Duration::ZERO, &EqSettings::default(), Sound::default(), 0.05, 1., None, move |e| drop(tx.send(e))).unwrap();
    sleep(MS(1000));
    let at = o.position();
    assert!(at > MS(600) && at < MS(1400), "after a second it is at {at:?}");

    o.set_eq(&EqSettings::from_gains([6.; 10], -3.));
    o.set_sound(Sound { crossfeed: 1., even_volume: true, skip_silence: true });
    o.set_playing(false);
    sleep(MS(50));
    let held = o.position();
    sleep(MS(500));
    assert_eq!(o.position(), held, "paused means paused");

    o.seek(MS(500)); // while paused: the bar moves, nothing sounds
    assert_eq!(o.position(), MS(500));
    o.set_playing(true);
    for n in 0..10 {
        o.seek(MS(n * 300));
        sleep(MS(30));
    }
    o.seek(MS(3500)); // half a second before the end, all of it already in hand
    sleep(MS(300));
    o.seek(MS(3000)); // and back, once the file has been read to its end
    assert!(rx.recv_timeout(MS(700)).is_err(), "it ended although it was moved back");
    assert_eq!(rx.recv_timeout(MS(2000)), Ok(OutputEvent::Ended));
    assert!(o.position() > MS(3800), "it ended at {:?}", o.position());
}

#[test]
fn speed_counts_in_song_time_and_a_missing_device_falls_back() {
    if std::env::var("MERO_AUDIO").is_err() {
        return;
    }
    assert!(!devices().is_empty());
    let d = Decoder::open(&Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/tones/tone.m4a")).unwrap();
    let o = Output::start(d, Duration::ZERO, &EqSettings::default(), Sound::default(), 0.05, 2., Some("No such speakers".into()), |_| {}).unwrap();
    assert!(o.elsewhere());
    sleep(MS(800));
    let at = o.position();
    assert!(at > MS(1200) && at < MS(2000), "at twice the speed, 0.8s is 1.6s of song: {at:?}");
    o.set_speed(1.);
    let from = o.position();
    sleep(MS(600));
    let gone = o.position() - from;
    assert!(gone > MS(400) && gone < MS(800), "back to normal speed: {gone:?}");
    o.set_device(None);
    sleep(MS(200));
    assert!(!o.elsewhere());
}

