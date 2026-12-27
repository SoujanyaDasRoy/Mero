//! Plays the queue: fetches a song into the cache, decodes it (while the rest still comes), and sends it to the speakers. A song that cannot be fetched is a
//! visible failure with a Retry (spec §9), never a silent hang.

use std::{
    collections::HashMap,
    path::PathBuf,
    sync::{Arc, Mutex, MutexGuard},
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use serde::Serialize;
use tokio::{runtime::Handle, task::{JoinHandle, spawn_blocking}};

use super::{decode::{DecodeError, Decoder}, equalizer::EqSettings, growing::Progress, output::{Output, OutputEvent, Sound}, queue::{Queue, Repeat, Step}, recorder::{Origin, Recorder}, resume::Resume, sleep::SleepTimer, spectrum};
use crate::data::{library::Library, local_songs};
use crate::music::{audio_cache::AudioCache, fetch::{AudioSource, FetchError, Want}, models::Song, podcast::{Audio, Episodes, is_episode}};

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
    pub speed: f32,
    /// The chosen speakers are not there, so the default ones are playing.
    pub elsewhere: bool,
    /// The sleep timer: the wall-clock time it pauses at, or that it stops when this song ends.
    pub sleep_until_ms: Option<u64>,
    pub sleep_after_track: bool,
}

impl PlayerState {
    /// Where the song is at `now_ms` on the wall clock: it only moves while playing, at the chosen speed.
    pub fn position_at(&self, now_ms: i64) -> u64 {
        let gone = if self.status == Status::Playing { now_ms.saturating_sub(self.at_ms as i64).max(0) } else { 0 };
        self.position_ms + (gone as f64 * self.speed as f64) as u64
    }
}

#[derive(Debug, Clone, Serialize)]
pub struct QueueState {
    pub songs: Vec<Song>,
    pub index: Option<usize>,
    /// The songs Mero added (autoplay or a mix), which can be marked "not interested".
    pub suggested: Vec<String>,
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
    sound: Sound,
    volume: f32,
    speed: f32,
    device: Option<String>,
    recorder: Recorder,
    /// How each song came to be in the queue, when it was not simply chosen.
    origins: HashMap<String, Origin>,
    /// A song brought back from last time and where it was, until play is pressed.
    resume: Option<(String, Duration)>,
    /// Asked to pause while the song was still loading: it starts paused.
    hold: bool,
    /// The speakers went away mid-song: it waits, at its place, for some to come back.
    lost_output: bool,
    /// Counts the songs asked for: work for an older one sees it is out of date and stops.
    turn: u64,
    /// Fetching the current song: it lasts until the song is whole, though it plays before that.
    loading: Option<JoinHandle<()>>,
    /// How the rest of the current song is coming along, when it started playing before it was whole.
    arriving: Option<Arc<Progress>>,
    /// A head start on the next song, and which.
    warming: Option<(String, JoinHandle<()>)>,
    sleep: SleepTimer,
    /// Watches the clock while the sleep timer counts down.
    watching: Option<JoinHandle<()>>,
}

fn wall_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as u64
}

/// A song ready to play, and how the rest of it is coming along if it is not all here.
type Opened = (Decoder, Option<Arc<Progress>>);

const STOPPED: &str = "The song stopped downloading. Check your connection.";

/// Cheap to clone: every clone is the same player.
pub struct Engine<S>(Arc<Shared<S>>);

impl Inner {
    /// The song in the speakers is over, or over with: write down how much of it was heard, and stop it.
    fn close_song(&mut self) {
        if let Some(o) = self.output.take() {
            self.recorder.ended(o.position().as_millis() as i64, o.duration().as_millis() as i64);
        }
    }

    fn position(&self) -> Duration {
        match (&self.output, &self.resume, self.queue.current()) {
            (Some(o), ..) => o.position(),
            (None, Some((id, at)), Some(song)) if *id == song.id => *at,
            _ => Duration::ZERO,
        }
    }

    fn came_by(&mut self, songs: &[Song], origin: Origin) {
        for s in songs {
            if origin == Origin::Chosen { self.origins.remove(&s.id) } else { self.origins.insert(s.id.clone(), origin) };
        }
    }
}

