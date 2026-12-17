//! Lyrics from LRCLIB (anonymous, free): the exact lookup first, then a search by each credited artist and by title alone.
//! Synced beats plain. Same approach as the phone's LyricsRepository.

use std::{
    cmp::Ordering,
    collections::HashMap,
    sync::{LazyLock, Mutex},
    time::Duration,
};

use regex_lite::Regex;
use reqwest::{Client, Url};
use serde::{Deserialize, Serialize};

use super::models::Song;

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LyricLine {
    pub at_ms: u64,
    pub text: String,
}

/// No lines means no lyrics.
#[derive(Debug, Clone, Default, PartialEq, Serialize)]
pub struct Lyrics {
    pub lines: Vec<LyricLine>,
    pub synced: bool,
    pub source: &'static str,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Record {
    duration: Option<f64>,
    plain_lyrics: Option<String>,
    synced_lyrics: Option<String>,
}

fn filled(s: &Option<String>) -> Option<&str> {
    s.as_deref().filter(|s| !s.trim().is_empty())
}

pub struct LyricsClient {
    http: Client,
    known: Mutex<HashMap<String, Lyrics>>,
}

impl Default for LyricsClient {
    fn default() -> Self {
        // LRCLIB asks clients to identify themselves
        let http = Client::builder().user_agent("Mero (https://github.com/SoujanyaDasRoy/Mero)").timeout(Duration::from_secs(10)).build();
        Self { http: http.expect("an HTTP client"), known: Default::default() }
    }
}

impl LyricsClient {
    /// Empty when there are none. An error is "could not ask", which is not the same thing and is not remembered.
    pub async fn for_song(&self, song: &Song) -> Result<Lyrics, reqwest::Error> {
        let known = self.known.lock().unwrap().get(&song.id).cloned();
        match known {
            Some(l) => Ok(l),
            None => Ok(self.remember(song, self.find(song).await?)),
        }
    }

    /// "Wrong lyrics?": look again with words the person typed.
    pub async fn search(&self, song: &Song, query: &str) -> Result<Lyrics, reqwest::Error> {
        let found = self.ask(&[("q", query)]).await?;
        Ok(self.remember(song, pick_best(&found, song.duration_sec, false).and_then(to_lyrics).unwrap_or_default()))
    }

    fn remember(&self, song: &Song, lyrics: Lyrics) -> Lyrics {
        if !lyrics.lines.is_empty() {
            self.known.lock().unwrap().insert(song.id.clone(), lyrics.clone());
        }
        lyrics
    }

    async fn find(&self, song: &Song) -> Result<Lyrics, reqwest::Error> {
        let title = clean_title(&song.title);
        let artists: Vec<&str> = song.artist.split([',', '&']).map(str::trim).filter(|a| !a.is_empty()).collect();
        let mut plain = match self.exact(&title, artists.first().copied().unwrap_or(""), song.duration_sec).await?.as_ref().and_then(to_lyrics) {
            Some(l) if l.synced => return Ok(l),
            other => other,
        };
        let by_artist = artists.iter().map(|a| vec![("track_name", &*title), ("artist_name", *a)]);
        for query in by_artist.chain([vec![("q", &*title)]]) {
            match pick_best(&self.ask(&query).await?, song.duration_sec, true).and_then(to_lyrics) {
                Some(l) if l.synced => return Ok(l),
                found => plain = plain.or(found),
            }
        }
        Ok(plain.unwrap_or_default())
    }

    async fn exact(&self, title: &str, artist: &str, duration_sec: u32) -> Result<Option<Record>, reqwest::Error> {
        let mut url = Url::parse_with_params("https://lrclib.net/api/get", [("track_name", title), ("artist_name", artist)]).expect("a fixed address");
        if duration_sec > 0 {
            url.query_pairs_mut().append_pair("duration", &duration_sec.to_string());
        }
        let answer = self.http.get(url).send().await?;
        if answer.status().is_success() { answer.json().await.map(Some) } else { Ok(None) }
    }

    async fn ask(&self, query: &[(&str, &str)]) -> Result<Vec<Record>, reqwest::Error> {
        let url = Url::parse_with_params("https://lrclib.net/api/search", query).expect("a fixed address");
        let answer = self.http.get(url).send().await?;
        if answer.status().is_success() { answer.json().await } else { Ok(Vec::new()) }
    }
}

fn to_lyrics(r: &Record) -> Option<Lyrics> {
    let synced = filled(&r.synced_lyrics).map(parse_lrc).filter(|l| !l.is_empty());
    let is_synced = synced.is_some();
    let lines = synced.or_else(|| filled(&r.plain_lyrics).map(plain_lines))?;
    Some(Lyrics { lines, synced: is_synced, source: "LRCLIB" })
}

