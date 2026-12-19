//! Loudness.kt and DynamicsAudioProcessor.kt: every song at about the same loudness, with a limiter so no boost clips.

use super::equalizer::{Biquad, Coefficients};

const TARGET_LUFS: f64 = -14.;
const CEILING: f32 = 0.98;

/// Loudness as BS.1770 weighs it, in 0.4 s windows, followed slowly.
pub struct Meter {
    filters: Vec<[Biquad; 2]>,
    sum: f64,
    count: usize,
    window: usize,
    pub lufs: Option<f64>,
}

impl Meter {
    pub fn new(rate: u32, channels: usize) -> Self {
        // BS.1770's two filters, designed for this sample rate
        let k = |f0: f64| (std::f64::consts::PI * f0 / rate as f64).tan();
        let (t, q) = (k(1_681.974450955533), 0.7071752369554196);
        let vh = 10f64.powf(3.999843853973347 / 20.);
        let vb = vh.powf(0.4996667741545416);
        let a0 = 1. + t / q + t * t;
        let shelf = Coefficients { b0: (vh + vb * t / q + t * t) / a0, b1: 2. * (t * t - vh) / a0, b2: (vh - vb * t / q + t * t) / a0, a1: 2. * (t * t - 1.) / a0, a2: (1. - t / q + t * t) / a0 };
        let (t, q) = (k(38.13547087602444), 0.5003270373238773);
        let a0 = 1. + t / q + t * t;
        let high = Coefficients { b0: 1., b1: -2., b2: 1., a1: 2. * (t * t - 1.) / a0, a2: (1. - t / q + t * t) / a0 };
        Self { filters: vec![[Biquad::new(shelf), Biquad::new(high)]; channels.min(2)], sum: 0., count: 0, window: (rate as usize * 2 / 5).max(1), lufs: None }
    }

    pub fn accept(&mut self, frame: &[f32]) {
        for (filters, &sample) in self.filters.iter_mut().zip(frame) {
            let weighted = filters.iter_mut().fold(sample, |s, f| f.process(s)) as f64;
            self.sum += weighted * weighted;
        }
        self.count += 1;
        if self.count >= self.window {
            let mean = self.sum / (self.count * self.filters.len()) as f64;
            let now = -0.691 + 10. * mean.max(1e-12).log10();
            // silence says nothing about how loud a song is
            if now > -70. {
                self.lufs = Some(self.lufs.map_or(now, |was| was + (now - was) * 0.12));
            }
            (self.sum, self.count) = (0., 0);
        }
    }
}

pub struct Leveler {
    meter: Meter,
    channels: usize,
    gain: f32,
    held: f32,
    release: f32,
    pub on: bool,
}

impl Leveler {
    pub fn new(rate: u32, channels: usize) -> Self {
        Self { meter: Meter::new(rate, channels), channels, gain: 1., held: 1., release: 1. - (-1. / (0.25 * rate as f32)).exp(), on: false }
    }

    pub fn process(&mut self, interleaved: &mut [f32]) {
        if !self.on {
            self.gain = 1.;
            self.held = 1.;
            return;
        }
        for frame in interleaved.chunks_exact_mut(self.channels) {
            self.meter.accept(frame);
            let wanted = self.meter.lufs.map_or(1., |lufs| 10f32.powf(((TARGET_LUFS - lufs).clamp(-12., 12.) / 20.) as f32));
            // glides over about a second, so a change is not heard as one
            self.gain += (wanted - self.gain) * 0.00002;
            let peak = frame.iter().fold(0f32, |m, s| m.max(s.abs())) * self.gain;
            let needed = if peak > CEILING { CEILING / peak } else { 1. };
            self.held = if needed < self.held { needed } else { self.held + (needed - self.held) * self.release };
            let gain = self.gain * self.held;
            frame.iter_mut().for_each(|s| *s = (*s * gain).clamp(-1., 1.));
        }
    }
}

#[cfg(test)]
mod tests {
    use std::f32::consts::PI;

    use super::*;

    fn tone(amp: f32, seconds: usize) -> Vec<f32> {
        (0..48_000 * seconds).flat_map(|i| { let s = amp * (2. * PI * 1000. * i as f32 / 48_000.).sin(); [s, s] }).collect()
    }

    fn lufs(x: &[f32]) -> f64 {
        let mut m = Meter::new(48_000, 2);
        x.chunks_exact(2).for_each(|f| m.accept(f));
        m.lufs.unwrap()
    }

    #[test]
    fn a_quiet_song_is_brought_up_to_the_target() {
        let mut x = tone(0.0709, 10);
        assert!((lufs(&x) + 26.).abs() < 0.5, "{}", lufs(&x));
        let mut l = Leveler::new(48_000, 2);
        l.on = true;
        x.chunks_mut(960).for_each(|c| l.process(c));
        let settled = lufs(&x[48_000 * 2 * 7..]);
        assert!((settled + 14.).abs() < 1., "{settled}");
        assert!(x.iter().all(|s| s.abs() <= CEILING + 1e-4));
    }

    #[test]
    fn a_sudden_loud_part_never_passes_the_ceiling_and_off_changes_nothing() {
        let mut x = tone(0.0709, 3);
        x.extend(tone(0.95, 1));
        let was = x.clone();
        let mut l = Leveler::new(48_000, 2);
        l.process(&mut x);
        assert_eq!(x, was);
        l.on = true;
        l.process(&mut x);
        assert!(x.iter().all(|s| s.abs() <= CEILING + 1e-4));
    }

    #[test]
    fn everything_turned_up_together_still_never_clips() {
        use crate::playback::{crossfeed::Crossfeed, equalizer::{EqSettings, Equalizer}};
        let (mut eq, mut cross, mut level) = (Equalizer::new(48_000, 2), Crossfeed::new(48_000, 2), Leveler::new(48_000, 2));
        eq.configure(&EqSettings::from_gains([12.; 10], 6.));
        cross.set(1.);
        level.on = true;
        let mut x = tone(0.05, 3);
        x.extend(tone(1., 2));
        for c in x.chunks_mut(960) {
            eq.process(c);
            cross.process(c);
            level.process(c);
            assert!(c.iter().all(|s| s.abs() <= 1.));
        }
    }
}
