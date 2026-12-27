//! Getting a song's audio from YouTube, anonymously. The stream address lives only inside a fetch and is never handed out, so it cannot be kept.

use std::{path::{Path, PathBuf}, time::{Duration, Instant}};

use crate::playback::growing::{HEAD_START, Progress};

use super::{visionos::VisionOs, ytdlp::YtDlp};

#[derive(Debug, Clone, PartialEq, thiserror::Error)]
pub enum FetchError {
    #[error("not a YouTube video id")]
    BadId,
    #[error("no connection")]
    Network,
    #[error("YouTube did not give this song: {0}")]
    Extraction(String),
    /// Asking again the same way will not help; another way might.
    #[error("YouTube says: {0}")]
    Unavailable(String),
}

/// Asks, and once more alongside when nothing has come after `wait`: some connections go silent, and a second one is usually fine.
/// The first good answer counts. Only for questions that are harmless to ask twice, through a client that keeps to HTTP/1: with
/// HTTP/2 the second question would go down the same silent connection.
pub(super) async fn ask_again<T, E, F: Future<Output = Result<T, E>>>(wait: Duration, ask: impl Fn() -> F) -> Result<T, E> {
    let mut first = std::pin::pin!(ask());
    tokio::select! {
        answer = &mut first => return answer,
        () = tokio::time::sleep(wait) => {}
    }
    let mut second = std::pin::pin!(ask());
    tokio::select! {
        answer = &mut first => if answer.is_ok() { answer } else { second.await },
        answer = &mut second => if answer.is_ok() { answer } else { first.await },
    }
}

/// Which of a song's audio files is wanted (FormatSelection.kt). The default is AAC at its best.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Want {
    pub opus: bool,
    pub quality: Quality,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum Quality {
    #[default]
    High,
    Medium,
    Low,
}

impl Want {
    /// From the settings' words: "opus" or "aac", "high", "medium" or "low".
    pub fn from_words(codec: Option<&str>, quality: Option<&str>) -> Self {
        let quality = match quality {
            Some("medium") => Quality::Medium,
            Some("low") => Quality::Low,
            _ => Quality::High,
        };
        Self { opus: codec == Some("opus"), quality }
    }
}

/// Where a song's audio comes from. Dropping the future stops the work.
pub trait AudioSource: Send + Sync {
    /// Puts the whole song at `dest`, or fails leaving nothing there. Until then what has come is at `part_of(dest)`, and `progress`
    /// says how much: once that is HEAD_START it may be being read, so from there it only ever grows.
    fn fetch(&self, video_id: &str, dest: &Path, want: Want, progress: &Progress) -> impl Future<Output = Result<(), FetchError>> + Send;
}

/// Where a song is while it is still coming.
pub fn part_of(dest: &Path) -> PathBuf {
    dest.with_extension("part.m4a") // yt-dlp insists on a real ending
}

/// The id goes on a command line and into a file name, so only the exact shape of a YouTube id is let through.
pub fn is_video_id(id: &str) -> bool {
    id.len() == 11 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
}

/// Tries in a row that bring nothing before giving up.
/// A new visitor is refused about one time in four, at a third of a second each, so it is worth asking often before yt-dlp's several seconds.
const TRIES: usize = 8;
const PAUSE: Duration = Duration::from_secs(1);
/// However many tries are left, this long with nothing coming is enough: yt-dlp may get through.
const PATIENCE: Duration = Duration::from_secs(12);

/// Asks YouTube directly (about a second), and yt-dlp when that keeps failing: it is slower but mends itself when YouTube changes.
pub struct YouTube {
    direct: VisionOs,
    fallback: YtDlp,
}

impl YouTube {
    pub fn new(ytdlp: PathBuf) -> Self {
        Self { direct: VisionOs::new(), fallback: YtDlp::new(ytdlp) }
    }
}

impl AudioSource for YouTube {
    async fn fetch(&self, video_id: &str, dest: &Path, want: Want, progress: &Progress) -> Result<(), FetchError> {
        if !is_video_id(video_id) {
            return Err(FetchError::BadId);
        }
        let partial = Partial(part_of(dest));
        let mut last = FetchError::Network;
        let (mut tries, mut since) = (0, Instant::now());
        while tries < TRIES && since.elapsed() < PATIENCE {
            let before = progress.written();
            match self.direct.fetch(video_id, &partial.0, want, progress).await {
                Ok(()) => return partial.keep(dest).await,
                Err(e @ FetchError::Unavailable(_)) => {
                    last = e;
                    break;
                }
                Err(e) => last = e,
            }
            // a long song may meet any number of hiccups on the way, as long as it gets on
            (tries, since) = if progress.written() > before { (0, Instant::now()) } else { (tries + 1, since) };
            if progress.written() > 0 {
                tokio::time::sleep(PAUSE).await; // a connection that dropped takes a moment to be back
            }
        }
        // yt-dlp starts the file afresh, which whoever is reading it already would not survive
        if last != FetchError::Network && progress.written() < HEAD_START {
            // ponytail: the fallback always takes AAC, the surest; give it the choice if anyone notices
            self.fallback.fetch(video_id, &partial.0).await?;
            return partial.keep(dest).await;
        }
        Err(last)
    }
}

/// The half-written file, gone however the fetch ends.
struct Partial(PathBuf);

impl Partial {
    async fn keep(&self, dest: &Path) -> Result<(), FetchError> {
        tokio::fs::rename(&self.0, dest).await.map_err(|e| FetchError::Extraction(format!("the song could not be saved: {e}")))
    }
}

impl Drop for Partial {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_real_video_id_is_let_through() {
        for id in ["dQw4w9WgXcQ", "-_abcDEF123"] {
            assert!(is_video_id(id), "{id}");
        }
        for id in ["", "../x", "--exec=calc", "dQw4w9WgXc", "dQw4w9WgXcQ\n", "dQw4w9WgXcé"] {
            assert!(!is_video_id(id), "{id}");
        }
    }

    #[tokio::test]
    async fn a_bad_id_goes_nowhere() {
        assert_eq!(YouTube::new("no-such-program.exe".into()).fetch("--exec=calc", Path::new("x.m4a"), Want::default(), &Progress::default()).await, Err(FetchError::BadId));
    }
}
