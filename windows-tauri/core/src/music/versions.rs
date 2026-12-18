//! One version per song (spec v2): "Kesariya", "Kesariya (Lyrics)" and "Kesariya (Slowed + Reverb)" are one song. Same rules
//! as the phone's Versions.kt; docs/recommender-vectors/versions.json holds both to them.

use super::models::Song;

/// Word sequences that mark an upload as another version of the same song, not a different song.
const TAGS: [&[&str]; 16] = [
    &["lyrics"], &["lyric"], &["lyrical"], &["official"], &["audio"], &["video"], &["visualizer"], &["visualiser"],
    &["slowed"], &["reverb"], &["sped", "up"], &["remastered"], &["remaster"], &["live"], &["feat"], &["ft"],
];

fn words(text: &str) -> Vec<&str> {
    text.split(|c: char| !c.is_alphanumeric()).filter(|w| !w.is_empty()).collect()
}

/// True when a bracketed or dashed part is only about the upload (lyrics, live, a feature credit...).
fn is_tag(part: &str) -> bool {
    let w = words(part);
    TAGS.iter().any(|tag| w.windows(tag.len()).any(|win| win == *tag))
}

/// The song's artist key, a newline, and its title without version tags, lowercased.
pub fn version_key(s: &Song) -> String {
    format!("{}\n{}", s.artist_key(), normalise_title(&s.title))
}

pub fn normalise_title(title: &str) -> String {
    let lower = title.to_lowercase();
    // bracketed parts that are tags go
    let mut kept = String::new();
    let mut rest = lower.as_str();
    while let Some(open) = rest.find(['(', '[']) {
        let close_char = if rest[open..].starts_with('(') { ')' } else { ']' };
        let Some(len) = rest[open..].find(close_char) else { break };
        let inside = &rest[open + 1..open + len];
        kept.push_str(&rest[..open]);
        if !is_tag(inside) {
            kept.push_str(&rest[open..=open + len]);
        }
        rest = &rest[open + len + 1..];
    }
    kept.push_str(rest);
    // dashed parts that are tags go; the first part always stays
    let mut parts = kept.split(" - ");
    let mut out = parts.next().unwrap_or_default().to_owned();
    for p in parts.filter(|p| !is_tag(p)) {
        out.push_str(" - ");
        out.push_str(p);
    }
    // a bare credit runs to the end: "song ft. someone"
    for credit in [" feat. ", " feat ", " ft. ", " ft "] {
        if let Some(at) = out.find(credit) {
            out.truncate(at);
        }
    }
    let collapsed = out.split_whitespace().collect::<Vec<_>>().join(" ");
    let clean = collapsed.trim_matches(|c: char| c == '-' || c == '|' || c == ':' || c.is_whitespace()).to_owned();
    if clean.is_empty() { lower.split_whitespace().collect::<Vec<_>>().join(" ") } else { clean }
}
