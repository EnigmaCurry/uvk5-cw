//! Tells a tone from static: a decoder makes letters out of noise.

use std::collections::VecDeque;
use std::sync::Arc;

use rustfft::{Fft, FftPlanner, num_complex::Complex};

/// Where a CW tone can be, in Hz: what the decoder looks at.
const BAND: (f32, f32) = (300.0, 1200.0);
/// A tenth of a second has a tone in it when this much of the band's sound is at one pitch.
const SHARE: f32 = 0.45;
/// Quieter than this (dBFS) is nothing, whatever its pitch.
const SILENCE: f32 = -75.0;
/// There is a signal when this many of the last ten blocks had a tone at much the same pitch.
const BLOCKS: usize = 3;
/// How far (seconds) from a signal copy still counts.
const NEAR: f64 = 1.5;

pub struct Gate {
    rate: f32,
    block: Vec<f32>,
    size: usize,
    fft: Arc<dyn Fft<f32>>,
    /// The pitch in each of the last ten blocks, or None.
    recent: VecDeque<Option<f32>>,
    blocks: u64,
    /// When there was a signal, in seconds of audio: from, to.
    spans: VecDeque<(f64, f64)>,
    pub level: f32,
}

impl Gate {
    pub fn new(rate: f32) -> Self {
        let size = (rate / 10.0) as usize;
        Self {
            rate,
            block: Vec::with_capacity(size),
            size,
            fft: FftPlanner::new().plan_fft_forward(size),
            recent: VecDeque::new(),
            blocks: 0,
            spans: VecDeque::new(),
            level: -100.0,
        }
    }

    pub fn push(&mut self, samples: &[f32]) {
        for &s in samples {
            self.block.push(s);
            if self.block.len() == self.size {
                self.measure();
                self.block.clear();
            }
        }
    }

    fn measure(&mut self) {
        let power = self.block.iter().map(|s| s * s).sum::<f32>() / self.size as f32;
        self.level = 10.0 * power.max(1e-10).log10();
        let pitch = if self.level > SILENCE { self.pitch() } else { None };
        self.blocks += 1;
        self.recent.push_back(pitch);
        if self.recent.len() > 10 {
            self.recent.pop_front();
        }
        // The peaks of noise jump about; a station stays where it is.
        let steady = pitch.is_some_and(|p| {
            self.recent.iter().flatten().filter(|q| (*q - p).abs() <= 40.0).count() >= BLOCKS
        });
        if !steady {
            return;
        }
        let now = self.blocks as f64 / 10.0;
        match self.spans.back_mut() {
            Some(last) if now - last.1 <= NEAR => last.1 = now,
            _ => self.spans.push_back((now - 0.5, now)),
        }
        while self.spans.front().is_some_and(|s| now - s.1 > 60.0) {
            self.spans.pop_front();
        }
    }

    /// The pitch that most of the band's sound is at, if there is one.
    fn pitch(&self) -> Option<f32> {
        let n = self.size as f32;
        let mut x: Vec<Complex<f32>> = (self.block.iter().enumerate())
            .map(|(i, s)| Complex::new(s * (0.5 - 0.5 * (std::f32::consts::TAU * i as f32 / n).cos()), 0.0))
            .collect();
        self.fft.process(&mut x);
        let hz = self.rate / n;
        let (lo, hi) = ((BAND.0 / hz) as usize, (BAND.1 / hz) as usize);
        let p: Vec<f32> = x[lo..=hi].iter().map(|c| c.norm_sqr()).collect();
        let total: f32 = p.iter().sum();
        let peak = (0..p.len()).max_by(|&a, &b| p[a].total_cmp(&p[b]))?;
        // keying spreads it over a few bins
        let near: f32 = p[peak.saturating_sub(2)..(peak + 3).min(p.len())].iter().sum();
        (total > 0.0 && near >= SHARE * total).then(|| (lo + peak) as f32 * hz)
    }

    /// Was there a signal about when this was heard?
    pub fn near(&self, at: f64) -> bool {
        self.spans.iter().any(|s| at >= s.0 - NEAR && at <= s.1 + NEAR)
    }

    pub fn signal(&self) -> bool {
        self.spans.back().is_some_and(|s| self.blocks as f64 / 10.0 - s.1 <= 0.5)
    }
}
