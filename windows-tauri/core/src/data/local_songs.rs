//! "On this PC": audio files played in place. A local song's id is made from its path, so it is the same song after a re-add; it
//! never leaves this computer (not synced, not counted in taste, no download, no radio).

use std::{fs, path::{Path, PathBuf}};

use sha1::{Digest, Sha1};

const PREFIX: &str = "local-";
/// No WMA: nothing here can decode it.
pub const EXTENSIONS: [&str; 8] = ["mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "mp4"];

pub fn is_local(id: &str) -> bool {
    id.starts_with(PREFIX)
}

/// A file on this PC or a podcast episode: nothing to ask YouTube about, and nothing the phone could find by this id.
pub fn is_not_youtube(id: &str) -> bool {
    is_local(id) || crate::music::podcast::is_episode(id)
}

pub fn is_audio_file(path: &Path) -> bool {
    path.extension().and_then(|e| e.to_str()).is_some_and(|e| EXTENSIONS.iter().any(|x| x.eq_ignore_ascii_case(e)))
}

/// The whole path, however it was given.
pub fn full(path: &Path) -> PathBuf {
    std::path::absolute(path).unwrap_or_else(|_| path.into())
}

/// The same id the C# app gave this file, so songs added there keep their likes and places in playlists.
pub fn id_for(path: &Path) -> String {
    // .NET lowers one character to one character; Rust may give several (İ), and then the character stays as it is.
    let lower = |c: char| {
        let mut l = c.to_lowercase();
        if l.len() == 1 { l.next().unwrap_or(c) } else { c }
    };
    let path: String = full(path).to_string_lossy().chars().map(lower).collect();
    let hash = Sha1::digest(path.as_bytes());
    PREFIX.to_owned() + &hash[..8].iter().map(|b| format!("{b:02x}")).collect::<String>()
}

/// Audio files in a folder and everything under it, in name order. Folders that may not be read are passed over.
pub fn audio_files_in(folder: &Path) -> Vec<PathBuf> {
    let (mut found, mut folders) = (Vec::new(), vec![folder.to_owned()]);
    while let Some(folder) = folders.pop() {
        for entry in fs::read_dir(folder).into_iter().flatten().flatten() {
            match entry.file_type() {
                Ok(t) if t.is_dir() => folders.push(entry.path()), // a link to a folder is not followed, so there are no loops
                Ok(t) if t.is_file() && is_audio_file(&entry.path()) => found.push(entry.path()),
                _ => {}
            }
        }
    }
    found.sort_by_key(|p| p.to_string_lossy().to_lowercase());
    found
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::data::library::{Library, tests::ids};

    #[test]
    fn the_same_file_is_the_same_song_whatever_the_case_of_its_path() {
        let a = id_for(Path::new(r"C:\Music\Song.mp3"));
        assert_eq!(a, id_for(Path::new(r"c:\music\song.MP3")));
        assert_ne!(a, id_for(Path::new(r"C:\Music\Other.mp3")));
        assert!(is_local(&a) && !is_local("dQw4w9WgXcQ"));
    }

    /// The ids were printed by the C# app's LocalSongs.IdFor.
    #[test]
    fn ids_equal_the_csharp_ones() {
        for (path, id) in [
            (r"C:\Music\Tum Hi Ho.mp3", "local-bb056ddc76e9b5cf"),
            (r"D:\गाने\तेरा मेरा.mp3", "local-0ae261c9aa6e4e36"),
            (r"C:\Music\ÉTÉ İstanbul ΣΑΣ.flac", "local-3f84442e1ed6f558"),
        ] {
            assert_eq!(id_for(Path::new(path)), id, "{path}");
        }
    }

    #[test]
    fn adding_twice_keeps_one_song_and_removing_forgets_it_everywhere() {
        let l = Library::in_memory().unwrap();
        let file = Path::new(r"C:\Music\a.mp3");
        let s = l.add_local(file, "First", "Me", "Album", 100).unwrap();
        l.add_local(file, "Renamed", "Me", "Album", 100).unwrap();
        assert_eq!(l.local().unwrap().iter().map(|s| &*s.title).collect::<Vec<_>>(), ["Renamed"]);
        assert_eq!(l.source_path(&s.id).unwrap().as_deref(), file.to_str());
        let p = l.create_playlist("P", &[]).unwrap();
        l.add_to_playlist(&p, &s).unwrap();
        assert_eq!(ids(&l.playlist_songs(&p).unwrap()), [&*s.id]);
        l.remove_local(&s.id).unwrap();
        assert!(l.local().unwrap().is_empty() && l.playlist_songs(&p).unwrap().is_empty());
    }

    #[test]
    fn only_audio_files_are_found_in_a_folder_and_those_under_it() {
        let dir = tempfile::tempdir().unwrap();
        fs::create_dir(dir.path().join("sub")).unwrap();
        for f in ["b.MP3", "a.flac", "notes.txt", "cover.jpg", "sub/c.m4a"] {
            fs::write(dir.path().join(f), "x").unwrap();
        }
        let names: Vec<String> = audio_files_in(dir.path()).iter().map(|p| p.file_name().unwrap().to_string_lossy().into_owned()).collect();
        assert_eq!(names, ["a.flac", "b.MP3", "c.m4a"]);
    }
}

/// The first thing on a command line that Mero can open: a `mero://` link, or a music or playlist file that is there.
pub fn to_open(args: impl IntoIterator<Item = String>) -> Option<String> {
    args.into_iter().skip(1).find(|a| {
        let path = Path::new(a);
        a.starts_with("mero://") || path.is_file() && (is_audio_file(path) || path.extension().is_some_and(|e| e.eq_ignore_ascii_case(super::playlist_file::EXTENSION)))
    })
}

#[cfg(test)]
mod opening {
    use super::*;

    #[test]
    fn a_command_line_opens_links_music_and_playlists_and_nothing_else() {
        let dir = std::env::temp_dir().join(format!("mero-open-{:x}", fastrand::u64(..)));
        std::fs::create_dir_all(&dir).unwrap();
        let at = |name: &str| dir.join(name).to_string_lossy().into_owned();
        for name in ["a.MP3", "b.mero", "c.exe"] {
            std::fs::write(at(name), b"x").unwrap();
        }
        let line = |rest: &[String]| to_open(std::iter::once(at("a.MP3")).chain(rest.iter().cloned()));
        assert_eq!(line(&[]), None, "the program's own name is not a request");
        assert_eq!(line(&["--flag".into(), at("c.exe"), at("gone.mp3"), at("a.MP3")]), Some(at("a.MP3")));
        assert_eq!(line(&[at("b.mero")]), Some(at("b.mero")));
        assert_eq!(line(&["mero://p/abc".into()]), Some("mero://p/abc".into()));
        std::fs::remove_dir_all(dir).unwrap();
    }
}
