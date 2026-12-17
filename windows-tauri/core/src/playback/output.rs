//! One song on its way to the speakers: decoded on a thread of its own, equalized and scaled as Windows asks for it.

use std::{
    collections::VecDeque,
    sync::{Arc, Mutex, MutexGuard, atomic::{AtomicBool, Ordering::Relaxed}, mpsc},
    thread,
    time::{Duration, Instant},
};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};

use super::{decode::Decoder, equalizer::{EqSettings, Equalizer}};

#[derive(Debug, Clone, PartialEq)]
pub enum OutputEvent {
    /// The song played to its end by itself.
    Ended,
    /// There is nothing to play through, or it stopped working and did not come back.
    Lost,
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
    /// Asked for but not done yet. Kept with the samples it clears, so nothing from before it can be added after.
    seek: Option<Duration>,
}

struct Shared {
    line: Mutex<Line>,
    rate: u32,
    channels: usize,
    playing: AtomicBool,
}

impl Shared {
    fn line(&self) -> MutexGuard<'_, Line> {
        self.line.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn position(&self) -> Duration {
        let l = self.line();
        l.base + Duration::from_secs_f64(l.played as f64 / (self.rate as f64 * self.channels as f64))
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
        let volume = l.volume;
        out[..n].iter_mut().for_each(|s| *s *= volume);
        l.played += n as u64;
    }
}

pub struct Output {
    shared: Arc<Shared>,
    commands: mpsc::Sender<Command>,
    duration: Duration,
}

impl Output {
    /// Opens the default speakers for this song, playing from where the decoder stands (`from`). Events come on the audio thread.
    pub fn start(decoder: Decoder, from: Duration, eq: &EqSettings, volume: f32, on_event: impl Fn(OutputEvent) + Send + 'static) -> Result<Self, cpal::Error> {
        let mut equalizer = Equalizer::new(decoder.sample_rate(), decoder.channels());
        equalizer.configure(eq);
        let shared = Arc::new(Shared {
            rate: decoder.sample_rate(),
            channels: decoder.channels(),
            playing: AtomicBool::new(true),
            line: Mutex::new(Line { waiting: VecDeque::new(), eq: equalizer, volume, base: from, played: 0, seek: None }),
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
        let mut l = self.shared.line();
        l.waiting.clear();
        (l.base, l.played, l.seek) = (to, 0, Some(to)); // the seek bar is right at once; the sound follows
        drop(l);
        let _ = self.commands.send(Command::Wake);
    }

    pub fn set_volume(&self, volume: f32) {
        self.shared.line().volume = volume.clamp(0., 1.);
    }

    pub fn set_eq(&self, eq: &EqSettings) {
        self.shared.line().eq.configure(eq);
    }
}

impl Drop for Output {
    fn drop(&mut self) {
        self.shared.playing.store(false, Relaxed);
        let _ = self.commands.send(Command::Stop);
    }
}

fn open(shared: &Arc<Shared>, commands: &mpsc::Sender<Command>) -> Result<cpal::Stream, cpal::Error> {
    let device = cpal::default_host().default_output_device().ok_or(cpal::ErrorKind::DeviceNotAvailable)?;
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
    let mut stream = match open(&shared, &commands) {
        Ok(s) => {
            let _ = opened.send(Ok(()));
            Some(s)
        }
        Err(e) => return drop(opened.send(Err(e))),
    };
    let enough = shared.rate as usize * shared.channels / 2; // half a second in hand
    let (mut at_end, mut lost_at) = (false, None::<Instant>);
    loop {
        if stream.is_none() {
            match open(&shared, &commands) {
                Ok(s) => (stream, lost_at) = (Some(s), None),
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
        let seek = shared.line().seek.take();
        if let Some(to) = seek {
            at_end = decoder.seek(to).is_err();
        }
        while !at_end && shared.line().waiting.len() < enough {
            match decoder.next_chunk() {
                Some(chunk) => {
                    let mut l = shared.line();
                    if l.seek.is_some() {
                        break; // the person moved on while this was being decoded
                    }
                    l.waiting.extend(chunk);
                }
                None => at_end = true,
            }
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
