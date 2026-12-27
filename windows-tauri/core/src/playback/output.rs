//! One song on its way to the speakers: decoded on a thread of its own, equalized and scaled as Windows asks for it.

use std::{
    collections::VecDeque,
    sync::{Arc, Mutex, MutexGuard, atomic::{AtomicBool, Ordering::Relaxed}, mpsc},
    thread,
    time::{Duration, Instant},
};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};

use super::{crossfeed::Crossfeed, decode::Decoder, equalizer::{EqSettings, Equalizer}, loudness::Leveler, silence::{Gaps, Silence}, stretch::Stretch};

/// How many of the latest samples are kept for the equalizer page's bars.
const RECENT: usize = 2048;

/// What is done to the sound besides the equalizer.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Sound {
    /// 0 (off) to 1.
    pub crossfeed: f32,
    pub even_volume: bool,
    pub skip_silence: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub enum OutputEvent {
    /// The song played to its end by itself.
    Ended,
    /// There is nothing to play through, or it stopped working and did not come back.
    Lost,
    /// It carries on, but not from where the clock would have it: it moved to other speakers, or waited for more of the song to come.
    Moved,
}

enum Command {
    Play(bool),
    Wake,
    Rebuild,
    Stop,
}

/// What the decoding thread and Windows' audio callback share.
struct Line {
    waiting: VecDeque<f32>,
    eq: Equalizer,
    volume: f32,
    /// Where `waiting` began, and how many samples have gone to the speakers since.
    base: Duration,
    played: u64,
    /// How fast the song goes by: each sample heard is this much song.
    speed: f32,
    /// Asked for but not done yet. Kept with the samples it clears, so nothing from before it can be added after.
    seek: Option<Duration>,
    crossfeed: Crossfeed,
    leveler: Leveler,
    skip_silence: bool,
    gaps: Gaps,
    /// A ring of what was last heard, and how many frames ever were.
    recent: Vec<f32>,
    heard: usize,
}

struct Shared {
    line: Mutex<Line>,
    rate: u32,
    channels: usize,
    playing: AtomicBool,
    /// The chosen speakers by name (None: whatever Windows uses), and whether they are missing so another is playing.
    device: Mutex<Option<String>>,
    elsewhere: AtomicBool,
}

impl Shared {
    fn line(&self) -> MutexGuard<'_, Line> {
        self.line.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn position(&self) -> Duration {
        self.at(&self.line())
    }

    fn at(&self, l: &Line) -> Duration {
        l.base + Duration::from_secs_f64(l.played as f64 / (self.rate as f64 * self.channels as f64) * l.speed as f64)
    }

    /// Drops what is decoded and carries on from `to`.
    fn jump(&self, l: &mut Line, to: Duration) {
        l.waiting.clear();
        l.gaps = Gaps::default();
        (l.base, l.played, l.seek) = (to, 0, Some(to)); // the seek bar is right at once; the sound follows
    }

    /// Called by Windows on its own thread, a few milliseconds of sound at a time.
    fn fill(&self, out: &mut [f32]) {
        out.fill(0.);
        if !self.playing.load(Relaxed) {
            return;
        }
        let mut l = self.line();
        let n = l.waiting.len().min(out.len()) / self.channels * self.channels;
        for (o, s) in out.iter_mut().zip(l.waiting.drain(..n)) {
            *o = s;
        }
        l.eq.process(&mut out[..n]);
        l.crossfeed.process(&mut out[..n]);
        l.leveler.process(&mut out[..n]);
        for frame in out[..n].chunks_exact(self.channels) {
            let at = l.heard % RECENT;
            l.recent[at] = frame.iter().sum::<f32>() / self.channels as f32;
            l.heard = l.heard.wrapping_add(1);
        }
        let volume = l.volume;
        out[..n].iter_mut().for_each(|s| *s *= volume);
        let skipped = l.gaps.pass(n);
        l.played += n as u64 + skipped;
    }
}

