//! The phone's ten octave bands and its presets (EqPresets.kt), so a curve means the same on both.

use std::f64::consts::PI;

pub const BANDS: usize = 10;
pub const BAND_LABELS: [&str; BANDS] = ["31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"];
pub const BAND_FREQUENCIES: [f32; BANDS] = [31., 62., 125., 250., 500., 1_000., 2_000., 4_000., 8_000., 16_000.];
pub const DEFAULT_Q: f32 = 1.414;
pub const MAX_GAIN_DB: f32 = 12.;

pub const PRESETS: [(&str, [i32; BANDS]); 11] = [
    ("Flat", [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]),
    ("Extended", [4, 2, 0, 0, 0, 0, 0, 1, 2, 4]),
    ("Bass Boost", [9, 8, 6, 3, 0, 0, 0, 1, 2, 2]),
    ("Less Bass", [-8, -7, -5, -2, 0, 0, 0, 0, 0, 0]),
    ("Vocal", [-3, -2, 0, 2, 5, 6, 4, 2, 0, -1]),
    ("Rock", [5, 4, 2, -1, -2, 0, 3, 5, 5, 4]),
    ("Electronic", [7, 6, 2, 0, -2, 1, 2, 4, 6, 6]),
    ("Acoustic", [2, 3, 3, 2, 1, 2, 3, 4, 3, 2]),
    ("Podcast", [-4, -3, -1, 2, 5, 6, 4, 1, -2, -3]),
    ("Dance", [6, 5, 2, 1, -1, 1, 3, 5, 5, 4]),
    ("Night", [-2, -1, 0, 2, 3, 3, 2, 0, -2, -3]),
];

/// One second-order section, normalised so a0 is 1 (Audio EQ Cookbook, Robert Bristow-Johnson).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Coefficients {
    pub b0: f64,
    pub b1: f64,
    pub b2: f64,
    pub a1: f64,
    pub a2: f64,
}

impl Coefficients {
    pub const PASSTHROUGH: Self = Self { b0: 1., b1: 0., b2: 0., a1: 0., a2: 0. };

    /// Peaking EQ: a graphic-equalizer band is exactly this filter. Q ≈ 1.41 gives the one-octave width ten octave bands want.
    pub fn peaking(freq: f32, gain_db: f32, q: f32, sample_rate: u32) -> Self {
        if gain_db == 0. {
            return Self::PASSTHROUGH;
        }
        let a = 10f64.powf(gain_db as f64 / 40.);
        let w0 = 2. * PI * freq as f64 / sample_rate as f64;
        let (cos, alpha) = (w0.cos(), w0.sin() / (2. * q as f64));
        let a0 = 1. + alpha / a;
        Self { b0: (1. + alpha * a) / a0, b1: -2. * cos / a0, b2: (1. - alpha * a) / a0, a1: -2. * cos / a0, a2: (1. - alpha / a) / a0 }
    }
}

/// A running filter, one per channel per band. Direct Form I: the form whose behaviour is easiest to trust when coefficients change mid-stream.
#[derive(Clone, Copy)]
struct Biquad {
    c: Coefficients,
    x1: f64,
    x2: f64,
    y1: f64,
    y2: f64,
}

impl Biquad {
    const NEW: Self = Self { c: Coefficients::PASSTHROUGH, x1: 0., x2: 0., y1: 0., y2: 0. };

    fn process(&mut self, input: f32) -> f32 {
        let (c, x) = (self.c, input as f64);
        let y = c.b0 * x + c.b1 * self.x1 + c.b2 * self.x2 - c.a1 * self.y1 - c.a2 * self.y2;
        (self.x2, self.x1, self.y2, self.y1) = (self.x1, x, self.y1, y);
        y as f32
    }
}

/// What the person set: ten gains (dB) and a preamp (dB).
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct EqSettings {
    pub gains_db: [f32; BANDS],
    pub preamp_db: f32,
}

/// Ten bands and a preamp over interleaved samples. Settings can change while it runs.
pub struct Equalizer {
    sample_rate: u32,
    filters: Vec<[Biquad; BANDS]>, // one row per channel
    preamp: f32,
    enabled: bool,
}

impl Equalizer {
    pub fn new(sample_rate: u32, channels: usize) -> Self {
        Self { sample_rate, filters: vec![[Biquad::NEW; BANDS]; channels], preamp: 1., enabled: false }
    }

