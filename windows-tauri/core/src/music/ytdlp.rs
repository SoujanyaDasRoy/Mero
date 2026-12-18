//! Songs from YouTube, fetched by yt-dlp, for when YouTube refuses the quicker way (the phone does the same). The official
//! yt-dlp.exe is fetched on first need, checked against its published SHA-256, and updates itself when a song fails: YouTube
//! changes more often than Mero ships. Always anonymous: no cookies, no account, none of the person's own yt-dlp settings.

use std::{
    path::{Path, PathBuf},
    process::Stdio,
    sync::Mutex,
    time::{Duration, Instant},
};

use sha2::{Digest, Sha256};
use tokio::process::Command;

use super::fetch::FetchError;

const RELEASE: &str = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/";
const UPDATE_EVERY: Duration = Duration::from_secs(6 * 3600);

pub struct YtDlp {
    pub exe: PathBuf,
    /// One download of yt-dlp at a time.
    setup: tokio::sync::Mutex<()>,
    /// When it was last fetched or asked to update itself.
    updated: Mutex<Option<Instant>>,
}

impl YtDlp {
    pub fn new(exe: PathBuf) -> Self {
        Self { exe, setup: tokio::sync::Mutex::new(()), updated: Mutex::new(None) }
    }

    /// One song, with yt-dlp fetched first if this PC has none, and updated once (at most every six hours) when it fails.
    /// `video_id` has been checked and `to` ends in .m4a: yt-dlp changes other endings.
    pub async fn fetch(&self, video_id: &str, to: &Path) -> Result<(), FetchError> {
        self.ensure().await?;
        let args = ["--ignore-config", "--no-playlist", "--no-part", "--force-overwrites", "--fixup", "never", "--quiet", "--no-warnings", "-f", "bestaudio[ext=m4a]", "-o"];
        let url = format!("https://music.youtube.com/watch?v={video_id}");
        let run = || self.run(args.iter().map(Into::into).chain([to.as_os_str().to_owned(), "--".into(), url.clone().into()]));
        match run().await {
            Err(FetchError::Extraction(_)) if self.update().await => run().await,
            result => result,
        }
    }

    async fn ensure(&self) -> Result<(), FetchError> {
        if self.exe.is_file() {
            return Ok(());
        }
        let _one = self.setup.lock().await;
        if self.exe.is_file() {
            return Ok(());
        }
        let http = reqwest::Client::builder().timeout(Duration::from_secs(300)).build().map_err(|_| FetchError::Network)?;
        let get = |name: &str| http.get(format!("{RELEASE}{name}")).send();
        let exe = get("yt-dlp.exe").await.and_then(|r| r.error_for_status()).map_err(|_| FetchError::Network)?.bytes().await.map_err(|_| FetchError::Network)?;
        let sums = get("SHA2-256SUMS").await.and_then(|r| r.error_for_status()).map_err(|_| FetchError::Network)?.text().await.map_err(|_| FetchError::Network)?;
        if !matches_sum(&exe, &sums) {
            return Err(FetchError::Extraction("yt-dlp.exe did not match its checksum".into()));
        }
        let new = self.exe.with_extension("exe.new");
        let written = async {
            tokio::fs::create_dir_all(self.exe.parent().expect("a folder")).await?;
            tokio::fs::write(&new, &exe).await?;
            tokio::fs::rename(&new, &self.exe).await
        };
        written.await.map_err(|e| FetchError::Extraction(format!("yt-dlp could not be saved: {e}")))?;
        *self.updated.lock().unwrap() = Some(Instant::now());
        Ok(())
    }

    /// True when yt-dlp was just asked to update itself, so the song is worth one more try.
    async fn update(&self) -> bool {
        {
            let mut updated = self.updated.lock().unwrap();
            if updated.is_some_and(|at| at.elapsed() < UPDATE_EVERY) {
                return false;
            }
            *updated = Some(Instant::now());
        }
        self.run(["--ignore-config".into(), "-U".into()]).await.is_ok()
    }

    async fn run(&self, args: impl IntoIterator<Item = std::ffi::OsString>) -> Result<(), FetchError> {
        let mut command = Command::new(&self.exe);
        command.args(args).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::piped()).kill_on_drop(true);
        #[cfg(windows)]
        command.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
        let out = command.output().await.map_err(|e| FetchError::Extraction(format!("yt-dlp did not start: {e}")))?;
        if out.status.success() { Ok(()) } else { Err(why(&String::from_utf8_lossy(&out.stderr))) }
    }
}

/// Whether the bytes are the yt-dlp.exe that SHA2-256SUMS lists ("<hex>  <name>" lines).
fn matches_sum(exe: &[u8], sums: &str) -> bool {
    let want = sums.lines().filter_map(|l| l.split_once(' ')).find(|(_, name)| name.trim() == "yt-dlp.exe").map(|(hex, _)| hex.trim().to_ascii_lowercase());
    let have: String = Sha256::digest(exe).iter().map(|b| format!("{b:02x}")).collect();
    want.as_deref() == Some(&*have)
}

fn why(stderr: &str) -> FetchError {
    const OFFLINE: [&str; 4] = ["getaddrinfo failed", "Failed to resolve", "timed out", "unreachable"];
    if OFFLINE.iter().any(|s| stderr.contains(s)) {
        return FetchError::Network;
    }
    FetchError::Extraction(stderr.lines().rfind(|l| !l.trim().is_empty()).unwrap_or("no reason given").trim_start_matches("ERROR: ").to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_download_must_match_its_published_sum() {
        let sums = "2c26b46b68ffc68ff99b453c1d30413413422d706483bfa0f98a5e886266e7ae  yt-dlp.exe\n0000  yt-dlp_linux\n";
        assert!(matches_sum(b"foo", sums)); // sha256("foo")
        assert!(!matches_sum(b"fo0", sums));
        assert!(!matches_sum(b"foo", "2c26b46b68ffc68ff99b453c1d30413413422d706483bfa0f98a5e886266e7ae  yt-dlp_x86.exe"));
    }

    #[test]
    fn no_connection_is_told_apart_from_a_refusal() {
        assert_eq!(why("ERROR: [youtube] x: Failed to resolve 'www.youtube.com' ([Errno 11001] getaddrinfo failed)"), FetchError::Network);
        assert_eq!(why("ERROR: unable to download video data: HTTP Error 403: Forbidden\n"), FetchError::Extraction("unable to download video data: HTTP Error 403: Forbidden".into()));
    }
}
