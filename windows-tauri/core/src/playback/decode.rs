//! An audio file as a run of interleaved samples, with seeking.

use std::{fs::File, path::{Path, PathBuf}, sync::LazyLock, time::Duration};

use symphonia::core::{
    audio::sample::Sample,
    codecs::{audio::{AudioDecoder, AudioDecoderOptions}, registry::CodecRegistry},
    errors::Error as SymphoniaError,
    formats::{FormatReader, SeekMode, SeekTo, TrackType, probe::Hint},
    io::MediaSourceStream,
    units::{Time, TimeBase, Timestamp},
};

#[derive(Debug, thiserror::Error)]
pub enum DecodeError {
    #[error("that file isn't there any more")]
    Missing,
    #[error("this kind of audio file can't be played: {0}")]
    Unsupported(String),
}

impl From<SymphoniaError> for DecodeError {
    fn from(e: SymphoniaError) -> Self {
        Self::Unsupported(e.to_string())
    }
}

static CODECS: LazyLock<CodecRegistry> = LazyLock::new(|| {
    let mut r = CodecRegistry::new();
    symphonia::default::register_enabled_codecs(&mut r);
    r.register_audio_decoder::<symphonia_adapter_libopus::OpusDecoder>();
    r
});

pub struct Decoder {
    format: Box<dyn FormatReader>,
    codec: Box<dyn AudioDecoder>,
    track: u32,
    time_base: TimeBase,
    duration: Duration,
    sample_rate: u32,
    channels: usize,
    chunk: Vec<f32>,
    /// The first chunk is decoded on opening, to learn the true rate and channel count (a header can be wrong or silent about them).
    ready: bool,
    /// After a seek: samples before this moment are dropped, so it lands where asked and not at the packet before.
    skip_to: Option<Timestamp>,
    path: PathBuf,
    ended: bool,
}

impl Decoder {
    pub fn open(path: &Path) -> Result<Self, DecodeError> {
        let file = File::open(path).map_err(|_| DecodeError::Missing)?;
        Self::from_source(Box::new(file), path, path.extension().and_then(|e| e.to_str()))
    }

    /// A file still being downloaded to `part`: it plays as it arrives. `path` is where it will be when it is whole (starting over
    /// from the file, as seeking in an m4a that has ended must, needs that).
    pub fn open_growing(part: &Path, path: &Path, progress: std::sync::Arc<super::growing::Progress>, ext: Option<&str>) -> Result<Self, DecodeError> {
        let source = super::growing::Growing::open(part, progress).map_err(|_| DecodeError::Missing)?;
        Self::from_source(Box::new(source), path, ext)
    }

    fn from_source(source: Box<dyn symphonia::core::io::MediaSource>, path: &Path, ext: Option<&str>) -> Result<Self, DecodeError> {
        let mut hint = Hint::new();
        if let Some(ext) = ext {
            hint.with_extension(ext);
        }
        let format = symphonia::default::get_probe().probe(&hint, MediaSourceStream::new(source, Default::default()), Default::default(), Default::default())?;
        let none = || DecodeError::Unsupported("there is no audio in it".into());
        let track = format.default_track(TrackType::Audio).ok_or_else(none)?;
        let params = track.codec_params.as_ref().and_then(|p| p.audio()).ok_or_else(none)?;
        let codec = CODECS.make_audio_decoder(params, &AudioDecoderOptions::default())?;
        let time_base = track.time_base.or_else(|| TimeBase::try_from_recip(params.sample_rate?)).ok_or_else(none)?;
        let seconds = match (track.duration, track.num_frames, params.sample_rate) {
            (Some(d), ..) => time_base.calc_duration_saturating(d).as_secs_f64(),
            (None, Some(n), Some(rate)) => n as f64 / rate as f64,
            // WebM says how long the whole file is, not its track
            _ => format.media_info().duration.zip(format.media_info().time_base).map_or(0., |(d, base)| base.calc_duration_saturating(d).as_secs_f64()),
        };
        let mut d = Self {
            track: track.id,
            codec,
            time_base,
            duration: Duration::from_secs_f64(seconds.max(0.)),
            sample_rate: params.sample_rate.unwrap_or(0),
            channels: 0,
            chunk: Vec::new(),
            ready: false,
            skip_to: None,
            path: path.into(),
            ended: false,
            format,
        };
        if !d.decode_next() || d.channels == 0 || d.sample_rate == 0 {
            return Err(none());
        }
        d.ready = true;
        Ok(d)
    }

    /// Zero when the file does not say.
    pub fn duration(&self) -> Duration {
        self.duration
    }

    pub fn sample_rate(&self) -> u32 {
        self.sample_rate
    }

    pub fn channels(&self) -> usize {
        self.channels
    }

    /// The next run of interleaved samples, or None at the end.
    pub fn next_chunk(&mut self) -> Option<&[f32]> {
        if std::mem::take(&mut self.ready) || self.decode_next() { Some(&self.chunk) } else { None }
    }

    pub fn seek(&mut self, to: Duration) -> Result<(), DecodeError> {
        if self.ended {
            // symphonia 0.6.1 cannot read an m4a again once it has run out (their pull request 536), so start over with the file
            *self = Self::open(&self.path)?;
        }
        let time = Time::try_from_secs_f64(to.as_secs_f64()).unwrap_or_default();
        let landed = self.format.seek(SeekMode::Accurate, SeekTo::Time { time, track_id: Some(self.track) })?;
        self.codec.reset();
        self.ready = false;
        self.skip_to = Some(landed.required_ts);
        Ok(())
    }

    fn decode_next(&mut self) -> bool {
        loop {
            // a damaged tail ends the song rather than failing it
            let Ok(Some(packet)) = self.format.next_packet() else {
                self.ended = true;
                return false;
            };
            if packet.track_id != self.track {
                continue;
            }
            let Ok(audio) = self.codec.decode(&packet) else { continue }; // one bad packet is a click, not a stop
            let spec = audio.spec();
            (self.sample_rate, self.channels) = (spec.rate(), spec.channels().count());
            self.chunk.resize(audio.samples_interleaved(), f32::MID);
            audio.copy_to_slice_interleaved(&mut self.chunk);
            if let Some(target) = self.skip_to {
                let early = self.time_base.calc_time_saturating(target).as_secs_f64() - self.time_base.calc_time_saturating(packet.pts).as_secs_f64();
                let drop = (early.max(0.) * self.sample_rate as f64).round() as usize * self.channels;
                if drop >= self.chunk.len() {
                    continue;
                }
                self.chunk.drain(..drop);
                self.skip_to = None;
            }
            if !self.chunk.is_empty() {
                return true;
            }
        }
    }
}
