//! What the app would show for a recording: cargo run --release --example decode FILE.wav...
use cw_receive::Receiver;

fn main() {
    for path in std::env::args().skip(1) {
        let mut wav = hound::WavReader::open(&path).expect("a 16 bit WAV file");
        let spec = wav.spec();
        let pcm: Vec<f32> = (wav.samples::<i16>().step_by(spec.channels as usize))
            .map(|s| s.unwrap() as f32 / 32768.0).collect();
        let mut r = Receiver::new(spec.sample_rate).unwrap();
        let (start, mut text, mut heard) = (std::time::Instant::now(), String::new(), 0);
        for piece in pcm.chunks(spec.sample_rate as usize / 10) {
            let c = r.push(piece);
            heard += c.signal as usize;
            text += &c.text;
            if c.end && !text.ends_with('\n') && !text.is_empty() { text.push('\n') }
        }
        text += &r.finish().text;
        let seconds = pcm.len() as f32 / spec.sample_rate as f32;
        println!("== {path}: {seconds:.0} s, signal {:.0} s, {:.0} times real time\n{}", heard as f32 / 10.0,
                 seconds / start.elapsed().as_secs_f32(), text.trim());
    }
}
