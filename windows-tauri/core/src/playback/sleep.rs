//! The sleep timer: pause after some minutes, or when the song playing ends. The phone's SleepTimer, against the wall
//! clock, so a PC that slept through the deadline pauses as soon as it wakes.

/// The minutes offered, as on the phone.
pub const PRESETS: [u32; 5] = [15, 30, 45, 60, 90];

#[derive(Debug, Default)]
pub struct SleepTimer {
    until_ms: Option<u64>,
    after_track: bool,
}

impl SleepTimer {
    pub fn start(&mut self, minutes: u32, now_ms: u64) {
        *self = Self { until_ms: Some(now_ms + minutes as u64 * 60_000), after_track: false };
    }

    pub fn stop_after_track(&mut self) {
        *self = Self { until_ms: None, after_track: true };
    }

    pub fn cancel(&mut self) {
        *self = Self::default();
    }

    /// True once, when the time is up.
    pub fn tick(&mut self, now_ms: u64) -> bool {
        self.until_ms.take_if(|until| now_ms >= *until).is_some()
    }

    /// True once, if the song that just ended by itself was the last one wanted.
    pub fn track_ended(&mut self) -> bool {
        std::mem::take(&mut self.after_track)
    }

    /// The wall-clock time it will pause at, while a time is set.
    pub fn until_ms(&self) -> Option<u64> {
        self.until_ms
    }

    pub fn after_track(&self) -> bool {
        self.after_track
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const MINUTE: u64 = 60_000;

    #[test]
    fn a_timer_fires_once_even_long_after_its_time() {
        let mut t = SleepTimer::default();
        t.start(15, 1_000);
        assert_eq!(t.until_ms(), Some(1_000 + 15 * MINUTE));
        assert!(!t.tick(1_000 + 15 * MINUTE - 1));
        assert!(t.tick(1_000 + 8 * 60 * MINUTE), "the PC slept past it");
        assert!(!t.tick(1_000 + 9 * 60 * MINUTE));
        assert_eq!(t.until_ms(), None);
    }

    #[test]
    fn one_kind_of_timer_replaces_the_other() {
        let mut t = SleepTimer::default();
        t.start(30, 0);
        t.stop_after_track();
        assert!(!t.tick(u64::MAX) && t.after_track());
        t.start(30, 0);
        assert!(!t.after_track() && !t.track_ended());
    }

    #[test]
    fn end_of_song_fires_once_and_cancel_clears_it() {
        let mut t = SleepTimer::default();
        t.stop_after_track();
        assert!(t.track_ended());
        assert!(!t.track_ended());
        t.stop_after_track();
        t.cancel();
        assert!(!t.track_ended());
    }
}
