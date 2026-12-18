//! Two kinds of finding things by what was typed: a pasted YouTube address, and quick search's own matching.

use super::fetch::is_video_id;

/// What a pasted YouTube address points at: a video, a playlist, or a video inside one.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct YouTubeLink {
    pub video_id: Option<String>,
    pub playlist_id: Option<String>,
}

const HOSTS: [&str; 10] = [
    "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "www.youtu.be", "youtube-nocookie.com", "www.youtube-nocookie.com",
    "soujanyadasroy.github.io", "meroapp.pages.dev", // Mero's own share links: /song/?v=ID and /s/ID
];

/// Reads whatever people paste (watch, share, Music, Shorts, embed and playlist links, with or without https://). None when it is
/// not a YouTube address, so ordinary text still searches.
pub fn parse_link(input: &str) -> Option<YouTubeLink> {
    let text = input.trim();
    if text.is_empty() || text.chars().any(char::is_whitespace) {
        return None;
    }
    // the app's own link for a song
    if let Some(id) = text.strip_prefix("mero://s/") {
        return is_video_id(id).then(|| YouTubeLink { video_id: Some(id.into()), playlist_id: None });
    }
    let url = reqwest::Url::parse(&if text.contains("://") { text.to_owned() } else { format!("https://{text}") }).ok()?;
    let host = url.host_str()?.to_lowercase();
    if !HOSTS.contains(&&*host) {
        return None;
    }
    let query = |key: &str| url.query_pairs().find(|(k, _)| k == key).map(|(_, v)| v.into_owned());
    let segments: Vec<&str> = url.path_segments().map(|s| s.filter(|p| !p.is_empty()).collect()).unwrap_or_default();
    let from_path = if host.ends_with("youtu.be") {
        segments.first().copied()
    } else if segments.len() >= 2 && ["shorts", "embed", "live", "v", "s"].contains(&segments[0]) {
        Some(segments[1])
    } else {
        None
    };
    let video_id = query("v").or(from_path.map(Into::into)).filter(|v| is_video_id(v));
    let playlist_id = query("list").filter(|l| !l.trim().is_empty());
    (video_id.is_some() || playlist_id.is_some()).then_some(YouTubeLink { video_id, playlist_id })
}

/// Quick search's matching: every word typed must appear, as the start of the whole title best, then at a word start, then anywhere,
/// then as letters in order ("lkd" finds "Liked songs"). 0 for no match; higher is better.
pub fn match_score(query: &str, title: &str, subtitle: Option<&str>) -> f64 {
    let q = query.trim().to_lowercase();
    if q.is_empty() {
        return 1.;
    }
    let t = title.to_lowercase();
    let all = subtitle.map_or(t.clone(), |s| format!("{t} {}", s.to_lowercase()));
    let words: Vec<&str> = q.split_whitespace().collect();
    if t.starts_with(&q) {
        return 100. - (t.chars().count() - q.chars().count()).min(50) as f64 * 0.1;
    }
    let word_start = |text: &str, w: &str| text.match_indices(w).any(|(i, _)| text[..i].chars().next_back().is_none_or(|c| !c.is_alphanumeric()));
    if words.iter().all(|w| word_start(&t, w)) {
        80.
    } else if words.iter().all(|w| word_start(&all, w)) {
        60.
    } else if words.iter().all(|w| all.contains(w)) {
        40.
    } else {
        let letters: Vec<char> = q.chars().filter(|c| !c.is_whitespace()).collect();
        let mut at = 0;
        for c in t.chars() {
            if at < letters.len() && c == letters[at] {
                at += 1;
            }
        }
        if at == letters.len() && letters.len() >= 2 { 20. } else { 0. }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ID: &str = "dQw4w9WgXcQ";

    fn video(id: &str) -> Option<YouTubeLink> {
        Some(YouTubeLink { video_id: Some(id.into()), playlist_id: None })
    }

    #[test]
    fn video_links_give_the_video() {
        for link in [
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc123", "https://youtu.be/dQw4w9WgXcQ?si=xyz&t=42",
            "youtu.be/dQw4w9WgXcQ", "https://youtube.com/shorts/dQw4w9WgXcQ", "https://www.youtube.com/embed/dQw4w9WgXcQ", "  https://meroapp.pages.dev/s/dQw4w9WgXcQ  ",
            "https://soujanyadasroy.github.io/song/?v=dQw4w9WgXcQ", "HTTPS://WWW.YOUTUBE.COM/watch?v=dQw4w9WgXcQ",
        ] {
            assert_eq!(parse_link(link), video(ID), "{link}");
        }
    }

    #[test]
    fn a_video_in_a_playlist_keeps_both_and_a_playlist_alone_works() {
        let both = parse_link("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ").unwrap();
        assert_eq!((both.video_id.as_deref(), both.playlist_id.as_deref()), (Some(ID), Some("RDAMVMdQw4w9WgXcQ")));
        assert_eq!(parse_link("https://www.youtube.com/playlist?list=PLabc123"), Some(YouTubeLink { video_id: None, playlist_id: Some("PLabc123".into()) }));
    }

    #[test]
    fn ordinary_text_is_not_a_link() {
        for text in ["tera mera rishta", "https://example.com/watch?v=dQw4w9WgXcQ", "https://www.youtube.com/", "https://www.youtube.com/watch?v=short", "", "youtube"] {
            assert_eq!(parse_link(text), None, "{text}");
        }
    }

    fn find(q: &str) -> Vec<&'static str> {
        let items = [("Play", Some("Resume the song")), ("Liked songs", Some("Playlist · 12 songs")), ("Road trip", Some("Playlist")), ("Late night drive", Some("Playlist")), ("Settings", None), ("Shuffle on", None), ("Tum Hi Ho", Some("Arijit Singh"))];
        let mut scored: Vec<(f64, usize, &str)> = items.iter().enumerate().map(|(i, (t, s))| (match_score(q, t, *s), i, *t)).filter(|x| x.0 > 0.).collect();
        scored.sort_by(|a, b| b.0.total_cmp(&a.0).then(a.1.cmp(&b.1)));
        scored.into_iter().map(|x| x.2).collect()
    }

    #[test]
    fn quick_search_matching() {
        assert_eq!(find("set")[0], "Settings");
        assert_eq!(find("night dri"), ["Late night drive"]);
        assert_eq!(find("arijit"), ["Tum Hi Ho"]);
        assert!(find("lkd").contains(&"Liked songs"));
        assert!(find("zzzz").is_empty());
        assert_eq!(find("")[..5], ["Play", "Liked songs", "Road trip", "Late night drive", "Settings"]);
        assert_eq!(find("  ROAD  ")[0], "Road trip");
    }

    #[test]
    fn mero_song_links_open_the_song() {
        assert_eq!(parse_link("mero://s/JGwWNGJdvx8").and_then(|l| l.video_id).as_deref(), Some("JGwWNGJdvx8"));
        assert_eq!(parse_link("mero://s/nope"), None);
    }
}
