//! A file that is still being downloaded, read as if it were whole: a read at the end waits for more bytes. That is how a two-hour
//! episode starts playing in seconds instead of after the whole download.

use std::{
    fs::File,
    io::{self, Read, Seek, SeekFrom},
    path::Path,
    sync::{Arc, atomic::{AtomicBool, AtomicU64, Ordering::Relaxed}},
    thread::sleep,
    time::Duration,
};

use symphonia::core::io::MediaSource;

/// Enough of a file to start playing from: some twelve seconds.
pub const HEAD_START: u64 = 192 << 10;

/// What the downloader tells the reader.
#[derive(Default)]
pub struct Progress {
    done: AtomicBool,
    failed: AtomicBool,
    /// The whole size when the server said; 0 when it did not.
    total: AtomicU64,
    written: AtomicU64,
}

impl Progress {
    pub fn set_total(&self, bytes: u64) {
        self.total.store(bytes, Relaxed);
    }

    /// 0 while it is not known.
    pub fn total(&self) -> u64 {
        self.total.load(Relaxed)
    }

    pub fn wrote(&self, bytes: u64) {
        self.written.fetch_add(bytes, Relaxed);
    }

    pub fn finish(&self) {
        self.done.store(true, Relaxed);
    }

    pub fn fail(&self) {
        self.failed.store(true, Relaxed);
    }

    pub fn written(&self) -> u64 {
        self.written.load(Relaxed)
    }

    pub fn is_done(&self) -> bool {
        self.done.load(Relaxed)
    }

    pub fn has_failed(&self) -> bool {
        self.failed.load(Relaxed)
    }
}

pub struct Growing {
    file: File,
    progress: Arc<Progress>,
}

const POLL: Duration = Duration::from_millis(20);

impl Growing {
    pub fn open(path: &Path, progress: Arc<Progress>) -> io::Result<Self> {
        Ok(Self { file: File::open(path)?, progress })
    }

    fn total(&self) -> Option<u64> {
        Some(self.progress.total.load(Relaxed)).filter(|t| *t > 0)
    }
}

impl Read for Growing {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        loop {
            // asked before reading: bytes that arrive between the read and the question are not mistaken for the end
            let (done, failed) = (self.progress.is_done(), self.progress.has_failed());
            let n = self.file.read(buf)?;
            if n > 0 || buf.is_empty() {
                return Ok(n);
            }
            if failed {
                return Err(io::Error::other("the download stopped"));
            }
            if done {
                return Ok(0);
            }
            sleep(POLL);
        }
    }
}

impl Seek for Growing {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        match to {
            SeekFrom::End(back) => {
                // the end is where the whole file will end: known from the server, else after it has all come
                let end = loop {
                    if let Some(t) = self.total() {
                        break t;
                    }
                    if self.progress.has_failed() {
                        return Err(io::Error::other("the download stopped"));
                    }
                    if self.progress.is_done() {
                        break self.file.metadata()?.len();
                    }
                    sleep(POLL);
                };
                self.file.seek(SeekFrom::Start(end.saturating_add_signed(back)))
            }
            other => self.file.seek(other),
        }
    }
}

impl MediaSource for Growing {
    fn is_seekable(&self) -> bool {
        true
    }

    fn byte_len(&self) -> Option<u64> {
        self.total().or_else(|| self.progress.is_done().then(|| self.file.metadata().ok().map(|m| m.len())).flatten())
    }
}

#[cfg(test)]
mod tests {
    use std::{io::Write, thread, time::Instant};

    use super::*;

    fn growing() -> (tempfile::TempDir, std::path::PathBuf, Arc<Progress>, Growing) {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("a.part");
        File::create(&path).unwrap();
        let p = Arc::new(Progress::default());
        let g = Growing::open(&path, p.clone()).unwrap();
        (dir, path, p, g)
    }

    /// Appends `pieces` one by one, `gap` apart, then says it is done (or that it failed).
    fn download(path: std::path::PathBuf, p: Arc<Progress>, pieces: Vec<Vec<u8>>, gap: Duration, fails: bool) -> thread::JoinHandle<()> {
        thread::spawn(move || {
            let mut f = std::fs::OpenOptions::new().append(true).open(path).unwrap();
            for piece in pieces {
                thread::sleep(gap);
                f.write_all(&piece).unwrap();
                p.wrote(piece.len() as u64);
            }
            if fails { p.fail() } else { p.finish() }
        })
    }

    #[test]
    fn a_read_waits_for_bytes_still_to_come_and_ends_when_the_download_does() {
        let (_dir, path, p, mut g) = growing();
        let all: Vec<u8> = (0..=255).cycle().take(3000).collect();
        let job = download(path, p, all.chunks(1000).map(<[u8]>::to_vec).collect(), Duration::from_millis(60), false);
        let (mut got, t) = (Vec::new(), Instant::now());
        g.read_to_end(&mut got).unwrap();
        assert_eq!(got, all);
        assert!(t.elapsed() >= Duration::from_millis(150), "it did not wait for the later pieces");
        job.join().unwrap();
    }

    #[test]
    fn a_download_that_fails_hands_over_what_came_and_then_an_error() {
        let (_dir, path, p, mut g) = growing();
        let job = download(path, p, vec![vec![7; 100]], Duration::from_millis(10), true);
        let mut got = Vec::new();
        assert!(g.read_to_end(&mut got).is_err());
        assert_eq!(got, vec![7; 100]);
        job.join().unwrap();
    }

    #[test]
    fn seeking_ahead_of_the_download_waits_there() {
        let (_dir, path, p, mut g) = growing();
        let all: Vec<u8> = (0..200).collect();
        let job = download(path, p, all.chunks(50).map(<[u8]>::to_vec).collect(), Duration::from_millis(40), false);
        g.seek(SeekFrom::Start(120)).unwrap();
        let mut got = [0; 10];
        g.read_exact(&mut got).unwrap();
        assert_eq!(got.to_vec(), (120..130).collect::<Vec<u8>>());
        job.join().unwrap();
    }

    #[test]
    fn the_end_is_the_servers_size_when_it_is_known_and_the_finished_size_when_it_is_not() {
        let (_dir, path, p, mut g) = growing();
        p.set_total(1000);
        assert_eq!((g.byte_len(), g.seek(SeekFrom::End(-128)).unwrap()), (Some(1000), 872));
        let (_dir, path2, p2, mut g2) = growing();
        assert_eq!(g2.byte_len(), None);
        let job = download(path2, p2, vec![vec![1; 40]], Duration::from_millis(30), false);
        assert_eq!(g2.seek(SeekFrom::End(-8)).unwrap(), 32);
        job.join().unwrap();
        let _ = path;
    }
}
