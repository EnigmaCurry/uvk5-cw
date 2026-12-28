//! Live CW copy from audio, for the app: code-smore's streaming decoder, with
//! a gate that drops the letters it makes out of static, and its JNI face.

mod decimate;
mod gate;

use std::sync::{Arc, OnceLock};

use code_smore::ml_decoder::{CwModel, StreamUpdate, StreamingCwDecoder};
use code_smore::receive::ReceiveOptions;
use decimate::Decimator;
use gate::Gate;
use jni::JNIEnv;
use jni::objects::{JClass, JShortArray};
use jni::sys::{jint, jlong, jstring};
use serde_json::json;

/// Seconds. code-smore guesses every 0.4 s, but each guess decodes up to six seconds of sound again: work for a phone.
const GUESS_EVERY: f32 = 1.0;

/// What changed with one piece of audio.
#[derive(Debug, Default)]
pub struct Copy {
    /// New text that stays as it is.
    pub text: String,
    /// The decoder's guess at what comes next, which may still change.
    pub guess: String,
    /// The transmission is over.
    pub end: bool,
    pub signal: bool,
    /// Of the sound, in dBFS.
    pub level: f32,
    pub wpm: Option<u32>,
    pub tone_hz: Option<f32>,
    pub rst: Option<String>,
}

pub struct Receiver {
    decimator: Decimator,
    decoder: StreamingCwDecoder,
    gate: Gate,
}

impl Receiver {
    /// `rate` is 48000, or another multiple of 3200.
    pub fn new(rate: u32) -> Result<Self, String> {
        static MODEL: OnceLock<Result<Arc<CwModel>, String>> = OnceLock::new();
        let model = MODEL.get_or_init(|| CwModel::embedded().map(Arc::new).map_err(|e| e.to_string())).clone()?;
        let config = ReceiveOptions::default().decoder_config();
        let decoder = StreamingCwDecoder::with_config(model, decimate::RATE as f32, 6.0, 1.2, GUESS_EVERY, config)
            .map_err(|e| e.to_string())?;
        let decimator = Decimator::new(rate).ok_or("a sample rate that is not a multiple of 3200")?;
        Ok(Self { decimator, decoder, gate: Gate::new(rate as f32) })
    }

    pub fn push(&mut self, samples: &[f32]) -> Copy {
        self.gate.push(samples);
        let update = self.decoder.push_audio(&self.decimator.push(samples));
        self.copy(update)
    }

    /// No more audio: what the decoder still has.
    pub fn finish(&mut self) -> Copy {
        let (committed, confidence, _) = self.decoder.flush();
        self.copy(StreamUpdate { committed, confidence, message_end: true, ..Default::default() })
    }

    fn copy(&mut self, update: StreamUpdate) -> Copy {
        let mut text = String::new();
        if !update.committed.is_empty() {
            for (piece, at) in self.decoder.released() {
                if self.gate.near(*at) {
                    text.push_str(piece);
                }
            }
        }
        // the preview is everything so far, and the guess at its end
        let guess = match update.preview.strip_prefix(self.decoder.committed_text()) {
            Some(guess) if self.gate.near(self.decoder.stream_time_s() as f64 - 0.7) => guess.to_string(),
            _ => String::new(),
        };
        let signal = self.gate.signal();
        let metrics = update.metrics.filter(|_| signal);
        Copy {
            text,
            guess,
            end: update.message_end,
            signal,
            level: self.gate.level,
            wpm: metrics.as_ref().and_then(|m| m.wpm),
            tone_hz: metrics.as_ref().and_then(|m| m.tone_hz),
            rst: metrics.and_then(|m| m.rst),
        }
    }
}

impl Copy {
    fn json(&self) -> String {
        json!({"text": self.text, "guess": self.guess, "end": self.end, "signal": self.signal, "level": self.level,
               "wpm": self.wpm, "tone": self.tone_hz, "rst": self.rst}).to_string()
    }
}

// -- JNI: class Decoder. A handle is a Box<Receiver>; the app uses it from one thread at a time. --

