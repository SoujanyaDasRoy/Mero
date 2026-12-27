//! Songs fetched once and played from disk, named by video id (CLAUDE.md 5: the key is the id, never an address).
//! A song is whole or absent: the source writes it under another name and renames it when complete.

use std::{
    fs, io::{self, Read}, path::{Path, PathBuf}, sync::Arc, time::{Duration, SystemTime},
};

use tokio::sync::Mutex;

use super::fetch::{AudioSource, FetchError, Want, part_of};
use crate::playback::growing::{HEAD_START, Progress};

pub struct AudioCache<S> {
    source: S,
    folder: PathBuf,
    /// Downloads: kept copies that trimming never touches.
    kept: PathBuf,
    max_bytes: u64,
    /// One fetch at a time. Whoever wants another song stops the one under way by dropping it.
    fetching: Mutex<()>,
    /// The same for downloads, on their own, so that a song someone wants to hear never waits for one.
    keeping: Mutex<()>,
    /// Which song that is, and how far it has come.
    under_way: UnderWay,
    wanted: std::sync::Mutex<(Want, Want)>,
}

type UnderWay = std::sync::Mutex<Option<(String, Arc<Progress>)>>;

/// Says how the fetch under way ended, also when it is simply dropped.
struct Fetching<'a>(&'a UnderWay, Arc<Progress>);

impl<'a> Fetching<'a> {
    fn start(under_way: &'a UnderWay, id: &str) -> Self {
        let progress = Arc::new(Progress::default());
        *under_way.lock().unwrap_or_else(|e| e.into_inner()) = Some((id.to_owned(), progress.clone()));
        Self(under_way, progress)
    }
}

impl Drop for Fetching<'_> {
    fn drop(&mut self) {
        *self.0.lock().unwrap_or_else(|e| e.into_inner()) = None;
        if !self.1.is_done() {
            self.1.fail();
        }
    }
}

fn exists(path: PathBuf) -> Option<PathBuf> {
    path.is_file().then_some(path)
}

impl<S: AudioSource> AudioCache<S> {
    pub fn new(source: S, folder: PathBuf, kept: PathBuf, max_bytes: u64) -> Self {
        Self { source, folder, kept, max_bytes, fetching: Mutex::new(()), keeping: Mutex::new(()), under_way: Default::default(), wanted: Default::default() }
    }

    /// Which file to take from now on, for listening and for downloads. Songs already here are used as they are.
    pub fn set_formats(&self, stream: Want, download: Want) {
        *self.wanted.lock().unwrap_or_else(|e| e.into_inner()) = (stream, download);
    }

