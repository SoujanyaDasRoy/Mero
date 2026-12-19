//! CrossfeedAudioProcessor.kt: a little of each side, late and dulled, into the other, as speakers in a room do.

pub struct Crossfeed {
    late: Vec<[f32; 2]>,
    at: usize,
    low: [f32; 2],
    hold: f32,
    stereo: bool,
    strength: f32,
}

impl Crossfeed {
    pub fn new(rate: u32, channels: usize) -> Self {
        let late = ((rate as f32 * 0.00027).round() as usize).max(1);
        let hold = (-std::f32::consts::TAU * 700. / rate as f32).exp();
        Self { late: vec![[0.; 2]; late], at: 0, low: [0.; 2], hold, stereo: channels == 2, strength: 0. }
    }

    pub fn set(&mut self, strength: f32) {
        self.strength = strength.clamp(0., 1.);
    }

    pub fn process(&mut self, interleaved: &mut [f32]) {
        if self.strength == 0. || !self.stereo {
            return;
        }
        let across = self.strength * 0.5;
        for frame in interleaved.chunks_exact_mut(2) {
            let late = std::mem::replace(&mut self.late[self.at], [frame[0], frame[1]]);
            self.at = (self.at + 1) % self.late.len();
            for side in 0..2 {
                self.low[side] = late[side] + self.hold * (self.low[side] - late[side]);
            }
            let (left, right) = (frame[0], frame[1]);
            frame[0] = ((left + across * self.low[1]) / (1. + across)).clamp(-1., 1.);
            frame[1] = ((right + across * self.low[0]) / (1. + across)).clamp(-1., 1.);
        }
    }
}

#[cfg(test)]
mod tests {
    use std::f32::consts::PI;

    use super::*;

    fn tone(left: f32, right: f32) -> Vec<f32> {
        (0..48_000).flat_map(|i| { let s = (2. * PI * 60. * i as f32 / 48_000.).sin(); [left * s, right * s] }).collect()
    }

    fn peak(x: &[f32]) -> f32 {
        x.iter().skip(4800).fold(0., |m, s| m.max(s.abs()))
    }

    #[test]
    fn off_changes_nothing_and_the_same_on_both_sides_stays_as_loud() {
        let mut c = Crossfeed::new(48_000, 2);
        let mut x = tone(0.5, 0.2);
        let was = x.clone();
        c.process(&mut x);
        assert_eq!(x, was);
        c.set(1.);
        let mut x = tone(0.5, 0.5);
        c.process(&mut x);
        assert!((peak(&x) - 0.5).abs() < 0.01, "{}", peak(&x));
    }

    #[test]
    fn one_side_is_heard_in_the_other() {
        let mut c = Crossfeed::new(48_000, 2);
        c.set(1.);
        let mut x = tone(0.6, 0.);
        c.process(&mut x);
        let right: Vec<f32> = x.iter().skip(1).step_by(2).copied().collect();
        assert!((0.15..0.21).contains(&peak(&right)), "{}", peak(&right));
    }
}
