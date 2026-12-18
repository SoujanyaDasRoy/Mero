//! Playback speed with the pitch kept: WSOLA. The song is cut into short overlapping pieces that are laid down closer
//! together or further apart, each taken from where it best carries on from the last.

pub struct Stretch {
    channels: usize,
    /// A piece and half of it, in frames; and how far either side a better cut is looked for.
    frame: usize,
    hop: usize,
    search: usize,
    speed: f32,
    input: Vec<f32>,
    /// Where the next piece should come from, in frames of `input`.
    at: f64,
    /// Where the last piece came from, and its fading second half.
    last: Option<usize>,
    tail: Vec<f32>,
}

impl Stretch {
    pub fn new(rate: u32, channels: usize) -> Self {
        let hop = rate as usize / 50; // 20 ms
        Self { channels, frame: hop * 2, hop, search: rate as usize / 100, speed: 1., input: Vec::new(), at: 0., last: None, tail: Vec::new() }
    }

    pub fn set_speed(&mut self, speed: f32) {
        self.speed = speed.clamp(0.5, 2.);
        self.reset();
    }

    /// Forgets what it holds, after a jump in the song.
    pub fn reset(&mut self) {
        (self.at, self.last) = (0., None);
        self.input.clear();
    }

    /// Appends what `input` becomes to `out`. A little is held back until more arrives.
    pub fn process(&mut self, input: &[f32], out: &mut Vec<f32>) {
        if self.speed == 1. {
            return out.extend_from_slice(input);
        }
        self.input.extend_from_slice(input);
        let (ch, hop) = (self.channels, self.hop);
        loop {
            let target = self.at.round() as usize;
            if target + self.search + self.frame > self.input.len() / ch {
                break;
            }
            let start = match self.last {
                None => target,
                // what would have followed the last piece: the cut that sounds most like it carries on unbroken
                Some(last) => self.best(last + hop, target.saturating_sub(self.search), target + self.search),
            };
            for i in 0..hop {
                let rise = 0.5 - 0.5 * (std::f32::consts::PI * i as f32 / hop as f32).cos();
                for c in 0..ch {
                    let new = self.input[(start + i) * ch + c];
                    // the first piece has nothing to fade over, so it comes in whole
                    out.push(if self.last.is_none() { new } else { self.tail[i * ch + c] + rise * new });
                }
            }
            self.tail.clear();
            for i in 0..hop {
                let fall = 0.5 + 0.5 * (std::f32::consts::PI * i as f32 / hop as f32).cos();
                self.tail.extend((0..ch).map(|c| fall * self.input[(start + hop + i) * ch + c]));
            }
            self.last = Some(start);
            self.at += hop as f64 * self.speed as f64;
        }
        if let Some(last) = self.last {
            let done = last.min((self.at as usize).saturating_sub(self.search));
            self.input.drain(..done * ch);
            self.at -= done as f64;
            self.last = Some(last - done);
        }
    }

    /// The frame between `from` and `to` whose next `hop` frames are most like those at `like`.
    fn best(&self, like: usize, from: usize, to: usize) -> usize {
        let mono = |from: usize, len: usize| -> Vec<f32> { self.input[from * self.channels..(from + len) * self.channels].chunks(self.channels).map(|f| f.iter().sum()).collect() };
        let (wanted, there) = (mono(like, self.hop), mono(from, to - from + self.hop));
        let score = |at: usize| {
            let (mut same, mut power) = (0., 1e-9);
            for (w, s) in wanted.iter().zip(&there[at..]).step_by(2) {
                same += w * s;
                power += s * s;
            }
            same / f32::sqrt(power)
        };
        let better = |a: &usize, b: &usize| score(*a).total_cmp(&score(*b));
        // every fourth cut, then the ones around the best of those
        let rough = (0..=to - from).step_by(4).max_by(better).unwrap_or(0);
        from + (rough.saturating_sub(3)..=(rough + 3).min(to - from)).max_by(better).unwrap_or(rough)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: u32 = 44_100;

    fn tone(seconds: u32) -> Vec<f32> {
        (0..RATE * seconds).flat_map(|i| { let s = (i as f32 * 440. * std::f32::consts::TAU / RATE as f32).sin() * 0.5; [s, s] }).collect()
    }

    fn run(speed: f32, song: &[f32]) -> Vec<f32> {
        let mut s = Stretch::new(RATE, 2);
        s.set_speed(speed);
        let mut out = Vec::new();
        song.chunks(2048).for_each(|c| s.process(c, &mut out));
        out
    }

    #[test]
    fn normal_speed_changes_nothing() {
        let song = tone(1);
        assert_eq!(run(1., &song), song);
    }

    #[test]
    fn speed_changes_the_length_and_keeps_the_pitch() {
        let song = tone(10);
        for speed in [0.75, 1.25, 1.5, 2.0] {
            let out = run(speed, &song);
            let seconds = out.len() as f32 / 2. / RATE as f32;
            assert!((seconds / (10. / speed) - 1.).abs() < 0.01, "{speed}x lasted {seconds}s");
            let left: Vec<f32> = out.iter().step_by(2).copied().collect();
            let rising = left.windows(2).filter(|w| w[0] <= 0. && w[1] > 0.).count();
            let pitch = rising as f32 / seconds;
            assert!((pitch / 440. - 1.).abs() < 0.01, "{speed}x sounds at {pitch} Hz");
            assert!(out.iter().all(|s| s.abs() <= 0.6), "no louder for the overlapping");
        }
    }
}
