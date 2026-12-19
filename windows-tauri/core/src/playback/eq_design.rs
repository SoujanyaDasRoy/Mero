//! The arithmetic behind "every preset plays at the same loudness" and "import a headphone profile": the real response of a set of
//! filters, a loudness-weighted level match for the preamp, reading AutoEq and Equalizer APO text, and fitting any curve onto Mero's
//! ten bands. The same maths as the phone's EqDesign.kt.

use std::{f64::consts::PI, sync::LazyLock};

use regex_lite::Regex;

use super::equalizer::{BAND_FREQUENCIES, BANDS, Bands, Coefficients, DEFAULT_Q};

const SAMPLE_RATE: f64 = 48_000.;

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Kind {
    Peak,
    LowShelf,
    HighShelf,
}

/// One filter of an imported profile.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Filter {
    pub kind: Kind,
    pub freq: f64,
    pub gain_db: f64,
    pub q: f64,
}

/// An imported profile: its own preamp if it gave one, and either filters or a graphic curve (frequency, dB).
#[derive(Debug, Clone, PartialEq)]
pub struct Profile {
    pub preamp_db: Option<f64>,
    pub filters: Vec<Filter>,
    pub graphic: Vec<(f64, f64)>,
}

/// Third-octave points from 20 Hz to 20 kHz: where curves are compared.
fn grid() -> impl Iterator<Item = f64> {
    (0..31).map(|i| 20. * 2f64.powf(i as f64 / 3.))
}

fn coefficients(f: &Filter) -> Coefficients {
    if f.kind == Kind::Peak {
        return Coefficients::peaking(f.freq as f32, f.gain_db as f32, f.q as f32, SAMPLE_RATE as u32);
    }
    // Audio EQ Cookbook shelves, Q-style slope
    let a = 10f64.powf(f.gain_db / 40.);
    let w0 = 2. * PI * f.freq / SAMPLE_RATE;
    let (cos, s) = (w0.cos(), 2. * a.sqrt() * w0.sin() / (2. * f.q));
    let low = f.kind == Kind::LowShelf;
    let sign = if low { -1. } else { 1. };
    let b0 = a * ((a + 1.) + sign * (a - 1.) * cos + s);
    let b1 = -2. * sign * a * ((a - 1.) + sign * (a + 1.) * cos);
    let b2 = a * ((a + 1.) + sign * (a - 1.) * cos - s);
    let a0 = (a + 1.) - sign * (a - 1.) * cos + s;
    let a1 = 2. * sign * ((a - 1.) - sign * (a + 1.) * cos);
    let a2 = (a + 1.) - sign * (a - 1.) * cos - s;
    Coefficients { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0 }
}

fn magnitude_db(c: &Coefficients, freq: f64) -> f64 {
    let w = 2. * PI * freq / SAMPLE_RATE;
    let (nr, ni) = (c.b0 + c.b1 * w.cos() + c.b2 * (2. * w).cos(), -(c.b1 * w.sin() + c.b2 * (2. * w).sin()));
    let (dr, di) = (1. + c.a1 * w.cos() + c.a2 * (2. * w).cos(), -(c.a1 * w.sin() + c.a2 * (2. * w).sin()));
    10. * ((nr * nr + ni * ni) / (dr * dr + di * di)).log10()
}

pub fn response_db(filters: &[Filter], freq: f64) -> f64 {
    filters.iter().map(|f| magnitude_db(&coefficients(f), freq)).sum()
}

/// Mero's ten bands at these gains, as filters.
pub fn bands(gains_db: &[f32; BANDS]) -> Vec<Filter> {
    gains_db.iter().zip(BAND_FREQUENCIES).map(|(g, f)| Filter { kind: Kind::Peak, freq: f as f64, gain_db: *g as f64, q: DEFAULT_Q as f64 }).collect()
}

/// How much the ear notices each part of the range: fully from 100 Hz to 6 kHz, less at the ends.
fn weight(f: f64) -> f64 {
    if f < 100. {
        0.4 + 0.6 * (f / 20.).ln() / 5f64.ln()
    } else if f > 6_000. {
        (1. - 0.6 * (f / 6_000.).ln() / (20_000f64 / 6_000.).ln()).max(0.4)
    } else {
        1.
    }
}

