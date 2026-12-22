//! Reads YouTube Music's answers into Mero's own types. Everything here is pure: JSON in, values out, and a missing piece is
//! an empty value rather than an error, because YouTube leaves pieces out all the time.

use serde_json::Value;

use super::models::*;

const PAGE_TYPE: &str = "/browseEndpoint/browseEndpointContextSupportedConfigs/browseEndpointContextMusicConfig/pageType";

fn at<'a>(v: &'a Value, path: &str) -> &'a Value {
    v.pointer(path).unwrap_or(&Value::Null)
}

fn string(v: &Value, path: &str) -> Option<String> {
    at(v, path).as_str().map(str::to_owned)
}

fn items<'a>(v: &'a Value, path: &str) -> std::slice::Iter<'a, Value> {
    at(v, path).as_array().map_or(&[][..], Vec::as_slice).iter()
}

/// The text of a "runs" holder: {"runs":[{"text":"a"},{"text":"b"}]} gives "ab".
fn text(v: &Value, path: &str) -> String {
    items(at(v, path), "/runs").filter_map(|r| r["text"].as_str()).collect()
}

fn run_text(run: &Value) -> &str {
    run["text"].as_str().unwrap_or("")
}

/// Every node stored under `key` anywhere below this one, in document order.
fn find<'a>(node: &'a Value, key: &str) -> Vec<&'a Value> {
    fn walk<'a>(node: &'a Value, key: &str, out: &mut Vec<&'a Value>) {
        match node {
            Value::Object(o) => o.iter().for_each(|(k, v)| {
                if k == key && !v.is_null() {
                    out.push(v);
                }
                walk(v, key, out);
            }),
            Value::Array(a) => a.iter().for_each(|v| walk(v, key, out)),
            _ => {}
        }
    }
    let mut out = Vec::new();
    walk(node, key, &mut out);
    out
}

/// The biggest picture in a {"thumbnails":[…]} holder.
fn best_thumbnail(v: &Value, path: &str) -> Option<String> {
    items(at(v, path), "/thumbnails").next_back().and_then(|t| string(t, "/url"))
}

/// "4:30" or "1:02:03" to seconds; None for anything else.
pub fn clock_seconds(text: &str) -> Option<u32> {
    let parts: Vec<&str> = text.trim().split(':').collect();
    let digits = |p: &&str| !p.is_empty() && p.bytes().all(|b| b.is_ascii_digit());
    if !(2..=3).contains(&parts.len()) || !parts.iter().all(digits) || parts[1..].iter().any(|p| p.len() != 2) {
        return None;
    }
    parts.iter().try_fold(0u32, |total, p| total.checked_mul(60)?.checked_add(p.parse().ok()?))
}

pub fn clock(seconds: u32) -> String {
    let (h, m, s) = (seconds / 3600, seconds % 3600 / 60, seconds % 60);
    if h > 0 { format!("{h}:{m:02}:{s:02}") } else { format!("{m}:{s:02}") }
}

/// Runs that say something, without the bullets between them.
fn words<'a>(runs: impl Iterator<Item = &'a Value>) -> impl Iterator<Item = &'a str> {
    runs.map(run_text).filter(|t| !matches!(t.trim(), "" | "•"))
}

/// Who and which album, from the runs under a title.
fn credits(runs: &[&Value]) -> (Option<String>, Option<String>) {
    let page = |r: &Value| string(r, &format!("/navigationEndpoint{PAGE_TYPE}"));
    let is_artist = |r: &&&Value| matches!(page(r).as_deref(), Some("MUSIC_PAGE_TYPE_ARTIST" | "MUSIC_PAGE_TYPE_USER_CHANNEL"));
    let artists: Vec<&str> = runs.iter().filter(is_artist).map(|r| run_text(r)).collect();
    let album = runs.iter().find(|r| page(r).as_deref() == Some("MUSIC_PAGE_TYPE_ALBUM")).map(|r| run_text(r).to_owned());
    ((!artists.is_empty()).then(|| artists.join(", ")), album)
}

fn first_plain(runs: &[&Value]) -> String {
    words(runs.iter().copied()).find(|t| clock_seconds(t).is_none()).unwrap_or("").to_owned()
}

/// What an album or artist page knows about its rows that the rows leave out.
#[derive(Default)]
struct Around<'a> {
    artist: Option<&'a str>,
    album: Option<&'a str>,
    thumbnail: Option<&'a str>,
}