    /// Gains are clamped to ±12 dB. Flat gains and 0 dB leave the audio untouched.
    pub fn configure(&mut self, s: &EqSettings) {
        for (band, gain) in s.gains_db.iter().enumerate() {
            let c = Coefficients::peaking(BAND_FREQUENCIES[band], gain.clamp(-MAX_GAIN_DB, MAX_GAIN_DB), DEFAULT_Q, self.sample_rate);
            self.filters.iter_mut().for_each(|channel| channel[band].c = c);
        }
        self.preamp = 10f32.powf(s.preamp_db / 20.);
        self.enabled = *s != EqSettings::default();
    }

    pub fn process(&mut self, interleaved: &mut [f32]) {
        if !self.enabled {
            return;
        }
        let channels = self.filters.len();
        for (i, sample) in interleaved.iter_mut().enumerate() {
            let s = self.filters[i % channels].iter_mut().fold(*sample * self.preamp, |s, band| band.process(s));
            *sample = s.clamp(-1., 1.); // a boost must not wrap into a crackle
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sine(freq: f64, amp: f64, n: usize) -> Vec<f32> {
        (0..n).map(|i| (amp * (2. * PI * freq * i as f64 / 44_100.).sin()) as f32).collect()
    }

    /// Gain in dB of the settled signal: the RMS of the last second against the input's.
    fn measure_db(freq: f64, gains_db: [f32; BANDS], preamp_db: f32) -> f64 {
        let mut eq = Equalizer::new(44_100, 1);
        eq.configure(&EqSettings { gains_db, preamp_db });
        let mut buf = sine(freq, 0.1, 88_200);
        eq.process(&mut buf);
        let rms = (buf[44_100..].iter().map(|&x| (x as f64).powi(2)).sum::<f64>() / 44_100.).sqrt();
        20. * (rms / (0.1 / 2f64.sqrt())).log10()
    }

    fn only(band: usize, gain: f32) -> [f32; BANDS] {
        let mut g = [0.; BANDS];
        g[band] = gain;
        g
    }

    fn in_range(v: f64, lo: f64, hi: f64) {
        assert!((lo..=hi).contains(&v), "{v} is not in {lo}..{hi}");
    }

    #[test]
    fn a_band_boosts_its_own_frequency_by_its_gain() {
        in_range(measure_db(1000., only(5, 9.), 0.), 8.5, 9.5);
    }

    #[test]
    fn a_band_cuts_its_own_frequency_by_its_gain() {
        in_range(measure_db(1000., only(5, -9.), 0.), -9.5, -8.5);
    }

    #[test]
    fn a_far_away_frequency_is_left_alone() {
        in_range(measure_db(100., only(9, 12.), 0.), -0.3, 0.3);
    }

    #[test]
    fn flat_leaves_the_audio_untouched() {
        in_range(measure_db(1000., [0.; BANDS], 0.), -0.001, 0.001);
    }

    #[test]
    fn preamp_scales_everything() {
        in_range(measure_db(1000., [0.; BANDS], -6.), -6.1, -5.9);
    }

    #[test]
    fn a_huge_boost_is_clipped_not_wrapped() {
        let mut eq = Equalizer::new(44_100, 1);
        eq.configure(&EqSettings { gains_db: [0.; BANDS], preamp_db: 12. });
        let mut buf = sine(1000., 0.9, 1000);
        eq.process(&mut buf);
        assert!(buf.iter().all(|s| (-1. ..=1.).contains(s)));
        assert!(buf.contains(&1.));
    }

    #[test]
    fn gains_beyond_twelve_are_clamped() {
        in_range(measure_db(1000., only(5, 40.), 0.), 11.5, 12.5);
    }

    #[test]
    fn presets_are_the_ten_bands_of_the_phone() {
        assert_eq!(PRESETS.iter().find(|p| p.0 == "Bass Boost").unwrap().1, [9, 8, 6, 3, 0, 0, 0, 1, 2, 2]);
    }

    #[test]
    fn each_channel_keeps_its_own_filter_state() {
        let mut eq = Equalizer::new(44_100, 2);
        eq.configure(&EqSettings { gains_db: only(5, 9.), preamp_db: 0. });
        let mut buf: Vec<f32> = sine(1000., 0.1, 4_410).into_iter().flat_map(|s| [s, 0.]).collect();
        eq.process(&mut buf);
        assert!(buf.iter().skip(1).step_by(2).all(|&s| s == 0.)); // a silent right channel stays silent
    }
}
