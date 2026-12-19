//! What is playing, as a few bars for the equalizer page.

pub const BARS: usize = 32;

/// How strong each of `BARS` frequencies, spaced evenly to the ear from 30 Hz to 16 kHz, is: 0 (quiet) to 1 (full).
pub fn bars(mono: &[f32], rate: u32) -> Vec<f32> {
    let n = mono.len();
    if n < 2 {
        return vec![0.; BARS];
    }
    let windowed: Vec<f32> = mono.iter().enumerate().map(|(i, s)| s * (0.5 - 0.5 * (std::f32::consts::TAU * i as f32 / (n - 1) as f32).cos())).collect();
    (0..BARS)
        .map(|bar| {
            let hz = 30. * (16_000f32 / 30.).powf(bar as f32 / (BARS - 1) as f32);
            // Goertzel: the strength of one frequency without a whole transform
            let k = 2. * (std::f32::consts::TAU * hz / rate as f32).cos();
            let (a, b) = windowed.iter().fold((0f32, 0f32), |(a, b), &x| (x + k * a - b, a));
            let amplitude = (a * a + b * b - k * a * b).max(0.).sqrt() * 4. / n as f32;
            // music has less and less up high: tilted by 3 dB an octave, as analysers are, so the top still moves
            ((20. * amplitude.max(1e-6).log10() + 10. * (hz / 1000.).log10() + 60.) / 60.).clamp(0., 1.)
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_tone_shows_at_its_own_bar_and_silence_shows_nothing() {
        let tone: Vec<f32> = (0..2048).map(|i| (std::f32::consts::TAU * 1000. * i as f32 / 48_000.).sin() * 0.5).collect();
        let got = bars(&tone, 48_000);
        let loudest = (0..BARS).max_by(|&a, &b| got[a].total_cmp(&got[b])).unwrap();
        let hz = 30. * (16_000f32 / 30.).powf(loudest as f32 / (BARS - 1) as f32);
        assert!((800. ..1250.).contains(&hz), "{hz} {got:?}");
        assert!(bars(&[0.; 2048], 48_000).iter().all(|&b| b == 0.));
    }
}