pub struct Output {
    shared: Arc<Shared>,
    commands: mpsc::Sender<Command>,
    duration: Duration,
}

impl Output {
    /// Opens the speakers for this song, playing from where the decoder stands (`from`). Events come on the audio thread.
    pub fn start(decoder: Decoder, from: Duration, eq: &EqSettings, sound: Sound, volume: f32, speed: f32, device: Option<String>, on_event: impl Fn(OutputEvent) + Send + 'static) -> Result<Self, cpal::Error> {
        let mut equalizer = Equalizer::new(decoder.sample_rate(), decoder.channels());
        equalizer.configure(eq);
        let mut crossfeed = Crossfeed::new(decoder.sample_rate(), decoder.channels());
        crossfeed.set(sound.crossfeed);
        let mut leveler = Leveler::new(decoder.sample_rate(), decoder.channels());
        leveler.on = sound.even_volume;
        let shared = Arc::new(Shared {
            rate: decoder.sample_rate(),
            channels: decoder.channels(),
            playing: AtomicBool::new(true),
            device: Mutex::new(device),
            elsewhere: AtomicBool::new(false),
            line: Mutex::new(Line { waiting: VecDeque::new(), eq: equalizer, crossfeed, leveler, skip_silence: sound.skip_silence, gaps: Gaps::default(), recent: vec![0.; RECENT], heard: 0, volume, base: from, played: 0, speed, seek: None }),
        });
        let duration = decoder.duration();
        let (commands, inbox) = mpsc::channel();
        let (opened, result) = mpsc::channel();
        let (s, c) = (shared.clone(), commands.clone());
        thread::Builder::new().name("mero-audio".into()).spawn(move || run(decoder, s, c, inbox, opened, on_event)).expect("a thread");
        result.recv().unwrap_or_else(|_| Err(cpal::ErrorKind::DeviceNotAvailable.into()))?;
        Ok(Self { shared, commands, duration })
    }

    pub fn duration(&self) -> Duration {
        self.duration
    }

    pub fn position(&self) -> Duration {
        self.shared.position()
    }

    pub fn set_playing(&self, on: bool) {
        self.shared.playing.store(on, Relaxed); // silent from the next few milliseconds, whatever the thread is doing
        let _ = self.commands.send(Command::Play(on));
    }

    pub fn seek(&self, to: Duration) {
        self.shared.jump(&mut self.shared.line(), to);
        let _ = self.commands.send(Command::Wake);
    }

    pub fn set_speed(&self, speed: f32) {
        let mut l = self.shared.line();
        // what is waiting was made at the old speed, so it is made again from here
        let at = self.shared.at(&l);
        self.shared.jump(&mut l, at);
        l.speed = speed;
        drop(l);
        let _ = self.commands.send(Command::Wake);
    }

    pub fn set_device(&self, device: Option<String>) {
        *self.shared.device.lock().unwrap_or_else(|e| e.into_inner()) = device;
        let _ = self.commands.send(Command::Rebuild);
    }

    /// The chosen speakers are not there, so the default ones are playing.
    pub fn elsewhere(&self) -> bool {
        self.shared.elsewhere.load(Relaxed)
    }

    pub fn set_volume(&self, volume: f32) {
        self.shared.line().volume = volume.clamp(0., 1.);
    }

    pub fn set_eq(&self, eq: &EqSettings) {
        self.shared.line().eq.configure(eq);
    }

    pub fn set_sound(&self, sound: Sound) {
        let mut l = self.shared.line();
        l.crossfeed.set(sound.crossfeed);
        l.leveler.on = sound.even_volume;
        l.skip_silence = sound.skip_silence;
    }

    /// The latest samples heard, oldest first, and their rate.
    pub fn recent(&self) -> (Vec<f32>, u32) {
        let l = self.shared.line();
        let at = l.heard % RECENT;
        ([&l.recent[at..], &l.recent[..at]].concat(), self.shared.rate)
    }
}