/// The preamp that makes these gains about as loud as flat: minus their loudness-weighted average, so a bass boost is turned down
/// and a cut is turned up. Never lifts more than 6 dB, and keeps the loudest point at or under +6 dB.
pub fn auto_preamp_db(curve: &Bands) -> f64 {
    let filters: Vec<Filter> = curve.iter().map(|b| Filter { kind: Kind::Peak, freq: b.freq as f64, gain_db: b.gain as f64, q: b.q as f64 }).collect();
    let resp: Vec<(f64, f64)> = grid().map(|f| (f, response_db(&filters, f))).collect();
    let mean = resp.iter().map(|(f, r)| weight(*f) * r).sum::<f64>() / resp.iter().map(|(f, _)| weight(*f)).sum::<f64>();
    let peak = resp.iter().map(|r| r.1).fold(f64::MIN, f64::max);
    ((-mean).min(6. - peak).clamp(-12., 6.) * 10.).round() / 10.
}

/// Reads AutoEq's ParametricEQ, FixedBandEQ or GraphicEQ text, or an Equalizer APO config. None when nothing in it is an EQ.
pub fn parse(text: &str) -> Option<Profile> {
    static FILTER: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)Filter\s*\d*\s*:\s*ON\s+(PK|PEQ|LSC|LS|LSQ|HSC|HS|HSQ)\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+(-?[\d.]+)\s*dB(?:\s+Q\s+([\d.]+))?").unwrap());
    static PREAMP: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)Preamp\s*:\s*(-?[\d.]+)\s*dB").unwrap());
    let preamp_db = PREAMP.captures(text).and_then(|c| c[1].parse().ok());
    let filters: Vec<Filter> = FILTER
        .captures_iter(text)
        .filter_map(|c| {
            let kind = match &*c[1].to_uppercase() {
                "LSC" | "LS" | "LSQ" => Kind::LowShelf,
                "HSC" | "HS" | "HSQ" => Kind::HighShelf,
                _ => Kind::Peak,
            };
            let q = c.get(4).and_then(|q| q.as_str().parse().ok()).unwrap_or(if kind == Kind::Peak { DEFAULT_Q as f64 } else { 0.707 });
            Some(Filter { kind, freq: c[2].parse().ok()?, gain_db: c[3].parse().ok()?, q })
        })
        .filter(|f| f.freq > 10. && f.freq < 24_000. && f.q > 0.)
        .collect();
    let lower = text.to_lowercase();
    let mut graphic: Vec<(f64, f64)> = lower.find("graphiceq:").map_or_else(Vec::new, |at| {
        let line = text[at + 10..].lines().next().unwrap_or("");
        line.split(';').filter_map(|pair| {
            let mut parts = pair.split_whitespace();
            Some((parts.next()?.parse().ok()?, parts.next()?.parse().ok()?))
        }).collect()
    });
    graphic.sort_by(|a, b| a.0.total_cmp(&b.0));
    (!filters.is_empty() || !graphic.is_empty()).then_some(Profile { preamp_db, filters, graphic })
}

/// The profile's own response at `freq` (on a log axis between the points of a graphic curve).
pub fn target_db(p: &Profile, freq: f64) -> f64 {
    if !p.filters.is_empty() {
        return response_db(&p.filters, freq);
    }
    let pts = &p.graphic;
    match pts.iter().position(|pt| pt.0 >= freq) {
        Some(0) => pts[0].1,
        None => pts.last().map_or(0., |pt| pt.1),
        Some(i) => {
            let t = (freq / pts[i - 1].0).ln() / (pts[i].0 / pts[i - 1].0).ln();
            pts[i - 1].1 + t * (pts[i].1 - pts[i - 1].1)
        }
    }
}

