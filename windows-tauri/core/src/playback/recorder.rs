//! Turns what the player does into one row for each time a song is played (the phone's PlayEventRecorder). A pause and resume keep
//! the same row. Time heard is the sum of position changes while playing, so seeking forward skips what was not heard, and the
//! total is never more than the song. The row is written when the song ends, is skipped or is replaced.

use std::sync::Arc;

use serde::Deserialize;

use crate::{
    data::{library::{Library, Play, now_ms}, local_songs},
    music::models::Song,
};

/// Seeking to within this of the start counts as starting over.
const REPLAY_START_MS: i64 = 3_000;

/// Who picked the song: worth knowing when asking what a skip means.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Origin {
    /// Tapped, or part of an album or playlist the person picked.
    #[default]
    Chosen,
    /// Mero added it when the queue ran out.
    AutoQueue,
    /// From a mix Mero made.
    Mix,
    /// Following a friend's player: their choice, not this listener's.
    ListenAlong,
}

impl Origin {
    /// The phone's names for them.
    fn name(self) -> &'static str {
        match self {
            Self::Chosen => "USER_CHOSE",
            Self::AutoQueue => "AUTO_QUEUE",
            Self::Mix => "MIX",
            Self::ListenAlong => "LISTEN_ALONG",
        }
    }
}

struct Open {
    song: Song,
    origin: Origin,
    started_at: i64,
    restarted: bool,
    listened: i64,
    duration: i64,
    /// Where the stretch now playing began; None while paused.
    anchor: Option<i64>,
}

impl Open {
    fn close_stretch(&mut self, at: i64) {
        if let Some(from) = self.anchor.take() {
            self.listened += (at - from).max(0);
        }
        if self.duration > 0 {
            self.listened = self.listened.min(self.duration);
        }
    }
}

pub struct Recorder {
    library: Arc<Library>,
    open: Option<Open>,
    clock: fn() -> i64,
}

impl Recorder {
    pub fn new(library: Arc<Library>) -> Self {
        Self { library, open: None, clock: now_ms }
    }

    pub fn playing(&mut self, song: &Song, at: i64, origin: Origin) {
        match &mut self.open {
            Some(o) if o.song.id == song.id => {
                o.anchor.get_or_insert(at);
            }
            _ => {
                self.write(); // a different song starting while one is still open: keep what was counted
                let duration = song.duration_sec as i64 * 1000;
                self.open = Some(Open { song: song.clone(), origin, started_at: (self.clock)(), restarted: false, listened: 0, duration, anchor: Some(at) });
            }
        }
    }

    pub fn paused(&mut self, at: i64) {
        if let Some(o) = &mut self.open {
            o.close_stretch(at);
        }
    }

    /// A seek inside the song. Going back to the start after at least half was heard is a replay.
    pub fn sought(&mut self, from: i64, to: i64) {
        let Some(o) = &mut self.open else { return };
        let was_playing = o.anchor.is_some();
        o.close_stretch(from);
        if to < REPLAY_START_MS && o.duration > 0 && o.listened >= o.duration / 2 {
            let again = was_playing.then(|| Open { song: o.song.clone(), origin: o.origin, started_at: (self.clock)(), restarted: true, listened: 0, duration: o.duration, anchor: Some(to) });
            self.write();
            self.open = again;
        } else if was_playing {
            o.anchor = Some(to);
        }
    }

    /// The song ended, was skipped or was replaced, this far into it. `duration` is what the file says, if it does.
    pub fn ended(&mut self, at: i64, duration: i64) {
        if let Some(o) = &mut self.open {
            if duration > 0 {
                o.duration = duration;
            }
            o.close_stretch(at);
        }
        self.write();
    }