/// A list row that is a song (search, album, playlist, an artist's top songs). None if it has no video id.
fn song_from_row(row: &Value, around: &Around) -> Option<Song> {
    let id = string(row, "/playlistItemData/videoId").or_else(|| find(row, "watchEndpoint").iter().find_map(|w| string(w, "/videoId")))?;
    let mut columns = items(row, "/flexColumns").map(|c| at(c, "/musicResponsiveListItemFlexColumnRenderer/text"));
    let title = text(columns.next()?, "");
    let meta: Vec<&Value> = columns.flat_map(|c| items(c, "/runs")).collect();
    let (artist, album) = credits(&meta);
    let length = clock_seconds(&text(row, "/fixedColumns/0/musicResponsiveListItemFixedColumnRenderer/text"))
        .or_else(|| meta.iter().rev().find_map(|r| clock_seconds(run_text(r))));
    Some(Song {
        id,
        title,
        artist: artist.or(around.artist.map(Into::into)).unwrap_or_else(|| first_plain(&meta)),
        album: album.or(around.album.map(Into::into)).unwrap_or_default(),
        duration_sec: length.unwrap_or(0),
        thumbnail_url: best_thumbnail(row, "/thumbnail/musicThumbnailRenderer/thumbnail").or(around.thumbnail.map(Into::into)),
    })
}

/// A row of a radio or up-next queue.
fn song_from_panel(panel: &Value) -> Option<Song> {
    let by: Vec<&Value> = items(panel, "/longBylineText/runs").collect();
    let (artist, album) = credits(&by);
    Some(Song {
        id: string(panel, "/videoId")?,
        title: text(panel, "/title"),
        artist: artist.unwrap_or_else(|| first_plain(&by)),
        album: album.unwrap_or_default(),
        duration_sec: clock_seconds(&text(panel, "/lengthText")).unwrap_or(0),
        thumbnail_url: best_thumbnail(panel, "/thumbnail"),
    })
}

/// A playlist's browse id is its id with "VL" in front.
pub fn playlist_id(browse_id: &str) -> &str {
    browse_id.strip_prefix("VL").unwrap_or(browse_id)
}

pub fn search_results(answer: &Value, kind: ItemKind) -> Vec<SearchItem> {
    search_page(answer, kind).items
}

/// A first page of results (rows under a shelf) or a later one (under a shelf continuation), with the token for the page after it.
pub fn search_page(answer: &Value, kind: ItemKind) -> SearchPage {
    let shelves = [find(answer, "musicShelfRenderer"), find(answer, "musicShelfContinuation")].concat();
    let rows = shelves.iter().flat_map(|s| items(s, "/contents")).filter_map(|c| c.get("musicResponsiveListItemRenderer"));
    let items = rows.filter_map(|row| item_from_row(row, kind)).collect();
    let continuation = shelves.iter().find_map(|s| string(s, "/continuations/0/nextContinuationData/continuation").filter(|t| !t.is_empty()))
        .or_else(|| find(answer, "continuationItemRenderer").iter().find_map(|n| string(n, "/continuationEndpoint/continuationCommand/token")));
    SearchPage { items, continuation }
}

fn item_from_row(row: &Value, kind: ItemKind) -> Option<SearchItem> {
    if kind == ItemKind::Song {
        let s = song_from_row(row, &Around::default())?;
        let subtitle = if s.duration_sec > 0 { format!("{} · {}", s.artist, clock(s.duration_sec)) } else { s.artist.clone() };
        return Some(SearchItem { kind, id: s.id.clone(), title: s.title.clone(), subtitle, thumbnail_url: s.thumbnail_url.clone(), song: Some(s) });
    }
    let browse_id = string(row, "/navigationEndpoint/browseEndpoint/browseId")?;
    let mut columns = items(row, "/flexColumns").map(|c| at(c, "/musicResponsiveListItemFlexColumnRenderer/text"));
    let title = text(columns.next()?, "");
    let mut parts: Vec<&str> = words(columns.flat_map(|c| items(c, "/runs"))).collect();
    // The first part names the kind; the screen already knows it.
    if matches!(parts.first(), Some(&("Album" | "Artist" | "Playlist" | "Single" | "EP"))) {
        parts.remove(0);
    }
    Some(SearchItem {
        kind,
        id: playlist_id(&browse_id).into(),
        title,
        subtitle: parts.join(" · "),
        thumbnail_url: best_thumbnail(row, "/thumbnail/musicThumbnailRenderer/thumbnail"),
        song: None,
    })
}

