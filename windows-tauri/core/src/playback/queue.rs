//! The songs to play and where we are in them. Everything played stays behind the current song, so Previous goes back through
//! what was actually heard, whether it came from a playlist, the library, search or radio (the same rule as the phone's
//! PlayHistory.kt). Shuffle changes the order of play, not the list.

use serde::{Deserialize, Serialize};

use crate::music::models::Song;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Repeat {
    #[default]
    Off,
    All,
    One,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Step {
    Moved,
    /// The same song, from its beginning.
    Restart,
    End,
}

/// How many already-played songs stay reachable with Previous.
pub const MAX_HISTORY: usize = 50;
/// Previous restarts the song instead of going back once it has played this long.
pub const RESTART_AFTER_MS: u64 = 3_000;

#[derive(Default)]
pub struct Queue {
    items: Vec<Song>,
    /// The order of play: places in `items`.
    order: Vec<usize>,
    /// Where we are in `order`; means nothing while it is empty.
    pos: usize,
    shuffle: bool,
    pub repeat: Repeat,
}

/// The queue for starting `context` at `start` while keeping what was `played` before it. Songs before the tapped one in a list
/// were never played and are left out; the song playing now counts as played, unless it is the one being tapped again.
fn with_history(mut played: Vec<Song>, context: &[Song], start: usize) -> (Vec<Song>, usize) {
    let from = start.min(context.len() - 1);
    while played.last().is_some_and(|s| s.id == context[from].id) {
        played.pop();
    }
    played.drain(..played.len().saturating_sub(MAX_HISTORY));
    let at = played.len();
    played.extend_from_slice(&context[from..]);
    (played, at)
}

impl Queue {
    pub fn items(&self) -> &[Song] {
        &self.items
    }

    /// The current song's place in `items`.
    pub fn index(&self) -> Option<usize> {
        self.order.get(self.pos).copied()
    }

    pub fn current(&self) -> Option<&Song> {
        self.index().map(|i| &self.items[i])
    }

    /// The song that plays after this one (for fetching it early), or None at the end.
    pub fn peek_next(&self) -> Option<&Song> {
        self.order.get(self.pos + 1).map(|&i| &self.items[i])
    }

    pub fn shuffle(&self) -> bool {
        self.shuffle
    }

    /// Starts `context` at `start`, keeping what was played unless shuffle is on.
    pub fn start(&mut self, context: &[Song], start: usize) {
        if context.is_empty() {
            return;
        }
        let played = match self.index() {
            Some(i) if !self.shuffle => self.items[..=i].to_vec(),
            _ => Vec::new(),
        };
        let (items, at) = with_history(played, context, start);
        self.items = items;
        self.reorder(at);
    }

    /// Puts a kept queue back, in list order.
    pub fn restore(&mut self, items: Vec<Song>, index: usize) {
        if index < items.len() {
            (self.items, self.shuffle) = (items, false);
            self.reorder(index);
        }
    }

    fn reorder(&mut self, current: usize) {
        self.order = (0..self.items.len()).collect();
        self.pos = current;
        if self.shuffle {
            self.order.remove(current);
            fastrand::shuffle(&mut self.order);
            self.order.insert(0, current);
            self.pos = 0;
        }
    }

    pub fn set_shuffle(&mut self, on: bool) {
        if on == self.shuffle {
            return;
        }
        let current = self.index();
        self.shuffle = on;
        if let Some(i) = current {
            self.reorder(i);
        }
    }

    /// The next song, or the same one again for repeat-one when a song ends by itself (`auto`).
    pub fn advance(&mut self, auto: bool) -> Step {
        match (self.index(), self.repeat) {
            (None, _) => return Step::End,
            (_, Repeat::One) if auto => return Step::Restart,
            _ if self.pos + 1 < self.order.len() => self.pos += 1,
            (_, Repeat::All) => self.pos = 0,
            _ => return Step::End,
        }
        Step::Moved
    }

    pub fn previous(&mut self, position_ms: u64) -> Step {
        if self.order.is_empty() || position_ms > RESTART_AFTER_MS {
            return Step::Restart;
        }
        match self.pos {
            0 if self.repeat == Repeat::All => self.pos = self.order.len() - 1,
            0 => return Step::Restart,
            _ => self.pos -= 1,
        }
        Step::Moved
    }

    pub fn jump_to(&mut self, item: usize) -> bool {
        let place = self.order.iter().position(|&i| i == item);
        self.pos = place.unwrap_or(self.pos);
        place.is_some()
    }

    /// Puts `song` right after the current one.
    pub fn play_next(&mut self, song: Song) {
        let (at, place) = self.index().map_or((0, 0), |i| (i + 1, self.pos + 1));
        self.items.insert(at, song);
        self.order.iter_mut().filter(|i| **i >= at).for_each(|i| *i += 1);
        self.order.insert(place, at);
    }

    /// Adds at the end without disturbing what is playing.
    pub fn add(&mut self, songs: impl IntoIterator<Item = Song>) {
        self.items.extend(songs);
        self.order.extend(self.order.len()..self.items.len());
    }

    /// Drops everything still to come; what plays and what was heard stay.
    pub fn clear_upcoming(&mut self) {
        while let Some(&item) = self.order.get(self.pos + 1) {
            self.remove(item);
        }
    }

    /// Removes one; true when it was the current song (whatever is now current should play).
    pub fn remove(&mut self, item: usize) -> bool {
        let Some(place) = self.order.iter().position(|&i| i == item) else { return false };
        let was_current = place == self.pos;
        self.items.remove(item);
        self.order.remove(place);
        self.order.iter_mut().filter(|i| **i > item).for_each(|i| *i -= 1);
        if place < self.pos {
            self.pos -= 1;
        }
        self.pos = self.pos.min(self.order.len().saturating_sub(1));
        was_current
    }

    /// Moves one in the list; what is current stays current.
    pub fn move_item(&mut self, from: usize, to: usize) {
        if from == to || from.max(to) >= self.items.len() {
            return;
        }
        let moved = self.items.remove(from);
        self.items.insert(to, moved);
        for i in &mut self.order {
            *i = match *i {
                i if i == from => to,
                i if from < i && i <= to => i - 1,
                i if to <= i && i < from => i + 1,
                i => i,
            };
        }
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashSet;

    use super::*;

    fn songs(ids: &str) -> Vec<Song> {
        let song = |id: &str| Song { id: id.into(), title: id.into(), artist: "A".into(), album: String::new(), duration_sec: 100, thumbnail_url: None };
        ids.split_whitespace().map(song).collect()
    }

    fn ids(songs: &[Song]) -> String {
        songs.iter().map(|s| &*s.id).collect::<Vec<_>>().join(" ")
    }

    fn playing(context: &str, start: usize) -> Queue {
        let mut q = Queue::default();
        q.start(&songs(context), start);
        q
    }

    fn now(q: &Queue) -> &str {
        &q.current().unwrap().id
    }

    fn history(played: &str, context: &str, start: usize) -> (String, usize) {
        let (items, at) = with_history(songs(played), &songs(context), start);
        (ids(&items), at)
    }

    #[test]
    fn what_was_played_stays_before_the_new_songs() {
        assert_eq!(history("a b", "x y z", 0), ("a b x y z".into(), 2));
    }

    #[test]
    fn songs_before_the_tapped_one_in_a_list_were_not_played() {
        assert_eq!(history("a", "w x y", 1), ("a x y".into(), 1));
    }

    #[test]
    fn nothing_played_yet_plays_the_list_from_the_tapped_song() {
        assert_eq!(history("", "w x", 1), ("x".into(), 0));
    }

    #[test]
    fn tapping_the_song_that_is_playing_does_not_put_it_in_the_past_twice() {
        assert_eq!(history("a x", "x y", 0), ("a x y".into(), 1));
    }

    #[test]
    fn the_past_keeps_only_the_newest_songs() {
        let played: Vec<String> = (1..=80).map(|i| format!("p{i}")).collect();
        let (items, at) = with_history(songs(&played.join(" ")), &songs("x"), 0);
        assert_eq!((at, &*items[0].id, &*items[MAX_HISTORY - 1].id), (MAX_HISTORY, "p31", "p80"));
    }

    #[test]
    fn a_start_outside_the_list_is_clamped() {
        assert_eq!(history("a", "x y", 9), ("a y".into(), 1));
    }

    #[test]
    fn previous_goes_back_through_everything_played_from_anywhere() {
        let mut q = playing("p1 p2 p3", 0); // from a playlist
        q.advance(false);
        q.start(&songs("l1 l2"), 1); // then tapped in the library: l1 is skipped, p1 and p2 stay behind
        assert_eq!(now(&q), "l2");
        assert_eq!((q.previous(0), now(&q)), (Step::Moved, "p2"));
        assert_eq!((q.previous(0), now(&q)), (Step::Moved, "p1"));
        assert_eq!((q.previous(0), now(&q)), (Step::Restart, "p1")); // nothing before it
    }

    #[test]
    fn previous_after_three_seconds_restarts_the_song() {
        let mut q = playing("a b", 0);
        q.advance(false);
        assert_eq!((q.previous(3_001), now(&q)), (Step::Restart, "b"));
    }

    #[test]
    fn next_walks_on_and_ends_at_the_end_unless_repeating_all() {
        let mut q = playing("a b", 0);
        assert_eq!(q.advance(false), Step::Moved);
        assert_eq!((q.advance(false), now(&q)), (Step::End, "b"));
        q.repeat = Repeat::All;
        assert_eq!((q.advance(false), now(&q)), (Step::Moved, "a"));
    }

    #[test]
    fn repeat_one_replays_when_a_song_ends_but_next_still_moves_on() {
        let mut q = playing("a b", 0);
        q.repeat = Repeat::One;
        assert_eq!((q.advance(true), now(&q)), (Step::Restart, "a"));
        assert_eq!((q.advance(false), now(&q)), (Step::Moved, "b"));
    }

    #[test]
    fn shuffle_keeps_the_current_song_first_and_visits_every_song_once() {
        let mut q = playing("a b c d e f", 0);
        q.advance(false);
        q.set_shuffle(true);
        let mut seen = vec![now(&q).to_owned()];
        assert_eq!(seen[0], "b");
        while q.advance(false) == Step::Moved {
            seen.push(now(&q).to_owned());
        }
        assert_eq!((seen.len(), seen.iter().collect::<HashSet<_>>().len()), (6, 6));
    }

    #[test]
    fn turning_shuffle_off_restores_the_order_around_the_current_song() {
        let mut q = playing("a b c d", 0);
        q.set_shuffle(true);
        q.advance(false);
        let current = now(&q).to_owned();
        q.set_shuffle(false);
        assert_eq!((now(&q), &*ids(q.items())), (&*current, "a b c d"));
        assert_eq!(q.index(), q.items().iter().position(|s| s.id == current));
    }

    #[test]
    fn starting_with_shuffle_on_keeps_no_history() {
        let mut q = playing("a b", 0);
        q.advance(false);
        q.set_shuffle(true);
        q.start(&songs("x y z"), 0);
        assert_eq!(q.items().len(), 3); // no a, b: a shuffled order would deal them out again as upcoming
    }

    #[test]
    fn play_next_goes_right_after_the_current_song() {
        for shuffled in [false, true] {
            let mut q = playing("a b c", 0);
            q.set_shuffle(shuffled);
            q.play_next(songs("n").remove(0));
            assert_eq!(ids(q.items()), "a n b c");
            assert_eq!(q.peek_next().unwrap().id, "n");
            q.advance(false);
            assert_eq!(now(&q), "n");
        }
    }

    #[test]
    fn add_appends_without_disturbing_what_plays() {
        let mut q = playing("a b", 1);
        q.add(songs("x y"));
        assert_eq!((now(&q), &*ids(q.items())), ("b", "b x y"));
    }

    #[test]
    fn an_empty_queue_takes_songs_and_has_one_ready() {
        let mut q = Queue::default();
        assert_eq!((q.advance(true), q.previous(0), q.current()), (Step::End, Step::Restart, None));
        q.add(songs("x y"));
        assert_eq!(now(&q), "x");
    }

    #[test]
    fn removing_the_current_song_moves_to_the_next_and_the_last_empties_the_queue() {
        let mut q = playing("a b c", 0);
        q.advance(false);
        assert!(q.remove(1));
        assert_eq!(now(&q), "c");
        assert!(!q.remove(0)); // not the current one
        assert_eq!(now(&q), "c");
        assert!(q.remove(0));
        assert_eq!(q.current(), None);
        assert!(!q.remove(0));
    }

    #[test]
    fn clearing_keeps_the_song_playing_and_the_past() {
        for shuffled in [false, true] {
            let mut q = playing("a b c d", 0);
            q.advance(false);
            q.set_shuffle(shuffled);
            let current = now(&q).to_owned();
            q.clear_upcoming();
            assert_eq!(now(&q), current);
            assert_eq!(q.peek_next(), None);
            assert_eq!(q.items().len(), if shuffled { 1 } else { 2 });
        }
    }

    #[test]
    fn moving_a_song_keeps_the_current_song_current() {
        let mut q = playing("a b c d", 0);
        q.advance(false);
        q.move_item(3, 0); // d to the front
        assert_eq!((&*ids(q.items()), now(&q), q.index()), ("d a b c", "b", Some(2)));
        q.move_item(0, 3); // and back
        assert_eq!((&*ids(q.items()), now(&q), q.index()), ("a b c d", "b", Some(1)));
    }

    #[test]
    fn a_kept_queue_comes_back_on_its_song_and_previous_still_walks_back() {
        let mut q = Queue::default();
        q.restore(songs("a b c"), 1);
        assert_eq!(now(&q), "b");
        assert_eq!((q.previous(0), now(&q)), (Step::Moved, "a"));
    }

    #[test]
    fn jump_to_plays_that_song() {
        let mut q = playing("a b c", 0);
        assert!(q.jump_to(2));
        assert_eq!(now(&q), "c");
        assert!(!q.jump_to(7));
        assert_eq!(now(&q), "c");
    }
}
