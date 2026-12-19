//! Skip silence: a quiet stretch longer than 150 ms is cut to 20 ms. What is cut is remembered, so the position in the song stays
//! true.

use std::collections::VecDeque;

const QUIET: f32 = 1024. / 32768.;

pub struct Silence {
    channels: usize,
    hold: usize,
    keep: usize,
    run: Vec<f32>,
    cutting: bool,
}

impl Silence {
    pub fn new(rate: u32, channels: usize) -> Self {
        Self { channels, hold: rate as usize * 150 / 1000 * channels, keep: rate as usize * 20 / 1000 * channels, run: Vec::new(), cutting: false }
    }

    /// Appends what is kept of `input` to `out`; returns how many samples were cut.
    pub fn process(&mut self, input: &[f32], out: &mut Vec<f32>) -> usize {
        let mut cut = 0;
        for frame in input.chunks_exact(self.channels) {
            if frame.iter().any(|s| s.abs() >= QUIET) {
                self.flush(out);
                out.extend_from_slice(frame);
            } else if self.cutting {
                cut += frame.len();
            } else {
                self.run.extend_from_slice(frame);
                if self.run.len() > self.hold {
                    out.extend_from_slice(&self.run[..self.keep]);
                    cut += self.run.len() - self.keep;
                    self.run.clear();
                    self.cutting = true;
                }
            }
        }
        cut
    }

    /// The end of the song, or skipping switched off: what is being held goes out.
    pub fn flush(&mut self, out: &mut Vec<f32>) {
        out.append(&mut self.run);
        self.cutting = false;
    }

    pub fn reset(&mut self) {
        self.run.clear();
        self.cutting = false;
    }
}

/// Where the cuts fall in what is waiting to be played.
#[derive(Default)]
pub struct Gaps {
    made: u64,
    used: u64,
    cuts: VecDeque<(u64, u64)>,
}

impl Gaps {
    /// `made` more samples are waiting, with `cut` left out before the end of them.
    pub fn push(&mut self, made: usize, cut: usize) {
        self.made += made as u64;
        if cut > 0 {
            self.cuts.push_back((self.made, cut as u64));
        }
    }

    /// `used` more samples were played; returns the cut samples now passed.
    pub fn pass(&mut self, used: usize) -> u64 {
        self.used += used as u64;
        let mut passed = 0;
        while self.cuts.front().is_some_and(|c| c.0 <= self.used) {
            passed += self.cuts.pop_front().map_or(0, |c| c.1);
        }
        passed
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::playback::stretch::Stretch;

    fn run(input: &[f32]) -> (Vec<f32>, usize) {
        let (mut s, mut out) = (Silence::new(1000, 1), Vec::new());
        let cut = input.chunks(64).map(|c| s.process(c, &mut out)).sum();
        s.flush(&mut out);
        (out, cut)
    }

    #[test]
    fn a_long_quiet_stretch_is_cut_to_twenty_ms_and_a_short_one_left() {
        let long: Vec<f32> = [vec![0.5; 100], vec![0.; 1000], vec![0.5; 100]].concat();
        let (out, cut) = run(&long);
        assert_eq!((out.len(), cut), (220, 980));
        let short: Vec<f32> = [vec![0.5; 100], vec![0.; 150], vec![0.5; 100]].concat();
        assert_eq!(run(&short), (short.clone(), 0));
    }

    #[test]
    fn at_double_speed_the_position_is_still_song_time() {
        let rate = 8000;
        let song: Vec<f32> = (0..rate * 6).map(|i| if (2 * rate..4 * rate).contains(&i) { 0. } else { (i as f32 * 0.4).sin() * 0.5 }).collect();
        let (mut stretch, mut silence, mut gaps) = (Stretch::new(rate as u32, 1), Silence::new(rate as u32, 1), Gaps::default());
        stretch.set_speed(2.);
        let (mut played, mut made) = (0u64, Vec::new());
        for chunk in song.chunks(1024) {
            made.clear();
            stretch.process(chunk, &mut made);
            let mut kept = Vec::new();
            let cut = silence.process(&made, &mut kept);
            gaps.push(kept.len(), cut);
            played += kept.len() as u64 + gaps.pass(kept.len());
        }
        let seconds = played as f64 * 2. / rate as f64;
        assert!((seconds - 6.).abs() < 0.15, "{seconds}");
    }
}
