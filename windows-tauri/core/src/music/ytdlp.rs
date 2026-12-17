//! Songs from YouTube, fetched by yt-dlp. Always anonymous: no cookies, no account, none of the person's own yt-dlp settings.

use std::{
    path::{Path, PathBuf},
    process::Stdio,
};

use tokio::process::Command;

use super::fetch::FetchError;

pub struct YtDlp {
    pub exe: PathBuf,
}

impl YtDlp {
    /// One run. `video_id` has been checked and `to` ends in .m4a: yt-dlp changes other endings.
    pub async fn fetch(&self, video_id: &str, to: &Path) -> Result<(), FetchError> {
        let mut command = Command::new(&self.exe);
        command
            .args(["--ignore-config", "--no-playlist", "--no-part", "--force-overwrites", "--fixup", "never", "--quiet", "--no-warnings", "-f", "bestaudio[ext=m4a]", "-o"])
            .arg(to)
            .args(["--", &format!("https://music.youtube.com/watch?v={video_id}")])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        #[cfg(windows)]
        command.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
        let out = command.output().await.map_err(|e| FetchError::Extraction(format!("yt-dlp did not start: {e}")))?;
        if out.status.success() { Ok(()) } else { Err(why(&String::from_utf8_lossy(&out.stderr))) }
    }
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
    fn no_connection_is_told_apart_from_a_refusal() {
        assert_eq!(why("ERROR: [youtube] x: Failed to resolve 'www.youtube.com' ([Errno 11001] getaddrinfo failed)"), FetchError::Network);
        assert_eq!(why("ERROR: unable to download video data: HTTP Error 403: Forbidden\n"), FetchError::Extraction("unable to download video data: HTTP Error 403: Forbidden".into()));
    }
}