impl Drop for Output {
    fn drop(&mut self) {
        self.shared.playing.store(false, Relaxed);
        let _ = self.commands.send(Command::Stop);
    }
}

fn name_of(device: &cpal::Device) -> Option<String> {
    device.description().ok().map(|d| d.name().to_owned())
}

/// The speakers Mero is playing through, or would: the chosen ones if they are there, else the default.
pub fn current(chosen: Option<&str>) -> Option<String> {
    let host = cpal::default_host();
    let found = chosen.and_then(|w| host.output_devices().ok()?.find_map(|d| name_of(&d).filter(|n| n == w)));
    found.or_else(|| host.default_output_device().as_ref().and_then(name_of))
}

/// The names of everything that can be played through.
pub fn devices() -> Vec<String> {
    cpal::default_host().output_devices().map(|all| all.filter_map(|d| name_of(&d)).collect()).unwrap_or_default()
}

/// Which speakers to try first: the chosen ones, then Windows' default, then anything else that can play.
fn preference(name: &Option<String>, chosen: &Option<String>, default: &Option<String>) -> u8 {
    match name {
        Some(_) if name == chosen => 0,
        Some(_) if name == default => 1,
        _ => 2,
    }
}

fn open(shared: &Arc<Shared>, commands: &mpsc::Sender<Command>) -> Result<cpal::Stream, cpal::Error> {
    let host = cpal::default_host();
    let wanted = shared.device.lock().unwrap_or_else(|e| e.into_inner()).clone();
    let default = host.default_output_device();
    let default_name = default.as_ref().and_then(name_of);
    let mut all: Vec<cpal::Device> = host.output_devices().map(|d| d.collect()).unwrap_or_default();
    if all.is_empty() {
        all.extend(default); // some drivers list nothing but still have a default
    }
    all.sort_by_key(|d| preference(&name_of(d), &wanted, &default_name));
    // A device that will not open (a driver mid-switch, a format it refuses) is skipped, not the end of the music.
    let mut last = Err(cpal::ErrorKind::DeviceNotAvailable.into());
    for device in all {
        match start_on(&device, shared, commands) {
            Ok(stream) => {
                shared.elsewhere.store(wanted.is_some() && name_of(&device) != wanted, Relaxed);
                return Ok(stream);
            }
            Err(e) => last = Err(e),
        }
    }
    last
}

fn start_on(device: &cpal::Device, shared: &Arc<Shared>, commands: &mpsc::Sender<Command>) -> Result<cpal::Stream, cpal::Error> {
    // The song's own rate and channels: Windows converts to whatever the speakers run at.
    let config = cpal::StreamConfig { channels: shared.channels as u16, sample_rate: shared.rate, buffer_size: cpal::BufferSize::Default };
    let (s, c) = (shared.clone(), commands.clone());
    let stream = device.build_output_stream(
        config,
        move |out: &mut [f32], _| s.fill(out),
        move |e| {
            // Unplugged, or Windows moved to other speakers: a stream cannot follow, so it is opened again on the new ones.
            if !matches!(e.kind(), cpal::ErrorKind::RealtimeDenied | cpal::ErrorKind::DeviceChanged | cpal::ErrorKind::Xrun) {
                let _ = c.send(Command::Rebuild);
            }
        },
        None,
    )?;
    stream.play()?;
    Ok(stream)
}

