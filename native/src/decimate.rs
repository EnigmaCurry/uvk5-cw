//! From the recording's rate down to the decoder's 3200 Hz.
//!
//! code-smore does this for any rate, and works out its filter anew for every
//! sample, which took most of the time. At a whole ratio (48 kHz: 15) the
//! weights are always the same: this is the same filter, worked out once.

use std::f64::consts::PI;

pub const RATE: u32 = code_smore::ml_decoder::SR;
const CUTOFF: f64 = 1400.0;
const HALF: usize = 512;
const BETA: f64 = 0.1102 * (80.0 - 8.7);

pub struct Decimator {
    weights: Vec<f32>,
    ratio: usize,
    /// Starts with silence, so that the first sample out is the first one in.
    buf: Vec<f32>,
}

fn bessel_i0(x: f64) -> f64 {
    let (mut sum, mut term) = (1.0, 1.0);
    for k in 1..64 {
        term *= x * x / 4.0 / (k * k) as f64;
        sum += term;
    }
    sum
}

impl Decimator {
    /// None if the rate is not a multiple of the decoder's.
    pub fn new(rate: u32) -> Option<Self> {
        if rate <= RATE || !rate.is_multiple_of(RATE) {
            return None;
        }
        let fc = CUTOFF / rate as f64;
        let weights = (-(HALF as i64)..=HALF as i64)
            .map(|d| {
                let d = d as f64;
                let h = if d == 0.0 { 2.0 * fc } else { (2.0 * PI * fc * d).sin() / (PI * d) };
                let u = 1.0 - (d / HALF as f64).powi(2);
                (h * bessel_i0(BETA * u.sqrt()) / bessel_i0(BETA)) as f32
            })
            .collect();
        Some(Self { weights, ratio: (rate / RATE) as usize, buf: vec![0.0; HALF] })
    }

    pub fn push(&mut self, samples: &[f32]) -> Vec<f32> {
        self.buf.extend_from_slice(samples);
        let mut out = Vec::with_capacity(samples.len() / self.ratio + 1);
        let mut at = 0;
        while at + self.weights.len() <= self.buf.len() {
            // in lanes, which the compiler turns into vector instructions
            let mut sums = [0.0f32; 8];
            for (s, w) in self.buf[at..at + self.weights.len()].chunks(8).zip(self.weights.chunks(8)) {
                for ((sum, s), w) in sums.iter_mut().zip(s).zip(w) {
                    *sum += s * w;
                }
            }
            out.push(sums.iter().sum());
            at += self.ratio;
        }
        self.buf.drain(..at);
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_same_as_the_decoders_own() {
        let mut seed = 5u32;
        let x: Vec<f32> = (0..48_000)
            .map(|_| {
                seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                seed as f32 / u32::MAX as f32 - 0.5
            })
            .collect();
        let mut theirs = code_smore::resampler::Resampler::new(48_000.0, RATE as f32);
        let mut ours = Decimator::new(48_000).unwrap();
        let (mut a, mut b) = (Vec::new(), Vec::new());
        for piece in x.chunks(4_801) {
            a.extend(theirs.push(piece));
            b.extend(ours.push(piece));
        }
        assert!(a.len() > 3_100 && a.len().abs_diff(b.len()) <= 1, "{} {}", a.len(), b.len());
        for (i, (a, b)) in a.iter().zip(&b).enumerate() {
            assert!((a - b).abs() < 1e-4, "sample {i}: {a} {b}");
        }
    }
}
