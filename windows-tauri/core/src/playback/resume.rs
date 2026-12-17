//! What was playing when Mero closed: the queue, the song and how far into it. Songs travel whole, because one from search may never
//! have been saved in the library. Kept as one setting, in the C# app's shape; never a stream address (spec §6).

use serde_json::{Value, json};

use super::queue::Queue;
use crate::music::models::Song;

pub const KEY: &str = "resume";
const MAX_ITEMS: usize = 200;

#[derive(Debug, Clone, PartialEq)]
pub struct Resume {
    pub songs: Vec<Song>,
    pub index: usize,
    pub position_ms: u64,
}

impl Resume {
    /// The queue around the current song, cut to 200; None when nothing is queued.
    pub fn of(queue: &Queue, position_ms: u64) -> Option<Self> {
        let (items, index) = (queue.items(), queue.index()?);
        let from = index.saturating_sub(MAX_ITEMS / 4).min(items.len().saturating_sub(MAX_ITEMS));
        Some(Self { songs: items[from..].iter().take(MAX_ITEMS).cloned().collect(), index: index - from, position_ms })
    }

    pub fn to_json(&self) -> String {
        let row = |s: &Song| json!([s.id, s.title, s.artist, s.album, s.duration_sec, s.thumbnail_url]);
        json!({ "i": self.index, "p": self.position_ms, "s": self.songs.iter().map(row).collect::<Vec<_>>() }).to_string()
    }

    /// None for anything unreadable or empty: a damaged setting is simply nothing to resume.
    pub fn from_json(text: &str) -> Option<Self> {
        let v: Value = serde_json::from_str(text).ok()?;
        let row = |r: &Value| {
            let text = |n: usize| r[n].as_str().map(str::to_owned);
            Some(Song { id: text(0)?, title: text(1)?, artist: text(2)?, album: text(3)?, duration_sec: r[4].as_u64()? as u32, thumbnail_url: text(5) })
        };
        let songs: Vec<Song> = v["s"].as_array()?.iter().map(row).collect::<Option<_>>()?;
        let index = v["i"].as_u64()? as usize;
        (index < songs.len()).then_some(Self { songs, index, position_ms: v["p"].as_u64()? })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(i: usize) -> Song {
        Song { id: format!("id{i}"), title: format!("Title {i}"), artist: "Artist".into(), album: "Album".into(), duration_sec: 100, thumbnail_url: (i % 2 == 1).then(|| format!("https://x/{i}")) }
    }

    fn songs(n: usize) -> Vec<Song> {
        (0..n).map(song).collect()
    }

    #[test]
    fn queue_and_position_survive_being_written_down() {
        let mut q = Queue::default();
        assert_eq!(Resume::of(&q, 0), None);
        q.start(&songs(3), 1);
        let back = Resume::from_json(&Resume::of(&q, 42_000).unwrap().to_json()).unwrap();
        assert_eq!(back, Resume { songs: vec![song(1), song(2)], index: 0, position_ms: 42_000 }); // what was before the tapped song was never played
    }

    #[test]
    fn a_long_queue_is_cut_around_the_current_song() {
        let mut q = Queue::default();
        q.start(&songs(1000), 0);
        for at in [0, 500, 999] {
            q.jump_to(at);
            let r = Resume::of(&q, 0).unwrap();
            assert_eq!((r.songs.len(), &*r.songs[r.index].id), (MAX_ITEMS, &*format!("id{at}")));
        }
    }

    #[test]
    fn unreadable_or_out_of_range_is_nothing_to_resume() {
        for text in ["", "not json", "{}", r#"{"s":[],"i":0,"p":0}"#, r#"{"s":[["a","t","ar","al",1,null]],"i":5,"p":0}"#, r#"{"s":[["a"]],"i":0,"p":0}"#] {
            assert_eq!(Resume::from_json(text), None, "{text}");
        }
    }
}