fn run(mut decoder: Decoder, shared: Arc<Shared>, commands: mpsc::Sender<Command>, inbox: mpsc::Receiver<Command>, opened: mpsc::Sender<Result<(), cpal::Error>>, on_event: impl Fn(OutputEvent)) {
    const GIVE_UP_AFTER: Duration = Duration::from_secs(5);
    /// Half a second of sound takes a few milliseconds to decode, so more than this was waiting for a download.
    const STALLED: Duration = Duration::from_millis(300);
    let mut stream = match open(&shared, &commands) {
        Ok(s) => {
            let _ = opened.send(Ok(()));
            Some(s)
        }
        Err(e) => return drop(opened.send(Err(e))),
    };
    let enough = shared.rate as usize * shared.channels / 2; // half a second in hand
    let (mut at_end, mut lost_at) = (false, None::<Instant>);
    let mut stretch = Stretch::new(shared.rate, shared.channels);
    stretch.set_speed(shared.line().speed);
    let mut made = Vec::new();
    let mut silence = Silence::new(shared.rate, shared.channels);
    let mut kept = Vec::new();
    loop {
        if stream.is_none() {
            match open(&shared, &commands) {
                Ok(s) => {
                    if !shared.playing.load(Relaxed) {
                        let _ = s.pause();
                    }
                    (stream, lost_at) = (Some(s), None);
                    on_event(OutputEvent::Moved);
                }
                Err(_) if lost_at.get_or_insert_with(Instant::now).elapsed() > GIVE_UP_AFTER => {
                    shared.playing.store(false, Relaxed);
                    return on_event(OutputEvent::Lost);
                }
                Err(_) => {}
            }
        }
        match inbox.recv_timeout(Duration::from_millis(if at_end || stream.is_none() { 100 } else { 20 })) {
            Ok(Command::Stop) | Err(mpsc::RecvTimeoutError::Disconnected) => return,
            Ok(Command::Rebuild) => stream = None,
            Ok(Command::Play(on)) => {
                // a paused stream is stopped too, so a quiet Mero costs nothing
                if let Some(s) = &stream
                    && (if on { s.play() } else { s.pause() }).is_err()
                {
                    stream = None;
                }
            }
            Ok(Command::Wake) | Err(mpsc::RecvTimeoutError::Timeout) => {}
        }
        let (seek, speed) = {
            let mut l = shared.line();
            (l.seek.take(), l.speed)
        };
        let asked = Instant::now();
        if let Some(to) = seek {
            stretch.set_speed(speed);
            silence.reset();
            at_end = decoder.seek(to).is_err();
        }
        while !at_end && shared.line().waiting.len() < enough {
            match decoder.next_chunk() {
                Some(chunk) => {
                    made.clear();
                    stretch.process(chunk, &mut made);
                    let skip = shared.line().skip_silence;
                    kept.clear();
                    let cut = if skip {
                        silence.process(&made, &mut kept)
                    } else {
                        silence.flush(&mut kept); // whatever was being held when it was switched off
                        kept.extend_from_slice(&made);
                        0
                    };
                    let mut l = shared.line();
                    if l.seek.is_some() {
                        break; // the person moved on while this was being decoded
                    }
                    l.gaps.push(kept.len(), cut);
                    l.waiting.extend(kept.iter());
                }
                None => {
                    at_end = true;
                    kept.clear();
                    silence.flush(&mut kept);
                    let mut l = shared.line();
                    l.gaps.push(kept.len(), 0);
                    l.waiting.extend(kept.iter());
                }
            }
        }
        if asked.elapsed() > STALLED {
            on_event(OutputEvent::Moved);
        }
        let finished = at_end && shared.playing.load(Relaxed) && {
            let l = shared.line();
            l.waiting.is_empty() && l.seek.is_none()
        };
        if finished {
            return on_event(OutputEvent::Ended);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::preference;

    #[test]
    fn the_chosen_speakers_come_first_then_the_default_then_the_rest() {
        let (chosen, default) = (Some("Buds".to_owned()), Some("Speakers".to_owned()));
        let rank = |n: &str| preference(&Some(n.to_owned()), &chosen, &default);
        assert_eq!((rank("Buds"), rank("Speakers"), rank("HDMI")), (0, 1, 2));
        // nothing chosen: the default leads, and a device with no name is just another to try
        assert_eq!((preference(&default, &None, &default), preference(&None, &None, &None)), (1, 2));
    }
}