struct Shared<S> {
    inner: Mutex<Inner>,
    library: Arc<Library>,
    cache: AudioCache<S>,
    episodes: Episodes,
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
    pub fn new(cache: AudioCache<S>, library: Arc<Library>, runtime: Handle, on_change: impl Fn(Change) + Send + Sync + 'static) -> Self {
        let inner = Inner { queue: Queue::default(), status: Status::Idle, error: None, output: None, eq: EqSettings::default(), sound: Sound::default(), volume: 1., speed: 1., device: None, recorder: Recorder::new(library.clone()), origins: HashMap::new(), resume: None, hold: false, lost_output: false, turn: 0, loading: None, arriving: None, warming: None, sleep: SleepTimer::default(), watching: None };
        let episodes = Episodes::new(cache.beside("episodes"));
        Self(Arc::new(Shared { inner: Mutex::new(inner), library, cache, episodes, runtime, on_change: Box::new(on_change) }))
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
            position_ms: ms(i.position()),
            at_ms: wall_ms(),
            // what the file says, or until it is open what the list said
            duration_ms: i.output.as_ref().map(|o| ms(o.duration())).filter(|d| *d > 0).or(song.as_ref().map(|s| s.duration_sec as u64 * 1000)).unwrap_or(0),
            song,
            error: i.error.clone(),
            shuffle: i.queue.shuffle(),
            repeat: i.queue.repeat,
            volume: i.volume,
            speed: i.speed,
            elsewhere: i.output.as_ref().is_some_and(Output::elsewhere),
            sleep_until_ms: i.sleep.until_ms(),
            sleep_after_track: i.sleep.after_track(),
        }
    }

    pub fn queue(&self) -> QueueState {
        let i = self.lock();
        let suggested = i.origins.iter().filter(|(_, o)| matches!(o, Origin::AutoQueue | Origin::Mix)).map(|(id, _)| id.clone()).collect();
        QueueState { songs: i.queue.items().to_vec(), index: i.queue.index(), suggested }
    }

    /// True when the last song of the queue is playing and nothing will follow it: time to find more like it.
    pub fn is_running_out(&self) -> bool {
        let i = self.lock();
        i.status == Status::Playing && i.queue.repeat == Repeat::Off && i.queue.peek_next().is_none()
    }

    // --- what to play ---

    pub fn play(&self, songs: &[Song], start: usize, origin: Origin) {
        let mut i = self.lock();
        i.queue.start(songs, start);
        i.came_by(songs, origin);
        drop(i);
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
                i.close_song();
                i.status = Status::Idle;
                drop(i);
                self.tell(&[Change::Player]);
            }
            Step::End => {} // Next on the last song: it plays on
        }
    }

    pub fn previous(&self) {
        let mut i = self.lock();
        let position = i.position().as_millis() as u64;
        let step = i.queue.previous(position);
        let playing = i.output.is_some();
        drop(i);
        if step == Step::Restart && playing { self.seek(Duration::ZERO) } else { self.play_current() }
    }

    pub fn play_next(&self, song: Song) {
        let mut i = self.lock();
        i.came_by(std::slice::from_ref(&song), Origin::Chosen);
        i.queue.play_next(song);
        drop(i);
        self.queue_grew();
    }

    pub fn add(&self, songs: Vec<Song>, origin: Origin) {
        let mut i = self.lock();
        i.came_by(&songs, origin);
        i.queue.add(songs);
        drop(i);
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

    /// Drops what is still to come.
    pub fn clear_upcoming(&self) {
        self.lock().queue.clear_upcoming();
        self.tell(&[Change::Queue]);
    }

    pub fn set_repeat(&self, repeat: Repeat) {
        self.lock().queue.repeat = repeat;
        self.tell(&[Change::Player]);
    }

    /// Plays whatever is current from its beginning; also "Retry" after a failure. With an empty queue it stops.
    pub fn play_current(&self) {
        let mut i = self.lock();
        i.turn += 1;
        i.close_song();
        (i.error, i.arriving, i.hold) = (None, None, false);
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

    /// Where the song's file is, fetching it if need be.
    async fn file(&self, id: &str) -> Result<PathBuf, FetchError> {
        if local_songs::is_local(id) {
            return Ok(self.0.library.source_path(id).ok().flatten().unwrap_or_default().into()); // gone or unknown: opening it will say so
        }
        self.0.cache.get(id).await
    }

    /// An episode, which plays while it downloads.
    async fn episode(&self, id: &str) -> Result<Opened, String> {
        let url = self.0.library.episode_url(id).ok_or("This episode's address is not known. Open the show again.")?;
        let audio = match self.0.cache.find(id) {
            Some(kept) => Audio::Whole(kept),
            None => self.0.episodes.open(id, &url).await?,
        };
        spawn_blocking(move || match audio {
            Audio::Whole(path) => Decoder::open(&path).map(|d| (d, None)),
            Audio::Growing { part, path, progress } => Decoder::open_growing(&part, &path, progress.clone(), path.extension().and_then(|e| e.to_str())).map(|d| (d, Some(progress))),
        })
        .await
        .expect("decoding does not panic")
        .map_err(|_| "This episode couldn't be played.".to_owned())
    }

    async fn load(&self, song: Song, turn: u64) {
        if is_episode(&song.id) {
            return self.start(self.episode(&song.id).await, turn).await;
        }
        let mut whole = std::pin::pin!(self.file(&song.id));
        // Whichever is first: the whole song, or enough of a long one. The fetch goes on either way, for as long as this does.
        let file = tokio::select! {
            biased;
            file = &mut whole => file,
            Some(early) = self.early(&song.id) => {
                let _ = tokio::join!(self.start(Ok(early), turn), whole); // if the rest fails to come, `finished` sees it
                return;
            }
        };
        self.start(self.opened(file).await, turn).await;
    }

    async fn start(&self, opened: Result<Opened, String>, turn: u64) {
        let this = self.clone();
        // opening the speakers waits on Windows, so not on a thread others share
        spawn_blocking(move || this.begin(opened, turn)).await.expect("opening the speakers does not panic");
    }

    /// The song before it is whole, or None if its kind of file cannot be read that way.
    async fn early(&self, id: &str) -> Option<Opened> {
        let (part, progress) = self.0.cache.arriving(id).await;
        let path = self.0.cache.will_be(id);
        spawn_blocking(move || Decoder::open_growing(&part, &path, progress.clone(), Some("m4a")).map(|d| (d, Some(progress)))).await.expect("decoding does not panic").ok()
    }

    async fn opened(&self, file: Result<PathBuf, FetchError>) -> Result<Opened, String> {
        match file {
            Ok(path) => spawn_blocking(move || Decoder::open(&path)).await.expect("decoding does not panic").map(|d| (d, None)).map_err(|e| match e {
                DecodeError::Missing => "That file isn't on this computer any more.".to_owned(),
                DecodeError::Unsupported(_) => "This song couldn't be played.".to_owned(),
            }),
            Err(FetchError::Network) => Err("Couldn't download this song. Check your connection.".to_owned()),
            Err(FetchError::BadId) => Err("This song couldn't be played.".to_owned()),
            Err(FetchError::Extraction(_) | FetchError::Unavailable(_)) => Err("Couldn't get this song from YouTube.".to_owned()),
        }
    }

    fn begin(&self, opened: Result<Opened, String>, turn: u64) {
        let from = {
            let i = self.lock();
            if i.turn != turn {
                return; // another song was asked for meanwhile
            }
            i.position() // nothing is playing, so this is where it was left, or the beginning
        };
        // with the player let go: a place that has not come yet is waited for
        let opened = opened.and_then(|(mut d, arriving)| {
            let near_the_end = d.duration() > Duration::ZERO && from + Duration::from_secs(2) > d.duration();
            let from = if near_the_end || from.is_zero() || d.seek(from).is_err() { Duration::ZERO } else { from };
            if arriving.as_ref().is_some_and(|p| p.has_failed()) { Err(STOPPED.to_owned()) } else { Ok((d, arriving, from)) }
        });
        let mut i = self.lock();
        if i.turn != turn {
            return;
        }
        i.lost_output = false;
        let this = self.clone();
        let Some(song) = i.queue.current().cloned() else { return };
        if opened.is_ok() {
            i.resume = None; // else it is still where Retry should start
        }
        let mut coming = None;
        let started = opened.map(|(d, arriving, from)| {
            coming = arriving;
            (d, from)
        }).and_then(|(d, from)| Output::start(d, from, &i.eq, i.sound, i.volume, i.speed, i.device.clone(), move |e| this.finished(e, turn)).map_err(|_| "There is nothing to play through. Connect headphones or speakers.".to_owned()));
        match started {
            Ok(o) => {
                let origin = i.origins.get(&song.id).copied().unwrap_or_default();
                i.recorder.playing(&song, o.position().as_millis() as i64, origin);
                i.status = if std::mem::take(&mut i.hold) {
                    o.set_playing(false);
                    i.recorder.paused(o.position().as_millis() as i64);
                    Status::Paused
                } else {
                    Status::Playing
                };
                (i.output, i.arriving) = (Some(o), coming);
            }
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
            OutputEvent::Moved => {
                drop(i);
                self.tell(&[Change::Player]);
            }
            OutputEvent::Ended if i.arriving.as_ref().is_some_and(|p| p.has_failed()) => {
                // not its end, only the end of what came: keep the place, for Retry
                let (at, current) = (i.position(), i.queue.current().map(|s| s.id.clone()));
                i.close_song();
                i.resume = current.map(|id| (id, at));
                (i.status, i.error) = (Status::Failed, Some(STOPPED.into()));
                drop(i);
                self.tell(&[Change::Player]);
            }
            OutputEvent::Ended if i.sleep.track_ended() => {
                // asleep: the next song waits, not playing, for Play
                i.close_song();
                i.queue.advance(true);
                i.status = Status::Idle;
                drop(i);
                self.tell(&[Change::Queue, Change::Player]);
            }
            OutputEvent::Ended => {
                drop(i);
                self.advance(true);
            }
            OutputEvent::Lost => {
                // keep the place, so playing again (by hand or by `recover_output`) carries on from it
                let (at, current) = (i.position(), i.queue.current().map(|s| s.id.clone()));
                i.close_song();
                i.resume = current.map(|id| (id, at));
                i.lost_output = true;
                (i.status, i.error) = (Status::Failed, Some("The speakers went away. Mero carries on when some are back, or pick others with Play on.".into()));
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
        let Some(next) = i.queue.peek_next().map(|s| s.id.clone()).filter(|id| !local_songs::is_local(id) && !is_episode(id)) else { return };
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

    /// Keeps a song for playing offline.
    pub async fn keep(&self, video_id: &str) -> Result<(), FetchError> {
        if is_episode(video_id) {
            let url = self.0.library.episode_url(video_id).ok_or(FetchError::BadId)?;
            let whole = self.0.episodes.whole(video_id, &url).await.map_err(FetchError::Extraction)?;
            return self.0.cache.adopt(video_id, &whole);
        }
        self.0.cache.keep(video_id).await
    }

    pub fn let_go(&self, video_id: &str) {
        self.0.cache.let_go(video_id);
    }

    pub fn has_download(&self, video_id: &str) -> bool {
        self.0.cache.is_kept(video_id)
    }

    /// Bytes on disk: (the cache, downloads).
    pub fn storage(&self) -> (u64, u64) {
        let (cache, kept) = self.0.cache.sizes();
        (cache + self.0.episodes.size(), kept)
    }

    pub fn clear_cache(&self) {
        let playing = self.lock().queue.current().map(|s| s.id.clone());
        self.0.cache.clear_streaming(playing.as_deref());
        self.0.episodes.clear(playing.as_deref());
    }

    /// Copies a downloaded song into a folder of the person's own.
    pub fn export(&self, video_id: &str, folder: &std::path::Path, name: &str) -> std::io::Result<std::path::PathBuf> {
        self.0.cache.export(video_id, folder, name)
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
        let at = i.position().as_millis() as i64;
        match i.queue.current().cloned() {
            Some(song) if on => i.recorder.playing(&song, at, Origin::Chosen), // the same row goes on
            _ => i.recorder.paused(at),
        }
        i.status = if on { Status::Playing } else { Status::Paused };
        drop(i);
        self.tell(&[Change::Player]);
    }

    /// Called now and then: if the music stopped for want of speakers and some are there again, carry on from the same place.
    pub fn recover_output(&self) {
        let waiting = {
            let i = self.lock();
            i.status == Status::Failed && i.lost_output
        };
        if waiting && super::output::current(None).is_some() {
            self.play_current();
        }
    }

    pub fn pause(&self) {
        let mut i = self.lock();
        match i.status {
            Status::Playing => {
                drop(i);
                self.toggle();
            }
            Status::Loading => i.hold = true,
            _ => {}
        }
    }

    pub fn resume(&self) {
        let mut i = self.lock();
        i.hold = false;
        if i.status == Status::Paused {
            drop(i);
            self.toggle();
        }
    }

    pub fn seek(&self, to: Duration) {
        let mut i = self.lock();
        let from = i.position();
        if let Some(o) = &i.output {
            // not quite to the end, where it would be over before it is heard
            let to = if o.duration().is_zero() { to } else { to.min(o.duration().saturating_sub(Duration::from_millis(200))) };
            o.seek(to);
            i.recorder.sought(from.as_millis() as i64, to.as_millis() as i64);
        } else if matches!(i.status, Status::Idle | Status::Loading) {
            i.resume = i.queue.current().map(|s| (s.id.clone(), to)); // moving a song before it plays: it starts from there
        }
        drop(i);
        self.tell(&[Change::Player]);
    }

    // --- from one start to the next ---

    /// The queue and the spot, to be kept for next time. None while there is nothing worth keeping.
    pub fn resume_point(&self) -> Option<Resume> {
        let i = self.lock();
        Resume::of(&i.queue, i.position().as_millis() as u64).filter(|_| i.status != Status::Failed)
    }

    /// Brings back last time's queue, paused on the song. Nothing is fetched until play is pressed.
    pub fn restore(&self, last: Resume) {
        let mut i = self.lock();
        if i.queue.current().is_some() {
            return;
        }
        i.resume = last.songs.get(last.index).map(|s| (s.id.clone(), Duration::from_millis(last.position_ms)));
        i.queue.restore(last.songs, last.index);
        drop(i);
        self.tell(&[Change::Queue, Change::Player]);
    }

    /// Mero is closing: the play under way is written down.
    pub fn close(&self) {
        self.lock().close_song();
    }

    /// Pause after `minutes`, or at the end of this song; neither cancels the timer.
    pub fn set_sleep(&self, minutes: Option<u32>, after_track: bool) {
        let mut i = self.lock();
        if let Some(old) = i.watching.take() {
            old.abort();
        }
        match minutes {
            Some(m) => {
                i.sleep.start(m, wall_ms());
                let this = self.clone();
                // the wall clock, looked at each second: a PC that slept through the deadline pauses on waking
                i.watching = Some(self.0.runtime.spawn(async move {
                    loop {
                        tokio::time::sleep(Duration::from_secs(1)).await;
                        let mut i = this.lock();
                        // a song still loading would start after the pause, so wait for it
                        if i.status != Status::Loading && i.sleep.tick(wall_ms()) {
                            drop(i);
                            this.pause();
                            return this.tell(&[Change::Player]);
                        }
                    }
                }));
            }
            None if after_track => i.sleep.stop_after_track(),
            None => i.sleep.cancel(),
        }
        drop(i);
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

    /// How fast songs go by, pitch unchanged.
    pub fn set_speed(&self, speed: f32) {
        let mut i = self.lock();
        i.speed = speed.clamp(0.5, 2.);
        if let Some(o) = &i.output {
            o.set_speed(i.speed);
        }
        drop(i);
        self.tell(&[Change::Player]);
    }

    /// The speakers to play through, by name; None follows Windows.
    pub fn set_device(&self, device: Option<String>) {
        let mut i = self.lock();
        i.device = device;
        if let Some(o) = &i.output {
            o.set_device(i.device.clone());
        }
        drop(i);
        self.tell(&[Change::Player]);
    }

    /// Which file to take for songs not here yet: for listening, and for downloads.
    pub fn set_formats(&self, stream: Want, download: Want) {
        self.0.cache.set_formats(stream, download);
    }

    pub fn set_sound(&self, sound: Sound) {
        let mut i = self.lock();
        i.sound = sound;
        if let Some(o) = &i.output {
            o.set_sound(sound);
        }
    }

    /// The bars for the equalizer page; flat when nothing is sounding.
    pub fn spectrum(&self) -> Vec<f32> {
        let i = self.lock();
        match &i.output {
            Some(o) if i.status == Status::Playing => {
                let (heard, rate) = o.recent();
                spectrum::bars(&heard, rate)
            }
            _ => vec![0.; spectrum::BARS],
        }
    }

    pub fn set_eq(&self, eq: EqSettings) {
        let mut i = self.lock();
        i.eq = eq;
        if let Some(o) = &i.output {
            o.set_eq(&eq);
        }
    }
}