pub fn suggestions(answer: &Value) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for t in find(answer, "searchSuggestionRenderer").iter().map(|s| text(s, "/suggestion")) {
        if !t.is_empty() && !out.contains(&t) {
            out.push(t);
        }
    }
    out
}

pub fn radio(answer: &Value) -> RadioPage {
    let panels = [find(answer, "playlistPanelRenderer"), find(answer, "playlistPanelContinuation")].concat();
    let panel = panels.first().copied().unwrap_or(&Value::Null);
    let row = |c: &'_ Value| {
        let wrapped = "/playlistPanelVideoWrapperRenderer/primaryRenderer/playlistPanelVideoRenderer";
        c.get("playlistPanelVideoRenderer").or_else(|| c.pointer(wrapped)).and_then(song_from_panel)
    };
    RadioPage { songs: items(panel, "/contents").filter_map(row).collect(), continuation: string(panel, "/continuations/0/nextRadioContinuationData/continuation") }
}

pub fn artist(id: &str, answer: &Value) -> ArtistPage {
    let header = answer.pointer("/header/musicImmersiveHeaderRenderer").unwrap_or_else(|| at(answer, "/header/musicVisualHeaderRenderer"));
    let some = |s: String| (!s.is_empty()).then_some(s);
    let name = text(header, "/title");
    let thumbnail_url = best_thumbnail(header, "/thumbnail/musicThumbnailRenderer/thumbnail");
    let around = Around { artist: Some(&name), thumbnail: thumbnail_url.as_deref(), ..Default::default() };
    let sections = || items(answer, "/contents/singleColumnBrowseResultsRenderer/tabs/0/tabRenderer/content/sectionListRenderer/contents");
    let row = |c: &Value| song_from_row(c.get("musicResponsiveListItemRenderer").unwrap_or(c), &around);
    let top_songs = sections().flat_map(|s| items(s, "/musicShelfRenderer/contents")).filter_map(row).collect();
    ArtistPage {
        id: id.into(),
        top_songs,
        shelves: sections().filter_map(|s| s.get("musicCarouselShelfRenderer")).filter_map(shelf).collect(),
        description: some(text(header, "/description")),
        subscribers: some(text(header, "/subscriptionButton/subscribeButtonRenderer/subscriberCountText")),
        thumbnail_url,
        name,
    }
}

fn shelf(carousel: &Value) -> Option<Shelf> {
    let title = text(carousel, "/header/musicCarouselShelfBasicHeaderRenderer/title");
    let items: Vec<SearchItem> = items(carousel, "/contents").filter_map(card).collect();
    (!title.is_empty() && !items.is_empty()).then_some(Shelf { title, items })
}

/// A card in a shelf (album, single, playlist, artist, video). A video with no album page opens as a song.
fn card(node: &Value) -> Option<SearchItem> {
    let r = node.get("musicTwoRowItemRenderer")?;
    let title = text(r, "/title");
    let subtitle = words(items(r, "/subtitle/runs")).collect::<Vec<_>>().join(" · ");
    let thumbnail_url = best_thumbnail(r, "/thumbnailRenderer/musicThumbnailRenderer/thumbnail");
    if let Some(id) = string(r, "/navigationEndpoint/watchEndpoint/videoId") {
        let song = Song { id: id.clone(), title: title.clone(), artist: subtitle.clone(), album: String::new(), duration_sec: 0, thumbnail_url: thumbnail_url.clone() };
        return Some(SearchItem { kind: ItemKind::Song, id, title, subtitle, thumbnail_url, song: Some(song) });
    }
    let kind = match string(r, &format!("/navigationEndpoint{PAGE_TYPE}"))?.as_str() {
        "MUSIC_PAGE_TYPE_ARTIST" => ItemKind::Artist,
        "MUSIC_PAGE_TYPE_ALBUM" => ItemKind::Album,
        "MUSIC_PAGE_TYPE_PLAYLIST" => ItemKind::Playlist,
        _ => return None,
    };
    let browse_id = string(r, "/navigationEndpoint/browseEndpoint/browseId")?;
    Some(SearchItem { kind, id: playlist_id(&browse_id).into(), title, subtitle, thumbnail_url, song: None })
}