    fn write(&mut self) {
        let Some(o) = self.open.take() else { return };
        // never actually heard; or a file on this PC, which is not taste and never leaves it
        if o.listened <= 0 && o.anchor.is_none() || local_songs::is_local(&o.song.id) {
            return;
        }
        let _ = self.library.ensure_song(&o.song); // so it can be shown again later
        let row = Play { track_id: o.song.id.clone(), artist_key: o.song.artist_key(), started_at_ms: o.started_at, listened_ms: o.listened, duration_ms: o.duration, origin: o.origin.name().into(), restarted: o.restarted, device: None };
        let _ = self.library.add_plays(&[row]); // a play missed is not worth stopping the music for
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::data::library::tests::a_song;

    fn recorder() -> Recorder {
        let mut r = Recorder::new(Arc::new(Library::in_memory().unwrap()));
        r.clock = || 1_000_000;
        r
    }

    fn song() -> Song {
        a_song("x", "Some Artist, Other") // 100 s long
    }

    fn rows(r: &Recorder) -> Vec<Play> {
        r.library.plays_since(0).unwrap()
    }

    fn heard(r: &Recorder) -> Vec<i64> {
        let mut h: Vec<i64> = rows(r).iter().map(|p| p.listened_ms).collect();
        h.sort();
        h
    }

    #[test]
    fn a_song_heard_to_the_end_is_one_row() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::Chosen);
        r.ended(100_000, 0);
        let expected = Play { track_id: "x".into(), artist_key: "some artist".into(), started_at_ms: 1_000_000, listened_ms: 100_000, duration_ms: 100_000, origin: "USER_CHOSE".into(), restarted: false, device: None };
        assert_eq!(rows(&r), [expected]);
        assert!(r.library.song("x").unwrap().is_some());
    }

    #[test]
    fn pausing_and_resuming_is_not_a_second_play() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::Chosen);
        r.paused(10_000);
        r.playing(&song(), 10_000, Origin::Chosen);
        r.ended(30_000, 0);
        assert_eq!(heard(&r), [30_000]);
    }

    #[test]
    fn seeking_forward_skips_what_was_not_heard_and_back_counts_again() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::Chosen);
        r.sought(10_000, 80_000);
        r.ended(90_000, 0);
        r.playing(&song(), 0, Origin::Chosen);
        r.sought(20_000, 10_000);
        r.ended(30_000, 0);
        assert_eq!(heard(&r), [20_000, 40_000]);
    }

    #[test]
    fn heard_is_never_more_than_the_song() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::Chosen);
        r.sought(60_000, 10_000);
        r.sought(100_000, 10_000);
        r.ended(100_000, 0);
        assert!(rows(&r).iter().all(|p| p.listened_ms <= 100_000));
    }

    #[test]
    fn starting_over_after_most_was_heard_is_a_replay_and_a_new_row() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::Chosen);
        r.sought(70_000, 0);
        r.ended(20_000, 0);
        let mut got: Vec<(bool, i64)> = rows(&r).iter().map(|p| (p.restarted, p.listened_ms)).collect();
        got.sort();
        assert_eq!(got, [(false, 70_000), (true, 20_000)]);
    }

    #[test]
    fn a_skip_after_a_few_seconds_is_still_a_row_and_says_who_chose_it() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::AutoQueue);
        r.ended(4_000, 0);
        assert_eq!((heard(&r), &*rows(&r)[0].origin), (vec![4_000], "AUTO_QUEUE"));
    }

    #[test]
    fn another_song_starting_keeps_what_the_first_counted() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::Chosen);
        r.paused(15_000);
        r.playing(&a_song("y", "B"), 0, Origin::Chosen);
        r.ended(5_000, 0);
        assert_eq!(heard(&r), [5_000, 15_000]);
    }

    #[test]
    fn nothing_heard_and_files_on_this_pc_write_nothing() {
        let mut r = recorder();
        r.playing(&song(), 0, Origin::Chosen);
        r.paused(0);
        r.ended(0, 0);
        r.playing(&a_song("local-1", "B"), 0, Origin::Chosen);
        r.ended(50_000, 0);
        assert_eq!(heard(&r), [] as [i64; 0]);
    }
}