/// Mero's ten gains whose combined response best follows the profile at the band centres. Neighbouring bands overlap, so a few rounds
/// of correction instead of copying the numbers. Within ±12 dB.
pub fn fit(p: &Profile) -> [f32; BANDS] {
    let target = BAND_FREQUENCIES.map(|f| target_db(p, f as f64));
    let mut gains = target.map(|t| t.clamp(-12., 12.) as f32);
    for _ in 0..30 {
        let filters = bands(&gains);
        for (i, g) in gains.iter_mut().enumerate() {
            let error = target[i] - response_db(&filters, BAND_FREQUENCIES[i] as f64);
            *g = (*g as f64 + 0.5 * error).clamp(-12., 12.) as f32;
        }
    }
    gains.map(|g| (g * 10.).round() / 10.)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::playback::equalizer::{EqSettings, PRESETS};

    fn auto(gains: [f32; BANDS]) -> f64 {
        auto_preamp_db(&EqSettings::from_gains(gains, 0.).bands)
    }

    fn preset(name: &str) -> [f32; BANDS] {
        PRESETS.iter().find(|p| p.0 == name).unwrap().1.map(|g| g as f32)
    }

    fn near(a: f64, b: f64, by: f64) -> bool {
        (a - b).abs() <= by
    }

    const AUTO_EQ: &str = "Preamp: -6.3 dB\nFilter 1: ON LSC Fc 105 Hz Gain 6.0 dB Q 0.70\nFilter 2: ON PK Fc 1000 Hz Gain -3.0 dB Q 1.41\nFilter 3: ON HSC Fc 10000 Hz Gain -2.5 dB Q 0.70";

    #[test]
    fn a_filter_has_its_gain_at_its_centre_and_none_far_away() {
        let f = [Filter { kind: Kind::Peak, freq: 1000., gain_db: 6., q: 1.414 }];
        assert!(near(response_db(&f, 1000.), 6., 0.05) && near(response_db(&f, 20.), 0., 0.05));
    }

    #[test]
    fn shelves_lift_their_side() {
        let low = [Filter { kind: Kind::LowShelf, freq: 100., gain_db: 6., q: 0.707 }];
        assert!((5.5..=6.1).contains(&response_db(&low, 25.)) && near(response_db(&low, 5000.), 0., 0.2));
        let high = [Filter { kind: Kind::HighShelf, freq: 5000., gain_db: 6., q: 0.707 }];
        assert!((5.5..=6.1).contains(&response_db(&high, 18_000.)) && near(response_db(&high, 100.), 0., 0.2));
    }

    #[test]
    fn presets_play_at_about_the_same_loudness() {
        assert_eq!(auto([0.; BANDS]), 0.);
        assert!(auto(preset("Bass Boost")) < -1. && auto(preset("Less Bass")) > 0.5);
        assert!(PRESETS.iter().all(|p| (-12. ..=6.).contains(&auto(p.1.map(|g| g as f32)))));
    }

    #[test]
    fn the_peak_stays_under_six_db() {
        let mut gains = [0.; BANDS];
        gains[..2].fill(12.);
        let peak = grid().map(|f| response_db(&bands(&gains), f)).fold(f64::MIN, f64::max);
        assert!(peak + auto(gains) <= 6.05);
    }

    #[test]
    fn profiles_are_read() {
        let p = parse(AUTO_EQ).unwrap();
        assert_eq!((p.preamp_db, p.filters.iter().map(|f| f.kind).collect::<Vec<_>>(), p.filters[1].freq), (Some(-6.3), vec![Kind::LowShelf, Kind::Peak, Kind::HighShelf], 1000.));
        let g = parse("GraphicEQ: 20 4.0; 1000 0.0; 20000 -4.0").unwrap();
        assert!(g.graphic.len() == 3 && near(target_db(&g, 1000.), 0., 1e-3) && (1.5..=2.5).contains(&target_db(&g, 141.)));
        assert_eq!(parse("hello world"), None);
    }

    #[test]
    fn fitting_follows_the_profile_and_gives_one_of_our_own_bands_back() {
        let p = parse(AUTO_EQ).unwrap();
        let ours = bands(&fit(&p));
        assert!(BAND_FREQUENCIES.iter().all(|&f| near(response_db(&ours, f as f64), target_db(&p, f as f64), 1.)));
        let own = Profile { preamp_db: None, filters: vec![Filter { kind: Kind::Peak, freq: 1000., gain_db: 5., q: DEFAULT_Q as f64 }], graphic: vec![] };
        let g = fit(&own);
        assert!(near(g[5] as f64, 5., 0.5) && near(g[0] as f64, 0., 0.5));
    }
}