pub fn collection(id: &str, answer: &Value) -> CollectionPage {
    let headers = [find(answer, "musicResponsiveHeaderRenderer"), find(answer, "musicDetailHeaderRenderer")].concat();
    let header = headers.first().copied().unwrap_or(&Value::Null);
    let title = text(header, "/title");
    let thumbnail_url = best_thumbnail(header, "/thumbnail/musicThumbnailRenderer/thumbnail");
    let artist = text(header, "/straplineTextOne");
    let subtitle = words(items(header, "/subtitle/runs")).collect::<Vec<_>>().join(" · ");
    let shelves = find(answer, "musicShelfRenderer");
    let is_album = !shelves.is_empty() && text(header, "/subtitle").starts_with("Album");
    let around = Around { artist: (!artist.is_empty()).then_some(&artist), album: is_album.then_some(&title), thumbnail: thumbnail_url.as_deref() };
    let shelves = [shelves, find(answer, "musicPlaylistShelfRenderer")].concat();
    let rows = shelves.into_iter().flat_map(|s| items(s, "/contents")).filter_map(|c| c.get("musicResponsiveListItemRenderer"));
    CollectionPage {
        id: id.into(),
        songs: rows.filter_map(|r| song_from_row(r, &around)).collect(),
        subtitle: if artist.is_empty() { subtitle } else { format!("{artist} · {subtitle}") },
        title,
        thumbnail_url,
    }
}

/// The token for the rest of a long playlist, from its first page or a later one; None when that was the last. It is the
/// playlist shelf's own token, never the page's (that one loads "related" shelves).
pub fn playlist_continuation(answer: &Value) -> Option<String> {
    let shelves = [find(answer, "musicPlaylistShelfRenderer"), find(answer, "musicPlaylistShelfContinuation"), find(answer, "musicShelfContinuation")].concat();
    let token = |n: &Value| string(n, "/continuationEndpoint/continuationCommand/token").filter(|t| !t.is_empty());
    if shelves.is_empty() {
        return find(answer, "continuationItemRenderer").into_iter().find_map(token);
    }
    shelves.iter().find_map(|s| string(s, "/continuations/0/nextContinuationData/continuation").filter(|t| !t.is_empty()).or_else(|| find(s, "continuationItemRenderer").into_iter().find_map(token)))
}

/// The songs on a later page of a long playlist.
pub fn playlist_more(answer: &Value) -> Vec<Song> {
    find(answer, "musicResponsiveListItemRenderer").into_iter().filter_map(|r| song_from_row(r, &Around::default())).collect()
}

pub fn home(answer: &Value) -> Vec<Shelf> {
    find(answer, "musicCarouselShelfRenderer").into_iter().filter_map(shelf).collect()
}