    fn wanted(&self) -> (Want, Want) {
        *self.wanted.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// An id made safe to be a file name, whatever it holds.
    fn name(video_id: &str) -> String {
        let safe: String = video_id.chars().filter(|c| c.is_alphanumeric() || matches!(c, '-' | '_')).collect();
        safe + ".m4a"
    }

    fn path(&self, video_id: &str) -> PathBuf {
        self.folder.join(Self::name(video_id))
    }

    fn kept_path(&self, video_id: &str) -> PathBuf {
        self.kept.join(Self::name(video_id))
    }

    /// Where the song is, if it is here already.
    pub fn find(&self, video_id: &str) -> Option<PathBuf> {
        exists(self.kept_path(video_id)).or_else(|| exists(self.path(video_id)))
    }

    pub fn is_kept(&self, video_id: &str) -> bool {
        self.kept_path(video_id).is_file()
    }

    pub async fn get(&self, video_id: &str) -> Result<PathBuf, FetchError> {
        if let Some(here) = self.find(video_id) {
            touch(&here);
            return Ok(here);
        }
        let _one = self.fetching.lock().await;
        if let Some(here) = self.find(video_id) {
            return Ok(here); // the fetch we waited for was of this very song
        }
        let to = self.path(video_id);
        fs::create_dir_all(&self.folder).map_err(disk)?;
        let fetching = Fetching::start(&self.under_way, video_id);
        self.source.fetch(video_id, &to, self.wanted().0, &fetching.1).await?;
        fetching.1.finish();
        drop(fetching);
        self.trim(&to);
        Ok(to)
    }

    /// A song that `get` is fetching, once enough of it is here to start playing: what there is so far, and how it is coming along.
    /// Waits for ever when it is not being fetched, so ask alongside `get`.
    pub async fn arriving(&self, video_id: &str) -> (PathBuf, Arc<Progress>) {
        loop {
            let here = self.under_way.lock().unwrap_or_else(|e| e.into_inner()).as_ref().filter(|(id, p)| id == video_id && p.written() >= HEAD_START).map(|(_, p)| p.clone());
            if let Some(progress) = here {
                return (part_of(&self.path(video_id)), progress);
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    }

    /// Where `video_id` will be when it is whole.
    pub fn will_be(&self, video_id: &str) -> PathBuf {
        self.path(video_id)
    }

    /// Keeps the song for playing offline: fetched if needed, then copied out of the cache.
    pub async fn keep(&self, video_id: &str) -> Result<(), FetchError> {
        if self.is_kept(video_id) {
            return Ok(());
        }
        let to = self.kept_path(video_id);
        let part = to.with_extension("part");
        fs::create_dir_all(&self.kept).map_err(disk)?;
        let (stream, download) = self.wanted();
        // what was heard is copied; fetched afresh when it isn't here, or downloads want a different file
        match self.find(video_id).filter(|_| stream == download) {
            Some(from) => fs::copy(from, &part).map(drop).map_err(disk)?,
            None => {
                let _one = self.keeping.lock().await;
                if self.is_kept(video_id) {
                    return Ok(()); // the download we waited for was of this very song
                }
                self.source.fetch(video_id, &part, download, &Progress::default()).await?;
            }
        }
        fs::rename(&part, &to).map_err(disk)
    }

    /// A folder next to the cache's own.
    pub fn beside(&self, name: &str) -> PathBuf {
        self.folder.parent().unwrap_or(&self.folder).join(name)
    }

    /// Keeps a file that came from elsewhere (a podcast episode) as this song's download.
    pub fn adopt(&self, video_id: &str, from: &Path) -> Result<(), FetchError> {
        let to = self.kept_path(video_id);
        let part = to.with_extension("part");
        fs::create_dir_all(&self.kept).map_err(disk)?;
        fs::copy(from, &part).map_err(disk)?;
        fs::rename(&part, &to).map_err(disk)
    }

    pub fn let_go(&self, video_id: &str) {
        let _ = fs::remove_file(self.kept_path(video_id));
    }

    /// Bytes on disk: (the cache, downloads).
    pub fn sizes(&self) -> (u64, u64) {
        let bytes = |folder: &Path| fs::read_dir(folder).into_iter().flatten().flatten().filter_map(|f| f.metadata().ok()).filter(|m| m.is_file()).map(|m| m.len()).sum();
        (bytes(&self.folder), bytes(&self.kept))
    }

    /// Empties the cache, sparing the song that is playing. Downloads stay.
    pub fn clear_streaming(&self, playing: Option<&str>) {
        let spare = playing.map(|id| self.path(id));
        let coming = self.under_way.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(id, _)| part_of(&self.path(id)));
        for file in fs::read_dir(&self.folder).into_iter().flatten().flatten() {
            if ![&spare, &coming].contains(&&Some(file.path())) {
                let _ = fs::remove_file(file.path()); // one in use stays; it goes another time
            }
        }
    }

    /// Copies a song that is here into `folder` as "`name`.m4a", whatever `name` holds.
    pub fn export(&self, video_id: &str, folder: &Path, name: &str) -> io::Result<PathBuf> {
        let from = self.find(video_id).ok_or(io::ErrorKind::NotFound)?;
        // what Windows will not have in a file name, and so nothing that could lead out of the folder
        let safe: String = name.chars().map(|c| if c.is_control() || r#"\/:*?"<>|"#.contains(c) { '_' } else { c }).take(120).collect();
        let safe = safe.trim_matches(['.', ' ']);
        // named by what is inside: an Opus song is a WebM file, whatever it is called here
        let mut head = [0; 4];
        let webm = fs::File::open(&from).and_then(|mut f| f.read_exact(&mut head)).is_ok() && head == [0x1a, 0x45, 0xdf, 0xa3];
        let to = folder.join(format!("{}.{}", if safe.is_empty() { "Song" } else { safe }, if webm { "webm" } else { "m4a" }));
        fs::create_dir_all(folder)?;
        fs::copy(from, &to)?;
        Ok(to)
    }

    /// Deletes the songs played longest ago while the folder is over its limit; never the one just fetched.
    fn trim(&self, newest: &Path) {
        let songs = fs::read_dir(&self.folder).into_iter().flatten().flatten().filter(|f| f.path().extension().is_some_and(|e| e == "m4a"));
        let mut songs: Vec<(SystemTime, u64, PathBuf)> = songs.filter_map(|f| f.metadata().ok().and_then(|m| Some((m.modified().ok()?, m.len(), f.path())))).collect();
        songs.sort();
        let mut total: u64 = songs.iter().map(|s| s.1).sum();
        for (_, size, path) in songs {
            if total <= self.max_bytes {
                break;
            }
            if path != newest && fs::remove_file(&path).is_ok() {
                total -= size;
            }
        }
    }
}

fn disk(e: io::Error) -> FetchError {
    FetchError::Extraction(format!("the song could not be saved: {e}"))
}

/// Marks a song as just played. (Windows does not keep "last opened" up to date, so the modified time says it.)
fn touch(path: &Path) {
    let _ = fs::File::options().write(true).open(path).and_then(|f| f.set_modified(SystemTime::now()));
}

#[cfg(test)]
mod tests {
    use std::{sync::atomic::{AtomicUsize, Ordering::SeqCst}, time::Duration};

    use tempfile::TempDir;

    use super::*;

    /// Gives files of a set size, or fails, and counts.
    struct Fake {
        bytes: usize,
        fails: bool,
        fetches: AtomicUsize,
    }

    impl AudioSource for Fake {
        async fn fetch(&self, _: &str, dest: &Path, _: Want, _: &Progress) -> Result<(), FetchError> {
            self.fetches.fetch_add(1, SeqCst);
            tokio::time::sleep(Duration::from_millis(20)).await;
            if self.fails { Err(FetchError::Network) } else { fs::write(dest, vec![0; self.bytes]).map_err(disk) }
        }
    }

    /// Gives a song in two halves, the second only when told to go on.
    struct Halves(Arc<tokio::sync::Notify>);

    impl AudioSource for Halves {
        async fn fetch(&self, _: &str, dest: &Path, _: Want, progress: &Progress) -> Result<(), FetchError> {
            let half = vec![7; HEAD_START as usize];
            progress.set_total(2 * HEAD_START);
            fs::write(part_of(dest), &half).unwrap();
            progress.wrote(HEAD_START);
            self.0.notified().await;
            fs::write(dest, [half.clone(), half].concat()).map_err(disk)
        }
    }

    #[tokio::test]
    async fn a_song_can_be_read_while_the_rest_of_it_comes() {
        let dir = tempfile::tempdir().unwrap();
        let go_on = Arc::new(tokio::sync::Notify::new());
        let c = AudioCache::new(Halves(go_on.clone()), dir.path().join("cache"), dir.path().join("kept"), 1 << 30);
        let mut whole = std::pin::pin!(c.get("abc"));
        let (part, progress) = tokio::select! { _ = &mut whole => panic!("it is not whole yet"), early = c.arriving("abc") => early };
        assert_eq!(fs::metadata(part).unwrap().len(), HEAD_START);
        assert!(!progress.is_done() && c.find("abc").is_none());
        go_on.notify_one();
        whole.await.unwrap();
        assert!(progress.is_done() && !progress.has_failed());
    }

    #[tokio::test]
    async fn whoever_reads_a_song_is_told_when_its_fetch_is_given_up() {
        let dir = tempfile::tempdir().unwrap();
        let c = AudioCache::new(Halves(Default::default()), dir.path().join("cache"), dir.path().join("kept"), 1 << 30);
        let progress = {
            let mut whole = std::pin::pin!(c.get("abc"));
            tokio::select! { _ = &mut whole => panic!("it is not whole yet"), (_, p) = c.arriving("abc") => p }
        };
        assert!(progress.has_failed());
        assert!(tokio::time::timeout(Duration::from_millis(100), c.arriving("abc")).await.is_err(), "nothing is arriving now");
    }

    fn cache(dir: &TempDir, bytes: usize, max: u64) -> AudioCache<Fake> {
        AudioCache::new(Fake { bytes, fails: false, fetches: AtomicUsize::new(0) }, dir.path().join("cache"), dir.path().join("kept"), max)
    }

    #[tokio::test]
    async fn a_second_request_for_the_same_song_does_not_fetch_again() {
        let dir = tempfile::tempdir().unwrap();
        let c = cache(&dir, 100, 1 << 30);
        let (a, b) = tokio::join!(c.get("abc"), c.get("abc")); // both at once
        assert_eq!(a, b);
        assert!(a.unwrap().ends_with("abc.m4a")); // named by video id, not by an address
        c.get("abc").await.unwrap();
        assert_eq!(c.source.fetches.load(SeqCst), 1);
    }

    #[tokio::test]
    async fn a_kept_song_plays_from_its_own_copy_and_survives_the_cache_being_cleared() {
        let dir = tempfile::tempdir().unwrap();
        let c = cache(&dir, 100, 1 << 30);
        c.keep("abc").await.unwrap();
        assert!(!dir.path().join("cache").exists(), "a download needs no second copy");
        assert!(c.get("abc").await.unwrap().starts_with(dir.path().join("kept")));
        assert_eq!(c.source.fetches.load(SeqCst), 1);
        c.let_go("abc");
        assert!(!c.is_kept("abc"));
    }

    #[tokio::test]
    async fn a_song_asked_for_does_not_wait_for_a_download() {
        let dir = tempfile::tempdir().unwrap();
        let go_on = Arc::new(tokio::sync::Notify::new());
        let c = AudioCache::new(Halves(go_on.clone()), dir.path().join("cache"), dir.path().join("kept"), 1 << 30);
        let mut download = std::pin::pin!(c.keep("long"));
        assert!(tokio::time::timeout(Duration::from_millis(50), &mut download).await.is_err(), "it is still coming");
        let mut song = std::pin::pin!(c.get("asked"));
        tokio::select! {
            _ = &mut download => panic!("nothing has told it to go on"),
            _ = &mut song => panic!("nor this"),
            _ = c.arriving("asked") => {} // on its way, with the download still under way
            () = tokio::time::sleep(Duration::from_secs(2)) => panic!("the song waits for the download"),
        }
    }

    #[tokio::test]
    async fn a_failed_fetch_leaves_nothing_to_be_played() {
        let dir = tempfile::tempdir().unwrap();
        let mut c = cache(&dir, 100, 1 << 30);
        c.source.fails = true;
        assert_eq!(c.get("abc").await, Err(FetchError::Network));
        assert_eq!(c.find("abc"), None);
    }

    #[tokio::test]
    async fn going_over_the_limit_deletes_the_songs_played_longest_ago() {
        let dir = tempfile::tempdir().unwrap();
        let c = cache(&dir, 400, 1000);
        c.keep("kept").await.unwrap();
        for (id, hours) in [("a", 3), ("b", 2)] {
            let path = c.get(id).await.unwrap();
            fs::File::options().write(true).open(path).unwrap().set_modified(SystemTime::now() - Duration::from_secs(hours * 3600)).unwrap();
        }
        c.get("a").await.unwrap(); // played again, so b is now the oldest
        c.get("c").await.unwrap(); // 1200 bytes > 1000
        assert!(c.find("a").is_some() && c.find("b").is_none() && c.find("c").is_some());
        assert!(c.is_kept("kept"));
    }

    #[tokio::test]
    async fn a_song_id_cannot_escape_the_folder() {
        let dir = tempfile::tempdir().unwrap();
        let path = cache(&dir, 10, 1 << 30).get("../../evil").await.unwrap();
        assert_eq!(path.parent().unwrap(), dir.path().join("cache"));
    }

    #[tokio::test]
    async fn clearing_the_cache_keeps_downloads_and_the_song_playing() {
        let dir = tempfile::tempdir().unwrap();
        let c = cache(&dir, 100, 1 << 30);
        c.keep("down").await.unwrap();
        c.get("now").await.unwrap();
        c.get("old").await.unwrap();
        assert_eq!(c.sizes(), (200, 100));
        c.clear_streaming(Some("now"));
        assert_eq!(c.sizes(), (100, 100));
        assert!(c.find("now").is_some() && c.is_kept("down") && c.find("old").is_none());
    }

    #[tokio::test]
    async fn an_exported_song_gets_a_readable_name_and_stays_in_the_folder() {
        let dir = tempfile::tempdir().unwrap();
        let c = cache(&dir, 10, 1 << 30);
        c.keep("abc").await.unwrap();
        let out = dir.path().join("out");
        for name in ["Ed Sheeran - Perfect", "../../AC\\DC: \"Who?\"", "...", &"x".repeat(500)] {
            let made = c.export("abc", &out, name).unwrap();
            assert_eq!(made.parent().unwrap(), out, "{name}");
            assert!(made.is_file() && made.extension().unwrap() == "m4a");
        }
        assert!(out.join("Ed Sheeran - Perfect.m4a").is_file());
        assert!(c.export("never-fetched", &out, "x").is_err());
    }
}
