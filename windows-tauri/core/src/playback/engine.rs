//! Plays the queue: fetches a song whole into the cache, decodes it, and sends it to the speakers. A song that cannot be fetched is a
//! visible failure with a Retry (spec §9), never a silent hang.

use std::{
    sync::{Arc, Mutex, MutexGuard},
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use serde::Serialize;
use tokio::{runtime::Handle, task::{JoinHandle, spawn_blocking}};

use super::{decode::{DecodeError, Decoder}, equalizer::EqSettings, output::{Output, OutputEvent}, queue::{Queue, Repeat, Step}};
use crate::music::{audio_cache::AudioCache, fetch::{AudioSource, FetchError}, models::Song};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Status {
    Idle,
    Loading,
    Playing,
    Paused,
    Failed,
}

/// Everything a window needs to draw the player. The position is where the song was at `at_ms` (the clock on the wall); the window
/// works out the rest, so nothing has to be sent while a song just plays.
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PlayerState {
    pub status: Status,
    pub song: Option<Song>,
    pub position_ms: u64,
    pub at_ms: u64,
    pub duration_ms: u64,
    /// Why the song failed, in words for the person.
    pub error: Option<String>,
    pub shuffle: bool,
    pub repeat: Repeat,
    pub volume: f32,
}

#[derive(Debug, Clone, Serialize)]
pub struct QueueState {
    pub songs: Vec<Song>,
    pub index: Option<usize>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Change {
    Player,
    Queue,
}

struct Inner {
    queue: Queue,
    status: Status,
    error: Option<String>,
    output: Option<Output>,
    eq: EqSettings,
    volume: f32,
    /// Counts the songs asked for: work for an older one sees it is out of date and stops.
    turn: u64,
    loading: Option<JoinHandle<()>>,
    /// A head start on the next song, and which.
    warming: Option<(String, JoinHandle<()>)>,
}

/// Cheap to clone: every clone is the same player.
pub struct Engine<S>(Arc<Shared<S>>);

struct Shared<S> {
    inner: Mutex<Inner>,
    cache: AudioCache<S>,
    runtime: Handle,
    on_change: Box<dyn Fn(Change) + Send + Sync>,
}

impl<S> Clone for Engine<S> {
    fn clone(&self) -> Self {
        Self(self.0.clone())
    }
}

impl<S: AudioSource + 'static> Engine<S> {
    /// `on_change` is called after every change, on whatever thread made it and never while the player is held.
    pub fn new(cache: AudioCache<S>, runtime: Handle, on_change: impl Fn(Change) + Send + Sync + 'static) -> Self {
        let inner = Inner { queue: Queue::default(), status: Status::Idle, error: None, output: None, eq: EqSettings::default(), volume: 1., turn: 0, loading: None, warming: None };
        Self(Arc::new(Shared { inner: Mutex::new(inner), cache, runtime, on_change: Box::new(on_change) }))
    }

    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.0.inner.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn tell(&self, changes: &[Change]) {
        changes.iter().for_each(|c| (self.0.on_change)(*c));
    }

    pub fn state(&self) -> PlayerState {
        let i = self.lock();
        let ms = |d: Duration| d.as_millis() as u64;
        let song = i.queue.current().cloned();
        PlayerState {
            status: i.status,
            position_ms: i.output.as_ref().map_or(0, |o| ms(o.position())),
            at_ms: ms(SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default()),
            // what the file says, or until it is open what the list said
            duration_ms: i.output.as_ref().map(|o| ms(o.duration())).filter(|d| *d > 0).or(song.as_ref().map(|s| s.duration_sec as u64 * 1000)).unwrap_or(0),
            song,
            error: i.error.clone(),
            shuffle: i.queue.shuffle(),
            repeat: i.queue.repeat,
            volume: i.volume,
        }
    }

    pub fn queue(&self) -> QueueState {
        let i = self.lock();
        QueueState { songs: i.queue.items().to_vec(), index: i.queue.index() }
    }

    /// True when the last song of the queue is playing and nothing will follow it: time to find more like it.
    pub fn is_running_out(&self) -> bool {
        let i = self.lock();
        i.status == Status::Playing && i.queue.repeat == Repeat::Off && i.queue.peek_next().is_none()
    }

    // --- what to play ---

    pub fn play(&self, songs: &[Song], start: usize) {
        self.lock().queue.start(songs, start);
        self.play_current();
    }

    pub fn jump_to(&self, item: usize) {
        if self.lock().queue.jump_to(item) {
            self.play_current();
        }
    }

    pub fn next(&self) {
        self.advance(false);
    }

    fn advance(&self, auto: bool) {
        let step = self.lock().queue.advance(auto);
        match step {
            Step::Moved | Step::Restart => self.play_current(),
            Step::End if auto => {
                let mut i = self.lock();
                (i.status, i.output) = (Status::Idle, None);
                drop(i);
                self.tell(&[Change::Player]);
            }
            Step::End => {} // Next on the last song: it plays on
        }
    }

    pub fn previous(&self) {
        let mut i = self.lock();
        let position = i.output.as_ref().map_or(0, |o| o.position().as_millis() as u64);
        let step = i.queue.previous(position);
        let playing = i.output.is_some();
        drop(i);
        if step == Step::Restart && playing { self.seek(Duration::ZERO) } else { self.play_current() }
    }

    pub fn play_next(&self, song: Song) {
        self.lock().queue.play_next(song);
        self.queue_grew();
    }

    pub fn add(&self, songs: Vec<Song>) {
        self.lock().queue.add(songs);
        self.queue_grew();
    }

    fn queue_grew(&self) {
        self.tell(&[Change::Queue, Change::Player]);
        self.warm_next();
    }

    pub fn remove(&self, item: usize) {
        let mut i = self.lock();
        let was_current = i.queue.remove(item);
        let empty = i.queue.current().is_none();
        drop(i);
        if was_current {
            self.play_current(); // also what stops the music when that was the last one
        } else {
            self.tell(&[Change::Queue]);
        }
        if !empty {
            self.warm_next();
        }
    }

    pub fn move_item(&self, from: usize, to: usize) {
        self.lock().queue.move_item(from, to);
        self.tell(&[Change::Queue]);
        self.warm_next();
    }

    pub fn set_shuffle(&self, on: bool) {
        self.lock().queue.set_shuffle(on);
        self.tell(&[Change::Queue, Change::Player]);
        self.warm_next();
    }

    pub fn set_repeat(&self, repeat: Repeat) {
        self.lock().queue.repeat = repeat;
        self.tell(&[Change::Player]);
    }

    /// Plays whatever is current from its beginning; also "Retry" after a failure. With an empty queue it stops.
    pub fn play_current(&self) {
        let mut i = self.lock();
        i.turn += 1;
        (i.output, i.error) = (None, None);
        if let Some(old) = i.loading.take() {
            old.abort(); // stops its fetch too
        }
        let Some(song) = i.queue.current().cloned() else {
            i.status = Status::Idle;
            drop(i);
            return self.tell(&[Change::Queue, Change::Player]);
        };
        // Songs are fetched one at a time: a head start on some other song must not hold up the one just asked for.
        if let Some((_, other)) = i.warming.take_if(|(id, _)| *id != song.id) {
            other.abort();
        }
        i.status = Status::Loading;
        let (this, turn) = (self.clone(), i.turn);
        i.loading = Some(self.0.runtime.spawn(async move { this.load(song, turn).await }));
        drop(i);
        self.tell(&[Change::Queue, Change::Player]);
    }

    async fn load(&self, song: Song, turn: u64) {
        let opened = match self.0.cache.get(&song.id).await {
            Ok(path) => spawn_blocking(move || Decoder::open(&path)).await.expect("decoding does not panic").map_err(|e| match e {
                DecodeError::Missing => "That file isn't on this computer any more.".to_owned(),
                DecodeError::Unsupported(_) => "This song couldn't be played.".to_owned(),
            }),
            Err(FetchError::Network) => Err("Couldn't download this song. Check your connection.".to_owned()),
            Err(FetchError::BadId) => Err("This song couldn't be played.".to_owned()),
            Err(FetchError::Extraction(_) | FetchError::Unavailable(_)) => Err("Couldn't get this song from YouTube.".to_owned()),
        };
        let this = self.clone();
        // opening the speakers waits on Windows, so not on a thread others share
        spawn_blocking(move || this.begin(opened, turn)).await.expect("opening the speakers does not panic");
    }

    fn begin(&self, opened: Result<Decoder, String>, turn: u64) {
        let mut i = self.lock();
        if i.turn != turn {
            return; // another song was asked for meanwhile
        }
        let this = self.clone();
        let started = opened.and_then(|d| Output::start(d, Duration::ZERO, &i.eq, i.volume, move |e| this.finished(e, turn)).map_err(|_| "There is nothing to play through. Connect headphones or speakers.".to_owned()));
        match started {
            Ok(o) => (i.status, i.output) = (Status::Playing, Some(o)),
            Err(e) => (i.status, i.error) = (Status::Failed, Some(e)),
        }
        drop(i);
        self.tell(&[Change::Player]);
        self.warm_next();
    }

    /// Called on the song's own audio thread when it ends.
    fn finished(&self, event: OutputEvent, turn: u64) {
        let mut i = self.lock();
        if i.turn != turn {
            return;
        }
        match event {
            OutputEvent::Ended => {
                drop(i);
                self.advance(true);
            }
            OutputEvent::Lost => {
                (i.status, i.output, i.error) = (Status::Failed, None, Some("The speakers went away. Connect some and try again.".into()));
                drop(i);
                self.tell(&[Change::Player]);
            }
        }
    }

    /// Fetches the next song while this one plays, so it starts at once. Best effort: a failure shows when it is its turn.
    fn warm_next(&self) {
        let mut i = self.lock();
        if i.status != Status::Playing {
            return;
        }
        let Some(next) = i.queue.peek_next().map(|s| s.id.clone()) else { return };
        if i.warming.as_ref().is_some_and(|(id, job)| *id == next && !job.is_finished()) || self.0.cache.find(&next).is_some() {
            return;
        }
        if let Some((_, other)) = i.warming.take() {
            other.abort();
        }
        let (this, id) = (self.clone(), next.clone());
        let job = self.0.runtime.spawn(async move { drop(this.0.cache.get(&id).await) });
        i.warming = Some((next, job));
    }

    // --- how to play it ---

    pub fn toggle(&self) {
        let mut i = self.lock();
        let on = match i.status {
            Status::Playing => false,
            Status::Paused => true,
            Status::Loading => return,
            Status::Idle | Status::Failed => {
                drop(i);
                return self.play_current();
            }
        };
        if let Some(o) = &i.output {
            o.set_playing(on);
        }
        i.status = if on { Status::Playing } else { Status::Paused };
        drop(i);
        self.tell(&[Change::Player]);
    }

    pub fn pause(&self) {
        if self.lock().status == Status::Playing {
            self.toggle();
        }
    }

    pub fn resume(&self) {
        if self.lock().status == Status::Paused {
            self.toggle();
        }
    }

    pub fn seek(&self, to: Duration) {
        if let Some(o) = &self.lock().output {
            // not quite to the end, where it would be over before it is heard
            o.seek(to.min(o.duration().saturating_sub(Duration::from_millis(200))));
        }
        self.tell(&[Change::Player]);
    }

    pub fn set_volume(&self, volume: f32) {
        let mut i = self.lock();
        i.volume = volume.clamp(0., 1.);
        if let Some(o) = &i.output {
            o.set_volume(i.volume);
        }
        drop(i);
        self.tell(&[Change::Player]);
    }

    pub fn set_eq(&self, eq: EqSettings) {
        let mut i = self.lock();
        i.eq = eq;
        if let Some(o) = &i.output {
            o.set_eq(&eq);
        }
    }
}