/// The token that fetches the next page of Home shelves, or None on the last page.
pub fn home_continuation(answer: &Value) -> Option<String> {
    find(answer, "nextContinuationData").iter().filter_map(|n| string(n, "/continuation")).find(|c| !c.is_empty())
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;

    fn fixture(name: &str) -> Value {
        serde_json::from_slice(&std::fs::read(format!("{}/tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR"))).unwrap()).unwrap()
    }

    #[test]
    fn song_search_gives_songs_with_artist_album_and_duration() {
        let found = search_results(&fixture("search-songs.json"), ItemKind::Song);
        let first = found[0].song.as_ref().unwrap();
        assert_eq!((&*first.id, &*first.title, &*first.artist, &*first.album), ("9qnqYL0eNNI", "Yellow", "Coldplay", "Parachutes"));
        assert!((260..=280).contains(&first.duration_sec));
        assert!(first.thumbnail_url.as_ref().unwrap().starts_with("https://"));
        assert!(found.iter().all(|i| !i.title.is_empty()));
        assert_eq!(found[0].subtitle, format!("Coldplay · {}", clock(first.duration_sec)));
    }

    #[test]
    fn search_pages_hand_over_a_token_and_later_pages_give_more_rows() {
        let fix = fixture("search-songs.json");
        // a first page names where its next page is
        let first = json!({ "contents": { "sectionListRenderer": { "contents": [{ "musicShelfRenderer": { "contents": [], "continuations": [{ "nextContinuationData": { "continuation": "MORE1" } }] } }] } } });
        assert_eq!(search_page(&first, ItemKind::Song).continuation.as_deref(), Some("MORE1"));
        // a later page keeps its rows under musicShelfContinuation; the last one has no token
        let shelf = find(&fix, "musicShelfRenderer")[0].clone();
        let later = json!({ "continuationContents": { "musicShelfContinuation": { "contents": shelf["contents"], "continuations": [{ "nextContinuationData": { "continuation": "MORE2" } }] } } });
        let page = search_page(&later, ItemKind::Song);
        assert!(!page.items.is_empty());
        assert_eq!(page.items, search_results(&json!({ "musicShelfRenderer": shelf }), ItemKind::Song));
        assert_eq!(page.continuation.as_deref(), Some("MORE2"));
        let last = json!({ "continuationContents": { "musicShelfContinuation": { "contents": [] } } });
        assert_eq!(search_page(&last, ItemKind::Song).continuation, None);
        // the newer shape: a continuation item at the end of the rows
        let newer = json!({ "contents": [{ "continuationItemRenderer": { "continuationEndpoint": { "continuationCommand": { "token": "MORE3" } } } }] });
        assert_eq!(search_page(&newer, ItemKind::Song).continuation.as_deref(), Some("MORE3"));
    }

    #[test]
    fn radio_gives_playable_songs_and_a_continuation() {
        let r = radio(&fixture("next-radio.json"));
        assert!(r.songs.len() >= 5 && r.continuation.is_some());
        let s = r.songs.iter().find(|s| s.id == "gm-Y9idMMQ4").unwrap();
        assert_eq!((&*s.title, &*s.artist, &*s.album, s.duration_sec), ("The Scientist", "Coldplay", "A Rush of Blood to the Head", 310));
    }

    #[test]
    fn artist_page_has_name_top_songs_and_shelves() {
        let a = artist("UCIaFw5VBEK8qaW6nRpx_qnw", &fixture("browse-artist.json"));
        assert_eq!(a.name, "Coldplay");
        assert!(a.description.unwrap().contains("British rock band"));
        assert!(!a.top_songs.is_empty() && a.top_songs.iter().all(|s| s.artist.contains("Coldplay")));
        let albums = a.shelves.iter().find(|s| s.title == "Albums").unwrap();
        assert!(albums.items.iter().all(|i| i.kind == ItemKind::Album));
        assert!(albums.items[0].id.starts_with("MPREb_"));
    }

    #[test]
    fn album_tracks_carry_the_album_artist_and_title() {
        let a = collection("MPREb_oBucXyijinj", &fixture("browse-album.json"));
        assert_eq!(a.title, "Parachutes");
        assert!(a.subtitle.contains("Coldplay"));
        assert!(!a.songs.is_empty() && a.songs.iter().all(|s| s.artist == "Coldplay" && s.album == "Parachutes" && s.duration_sec > 0));
        assert!(a.songs.iter().any(|s| s.id == "yWeuUwpEQfs" && s.title == "Don't Panic" && s.duration_sec == 137));
    }

    #[test]
    fn playlist_page_has_its_songs_in_order() {
        let p = collection("RDCLAK5uy_mvVkrLZoWvAImblfAn-BPxrIYPP6r18tQ", &fixture("browse-playlist.json"));
        assert_eq!(p.title, "Presenting Coldplay");
        assert_eq!((&*p.songs[1].title, &*p.songs[1].id, p.songs[1].duration_sec), ("Let Somebody Go (Lyric Video)", "EptPhiK_q0E", 242));
    }

    #[test]
    fn home_finds_the_token_for_the_next_page() {
        let page = json!({ "continuationContents": { "sectionListContinuation": { "contents": [], "continuations": [{ "nextContinuationData": { "continuation": "TOKEN1" } }] } } });
        assert_eq!(home_continuation(&page).as_deref(), Some("TOKEN1"));
        assert_eq!(home_continuation(&json!({})), None);
    }

    #[test]
    fn home_gives_titled_shelves_of_openable_items() {
        let h = home(&fixture("browse-home.json"));
        assert!(h.iter().any(|s| s.title == "Trending community playlists"));
        assert!(h.iter().flat_map(|s| &s.items).all(|i| !i.id.is_empty()));
    }

    #[test]
    fn suggestions_are_the_queries_without_markup() {
        assert!(suggestions(&fixture("suggestions.json")).contains(&"coldplay".into()));
    }

    #[test]
    fn small_readers() {
        assert_eq!((playlist_id("VLPL123"), playlist_id("MPREb_x")), ("PL123", "MPREb_x"));
        let clocks = ["4:30", "1:02:03", "0:09", "1:2", "Coldplay", "", "99999999999:00"];
        assert_eq!(clocks.map(clock_seconds), [Some(270), Some(3723), Some(9), None, None, None, None]);
        assert_eq!(artwork("https://yt3.googleusercontent.com/abc=w60-h60-l90-rj", 512), "https://yt3.googleusercontent.com/abc=w512-h512-l90-rj");
        assert_eq!(artwork("https://i.ytimg.com/vi/x/hqdefault.jpg", 512), "https://i.ytimg.com/vi/x/hqdefault.jpg");
    }

    fn row(id: &str) -> serde_json::Value {
        json!({ "musicResponsiveListItemRenderer": { "playlistItemData": { "videoId": id }, "flexColumns": [{ "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": format!("Song {id}") }] } } }] } })
    }

    #[test]
    fn a_long_playlist_says_where_the_rest_is_and_a_later_page_gives_its_songs() {
        // older shape: the token sits on the shelf
        let first = json!({ "contents": { "sectionListRenderer": { "contents": [{ "musicPlaylistShelfRenderer": { "contents": [row("a")], "continuations": [{ "nextContinuationData": { "continuation": "MORE1" } }] } }], "continuations": [{ "nextContinuationData": { "continuation": "RELATED" } }] } } });
        assert_eq!(playlist_continuation(&first).as_deref(), Some("MORE1"), "the shelf's token, not the page's");
        // newer shape: the token is the last row
        let first = json!({ "musicPlaylistShelfRenderer": { "contents": [row("a"), { "continuationItemRenderer": { "continuationEndpoint": { "continuationCommand": { "token": "MORE2" } } } }] } });
        assert_eq!(playlist_continuation(&first).as_deref(), Some("MORE2"));
        // a short playlist has none
        assert_eq!(playlist_continuation(&json!({ "musicPlaylistShelfRenderer": { "contents": [row("a")] } })), None);

        let later = json!({ "continuationContents": { "musicPlaylistShelfContinuation": { "contents": [row("b"), row("c")], "continuations": [{ "nextContinuationData": { "continuation": "MORE3" } }] } } });
        assert_eq!(playlist_more(&later).iter().map(|s| &*s.id).collect::<Vec<_>>(), ["b", "c"]);
        assert_eq!(playlist_continuation(&later).as_deref(), Some("MORE3"));
        let later = json!({ "onResponseReceivedActions": [{ "appendContinuationItemsAction": { "continuationItems": [row("d"), { "continuationItemRenderer": { "continuationEndpoint": { "continuationCommand": { "token": "MORE4" } } } }] } }] });
        assert_eq!(playlist_more(&later).iter().map(|s| &*s.id).collect::<Vec<_>>(), ["d"]);
        assert_eq!(playlist_continuation(&later).as_deref(), Some("MORE4"));
    }


    /// Real pages of a 555-song playlist, trimmed (docs/import-vectors); the phone's parser reads the same two files.
    #[test]
    fn a_real_long_playlist_pages_the_way_the_phone_reads_them() {
        let first: Value = serde_json::from_str(include_str!("../../../../docs/import-vectors/playlist-first.json")).unwrap();
        let next: Value = serde_json::from_str(include_str!("../../../../docs/import-vectors/playlist-next.json")).unwrap();
        let page = collection("PL6Lt9p1lIRZ311J9ZHuzkR5A3xesae2pk", &first);
        assert_eq!(page.title, "Alternative rock of the 2000s (2000-2009)");
        let got: Vec<(&str, &str, &str, u32)> = page.songs.iter().map(|s| (&*s.id, &*s.title, &*s.artist, s.duration_sec)).collect();
        assert_eq!(got, [("kXYiU_JCYtU", "Numb", "Linkin Park", 188), ("eVTXPUF4Oz4", "In the End", "Linkin Park", 219), ("3YxaaGgTQYM", "Bring Me To Life", "Evanescence", 254)]);
        assert!(playlist_continuation(&first).unwrap().starts_with("4qmFsgKHARIkVkxQTDZM"), "the shelf's token, not the related one");
        let more = playlist_more(&next);
        assert_eq!(more.iter().map(|s| (&*s.id, &*s.title, &*s.artist, s.duration_sec)).collect::<Vec<_>>(), [("8295rOMvtQI", "Wish You Were Here", "Incubus", 213), ("8k6C_3Q4S1o", "ฤดูร้อน", "Paradox", 233)]);
        assert!(playlist_continuation(&next).unwrap().starts_with("4qmFsgKFARIkVkxQTDZM"));
    }

}