fn string(env: &mut JNIEnv, text: &str) -> jstring {
    env.new_string(text).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// A panic must not cross into Java.
fn guarded<T>(env: &mut JNIEnv, failed: T, f: impl FnOnce(&mut JNIEnv) -> Result<T, String>) -> T {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(env)));
    match result.unwrap_or_else(|_| Err("the decoder failed".into())) {
        Ok(value) => value,
        Err(why) => {
            let _ = env.throw_new("java/lang/IllegalStateException", why);
            failed
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_enigmacurry_uvk5_1cw_Decoder_open(mut env: JNIEnv, _: JClass, rate: jint) -> jlong {
    guarded(&mut env, 0, |_| Ok(Box::into_raw(Box::new(Receiver::new(rate as u32)?)) as jlong))
}

/// # Safety
/// `handle` is from `open`, and not yet closed.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_enigmacurry_uvk5_1cw_Decoder_push(
    mut env: JNIEnv, _: JClass, handle: jlong, pcm: JShortArray, count: jint,
) -> jstring {
    guarded(&mut env, std::ptr::null_mut(), |env| {
        let receiver = unsafe { (handle as *mut Receiver).as_mut() }.ok_or("closed")?;
        let mut samples = vec![0i16; count.max(0) as usize];
        env.get_short_array_region(&pcm, 0, &mut samples).map_err(|e| e.to_string())?;
        let samples: Vec<f32> = samples.iter().map(|&s| s as f32 / 32768.0).collect();
        let copy = receiver.push(&samples).json();
        Ok(string(env, &copy))
    })
}

/// # Safety
/// `handle` is from `open`, and not used again.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_enigmacurry_uvk5_1cw_Decoder_close(mut env: JNIEnv, _: JClass, handle: jlong) -> jstring {
    guarded(&mut env, std::ptr::null_mut(), |env| {
        if handle == 0 {
            return Err("closed".into());
        }
        let copy = unsafe { Box::from_raw(handle as *mut Receiver) }.finish().json();
        Ok(string(env, &copy))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const RATE: f32 = 48000.0;

    /// Keyed at 20 WPM on 700 Hz in static, as short pieces like the app's.
    fn copy(text: &[&str], tone: f32, noise: f32) -> (String, bool) {
        let mut seed = 1u32;
        let mut pcm: Vec<f32> = Vec::new();
        let mut put = |on: bool, units: f32| {
            for _ in 0..(units * 0.06 * RATE) as usize {
                seed ^= seed << 13;
                seed ^= seed >> 17;
                seed ^= seed << 5;
                let t = pcm.len() as f32 / RATE;
                let s = noise * (seed as f32 / u32::MAX as f32 - 0.5);
                pcm.push(s + if on { tone * (std::f32::consts::TAU * 700.0 * t).sin() } else { 0.0 });
            }
        };
        put(false, 100.0);
        for c in text {
            for e in c.chars() {
                put(e != ' ', if e == '-' { 3.0 } else { 1.0 });
                put(false, 1.0);
            }
            put(false, 2.0);
        }
        put(false, 120.0);
        let mut r = Receiver::new(RATE as u32).unwrap();
        let (mut text, mut ended) = (String::new(), false);
        for piece in pcm.chunks(4800) {
            let c = r.push(piece);
            text += &c.text;
            ended |= c.end && !text.is_empty();
        }
        (text + &r.finish().text, ended)
    }

    #[test]
    fn copies_a_message_in_static() {
        let cq = ["-.-.", "--.-", "   ", "-..", ".", "   ", ".-", "..", "--...", "-..-", ".--."];
        let (text, ended) = copy(&cq, 0.2, 0.3);
        assert_eq!(text.trim(), "CQ DE AI7XP");
        assert!(ended);
    }

    #[test]
    fn static_and_silence_are_not_text() {
        for noise in [0.0, 0.01, 0.9] {
            assert_eq!(copy(&[], 0.0, noise).0.trim(), "", "noise {noise}");
        }
    }
}
