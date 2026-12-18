//! "Pause for other sound": Windows does not pause players for each other, so Mero listens for other apps and does it
//! itself. Resuming follows the phone's ResumeAfterInterruption.

/// Other sound has to last this long before Mero pauses for it: a notification ding does not.
const HEARD_MS: u64 = 1_500;
const QUIET_MS: u64 = 3_000;
const SILENT_TAKEOVER_MS: u64 = 8_000;
const GIVE_UP_MS: u64 = 10 * 60_000;

pub fn should_give_up(since_loss_ms: u64) -> bool {
    since_loss_ms > GIVE_UP_MS
}

pub fn should_resume(since_loss_ms: u64, quiet_ms: u64, heard_other: bool) -> bool {
    !should_give_up(since_loss_ms) && quiet_ms >= QUIET_MS && (heard_other || since_loss_ms >= SILENT_TAKEOVER_MS)
}

#[derive(Debug, PartialEq, Eq)]
pub enum Act {
    Nothing,
    Pause,
    Resume,
}

#[derive(Default)]
pub struct Interruption {
    other_since: Option<u64>,
    lost_at: Option<u64>,
    quiet_since: Option<u64>,
}

impl Interruption {
    /// Called a couple of times a second with what is heard from other apps and what Mero is doing.
    pub fn step(&mut self, now_ms: u64, other: bool, playing: bool, paused: bool) -> Act {
        let Some(lost) = self.lost_at else {
            if !(playing && other) {
                self.other_since = None;
            } else if now_ms - *self.other_since.get_or_insert(now_ms) >= HEARD_MS {
                *self = Self { lost_at: Some(now_ms), ..Self::default() };
                return Act::Pause;
            }
            return Act::Nothing;
        };
        // the person pressed play or stopped it themselves, or it has been too long: it is theirs again
        if !paused || should_give_up(now_ms - lost) {
            *self = Self::default();
            return Act::Nothing;
        }
        if other {
            self.quiet_since = None;
            return Act::Nothing;
        }
        let quiet = now_ms - *self.quiet_since.get_or_insert(now_ms);
        if should_resume(now_ms - lost, quiet, true) {
            *self = Self::default();
            return Act::Resume;
        }
        Act::Nothing
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_phones_rules_for_carrying_on() {
        assert!(should_resume(20_000, 3_000, true));
        assert!(!should_resume(20_000, 1_000, true), "a brief silence is not the end");
        assert!(!should_resume(4_000, 4_000, false), "time to start making sound");
        assert!(should_resume(9_000, 9_000, false));
        assert!(!should_resume(11 * 60_000, 5_000, true));
        assert!(should_give_up(11 * 60_000) && !should_give_up(60_000));
    }

    /// Runs `ms` of the same situation in half-second steps; the first thing asked for.
    fn run(i: &mut Interruption, clock: &mut u64, ms: u64, other: bool, playing: bool, paused: bool) -> Act {
        for _ in 0..ms / 500 {
            *clock += 500;
            let act = i.step(*clock, other, playing, paused);
            if act != Act::Nothing {
                return act;
            }
        }
        Act::Nothing
    }

    #[test]
    fn a_ding_does_not_pause_but_a_video_does_and_mero_carries_on_after_it() {
        let (mut i, mut t) = (Interruption::default(), 0);
        assert_eq!(run(&mut i, &mut t, 1_000, true, true, false), Act::Nothing);
        assert_eq!(run(&mut i, &mut t, 500, false, true, false), Act::Nothing);
        assert_eq!(run(&mut i, &mut t, 5_000, true, true, false), Act::Pause);
        assert_eq!(run(&mut i, &mut t, 60_000, true, false, true), Act::Nothing);
        assert_eq!(run(&mut i, &mut t, 10_000, false, false, true), Act::Resume);
        assert_eq!(run(&mut i, &mut t, 10_000, false, true, false), Act::Nothing);
    }

    #[test]
    fn a_long_video_or_a_person_taking_over_ends_the_wait() {
        let (mut i, mut t) = (Interruption::default(), 0);
        assert_eq!(run(&mut i, &mut t, 5_000, true, true, false), Act::Pause);
        assert_eq!(run(&mut i, &mut t, 11 * 60_000, true, false, true), Act::Nothing);
        assert_eq!(run(&mut i, &mut t, 10_000, false, false, true), Act::Nothing, "left alone after ten minutes");

        assert_eq!(run(&mut i, &mut t, 5_000, true, true, false), Act::Pause);
        assert_eq!(run(&mut i, &mut t, 1_000, false, true, false), Act::Nothing); // the person pressed play
        assert_eq!(run(&mut i, &mut t, 500, false, false, true), Act::Nothing); // and paused again themselves
        assert_eq!(run(&mut i, &mut t, 10_000, false, false, true), Act::Nothing);
    }
}