/// `[00:12.34] words` to (12340, "words"), to the millisecond; handles a line sung twice and the [offset:] tag.
fn parse_lrc(raw: &str) -> Vec<LyricLine> {
    static STAMP: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]").unwrap());
    static OFFSET: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\[offset:\s*([+-]?\d+)\s*\]").unwrap());
    let offset: i64 = OFFSET.captures(raw).and_then(|c| c[1].parse().ok()).unwrap_or(0);
    let mut lines = Vec::new();
    for line in raw.lines() {
        let Some(last) = STAMP.find_iter(line).last() else { continue };
        let text = line[last.end()..].trim();
        if text.is_empty() {
            continue;
        }
        for c in STAMP.captures_iter(line) {
            let n = |i: usize| c.get(i).map_or(0, |m| m.as_str().parse::<i64>().unwrap_or(0));
            let fraction = n(3) * c.get(3).map_or(1, |m| [100, 10, 1][m.as_str().len() - 1]);
            let at = n(1) * 60_000 + n(2) * 1_000 + fraction - offset; // a positive offset means earlier
            lines.push(LyricLine { at_ms: at.max(0) as u64, text: text.to_owned() });
        }
    }
    lines.sort_by_key(|l| l.at_ms);
    lines
}

fn plain_lines(text: &str) -> Vec<LyricLine> {
    text.lines().map(str::trim).filter(|l| !l.is_empty()).map(|l| LyricLine { at_ms: 0, text: l.to_owned() }).collect()
}

/// The title a lyrics site files a song under: asides in brackets go, and anything after " - " or " | ".
fn clean_title(title: &str) -> String {
    static BRACKETS: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"\([^)]*\)|\[[^\]]*\]").unwrap());
    static FEATURING: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\s(feat|ft)\.?\s.*$").unwrap());
    let bare = BRACKETS.replace_all(title, "");
    let bare = bare.split(" - ").next().unwrap_or("").split(" | ").next().unwrap_or("");
    let bare = FEATURING.replace(bare, "").trim().to_owned();
    if bare.is_empty() { title.trim().to_owned() } else { bare }
}

/// Synced over plain, then the closest duration; strict drops anything more than ten seconds off.
fn pick_best(records: &[Record], duration_sec: u32, strict: bool) -> Option<&Record> {
    let off = |r: &Record| if duration_sec == 0 { 0. } else { r.duration.map_or(0., |d| (d - duration_sec as f64).abs()) };
    let rank = |r: &Record| (filled(&r.synced_lyrics).is_none(), off(r));
    records.iter()
        .filter(|r| filled(&r.synced_lyrics).or(filled(&r.plain_lyrics)).is_some())
        .filter(|r| !strict || off(r) <= 10.)
        .min_by(|a, b| rank(a).partial_cmp(&rank(b)).unwrap_or(Ordering::Equal))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn lrc(raw: &str) -> Vec<(u64, String)> {
        parse_lrc(raw).into_iter().map(|l| (l.at_ms, l.text)).collect()
    }

    fn record(duration: f64, plain: Option<&str>, synced: Option<&str>) -> Record {
        Record { duration: Some(duration), plain_lyrics: plain.map(Into::into), synced_lyrics: synced.map(Into::into) }
    }

    #[test]
    fn lrc_keeps_the_fraction_to_the_millisecond() {
        assert_eq!(lrc("[00:12.34] first\n[01:05.5] second\n[02:00] third"), [(12_340, "first".into()), (65_500, "second".into()), (120_000, "third".into())]);
    }

    #[test]
    fn a_line_sung_twice_appears_twice_in_order() {
        assert_eq!(lrc("[00:30.00][01:30.00] chorus\n[00:10.00] verse"), [(10_000, "verse".into()), (30_000, "chorus".into()), (90_000, "chorus".into())]);
    }

    #[test]
    fn offset_shifts_every_line_and_never_goes_negative() {
        assert_eq!(lrc("[offset:500]\n[00:00.20] a\n[00:02.00] b"), [(0, "a".into()), (1_500, "b".into())]);
    }

    #[test]
    fn blank_and_untimed_lines_are_skipped_and_hindi_survives() {
        assert_eq!(lrc("[ar:Someone]\n[00:01.00]\n[00:02.00] तेरा-मेरा रिश्ता पुराना"), [(2_000, "तेरा-मेरा रिश्ता पुराना".into())]);
    }

    #[test]
    fn clean_title_strips_asides() {
        for (input, expected) in [
            ("Kesariya (From \"Brahmastra\")", "Kesariya"),
            ("Song [Official Video]", "Song"),
            ("Song - Remastered 2011", "Song"),
            ("Song | Lyrical", "Song"),
            ("Song feat. Someone", "Song"),
            ("(Only Brackets)", "(Only Brackets)"),
        ] {
            assert_eq!(clean_title(input), expected);
        }
    }

    #[test]
    fn best_prefers_synced_then_the_closest_duration() {
        let all = [record(200., Some("words"), None), record(210., None, Some("[00:01.00] x")), record(201., None, Some("[00:01.00] x"))];
        assert_eq!(pick_best(&all, 200, false), Some(&all[2]));
    }

    #[test]
    fn strict_duration_drops_covers_and_remixes() {
        assert_eq!(pick_best(&[record(260., None, Some("[00:01.00] x"))], 200, true), None);
    }

    #[test]
    fn records_with_no_words_are_ignored() {
        assert_eq!(pick_best(&[record(200., Some(" "), None)], 200, false), None);
    }
}
