//! The shared recommender vectors (docs/recommender-vectors): the same files the Android tests read.

use std::path::PathBuf;

use std::collections::HashMap;

use mero_core::{
    data::library::Play,
    music::{models::Song, radio::clusters, recommender::{Taste, artists_missing, faded_skips, nope_affinity, pick_seeds, play_weight, rerank, seeds_by_weight, session_of, together, weigh, weigh_kept}, versions::version_key},
};
use serde_json::Value;

fn folder() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../docs/recommender-vectors")
}

fn close(a: f64, b: f64) -> bool {
    (a - b).abs() < 1e-6
}

fn plays(i: &Value) -> Vec<Play> {
    i["plays"].as_array().unwrap().iter().map(|p| Play {
        track_id: p["track_id"].as_str().unwrap().into(),
        artist_key: p["artist_key"].as_str().unwrap().into(),
        started_at_ms: p["started_at_ms"].as_i64().unwrap(),
        listened_ms: p["listened_ms"].as_i64().unwrap(),
        duration_ms: p["duration_ms"].as_i64().unwrap(),
        origin: p["origin"].as_str().unwrap().into(),
        restarted: p["restarted"].as_bool().unwrap(),
        device: None,
    }).collect()
}

fn same(got: &HashMap<String, f64>, want: &Value) -> bool {
    let want = want.as_object().unwrap();
    want.len() == got.len() && want.iter().all(|(k, v)| got.get(k).is_some_and(|g| close(*g, v.as_f64().unwrap())))
}

fn numbers(v: &Value) -> HashMap<String, f64> {
    v.as_object().unwrap().iter().map(|(k, v)| (k.clone(), v.as_f64().unwrap())).collect()
}

fn words(v: &Value) -> Vec<String> {
    v.as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_owned()).collect()
}

fn check(name: &str, case: &Value) -> Result<(), String> {
    let (i, out) = (&case["in"], &case["out"]);
    match name {
        "play-weight" => {
            let got = play_weight(i["origin"].as_str().unwrap(), i["listened_ms"].as_i64().unwrap(), i["duration_ms"].as_i64().unwrap(), i["restarted"].as_bool().unwrap(), i["age_days"].as_f64().unwrap(), i["half_life_days"].as_f64().unwrap_or(30.));
            if close(got, out.as_f64().unwrap()) { Ok(()) } else { Err(format!("got {got}")) }
        }
        "taste" => {
            let plays = plays(i);
            let likes: Vec<(String, String)> = i["likes"].as_array().unwrap().iter().map(|l| (l["id"].as_str().unwrap().into(), l["artist_key"].as_str().unwrap().into())).collect();
            let (songs, artists) = weigh(&plays, &likes, i["now"].as_i64().unwrap(), 30.);
            if !same(&songs, &out["song_weight"]) {
                return Err(format!("song weights {songs:?}"));
            }
            if !same(&artists, &out["artist_affinity"]) {
                return Err(format!("artist affinity {artists:?}"));
            }
            let mut known: HashMap<String, Song> = HashMap::new();
            for (id, artist) in plays.iter().map(|p| (p.track_id.clone(), p.artist_key.clone())).chain(likes.iter().cloned()) {
                known.insert(id.clone(), Song { id: id.clone(), title: id, artist, album: String::new(), duration_sec: 200, thumbnail_url: None });
            }
            let seeds: Vec<String> = seeds_by_weight(&songs, &known, i["limit"].as_u64().unwrap() as usize).into_iter().map(|s| s.song.id).collect();
            let want: Vec<String> = out["seeds"].as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_owned()).collect();
            if seeds == want { Ok(()) } else { Err(format!("seeds {seeds:?}")) }
        }
        "versions" => {
            let song = Song { id: "x".into(), title: i["title"].as_str().unwrap().into(), artist: i["artist"].as_str().unwrap().into(), album: String::new(), duration_sec: 0, thumbnail_url: None };
            let got = version_key(&song);
            if got == out.as_str().unwrap() { Ok(()) } else { Err(format!("got {got:?}")) }
        }
        "seeds" => {
            let now = i["now"].as_i64().unwrap();
            let song = |v: &Value| Song { id: v["id"].as_str().unwrap().into(), title: "t".into(), artist: v["artist"].as_str().unwrap().into(), album: String::new(), duration_sec: 200, thumbnail_url: None };
            let mut taste = Taste::default();
            for v in i["songs"].as_array().unwrap() {
                let s = song(v);
                taste.song_weight.insert(s.id.clone(), v["weight"].as_f64().unwrap());
                if let Some(d) = v["days_ago"].as_i64() {
                    taste.last_played_at.insert(s.id.clone(), now - d * 86_400_000);
                }
                taste.known.insert(s.id.clone(), s);
            }
            taste.seeds = seeds_by_weight(&taste.song_weight, &taste.known, 6);
            taste.session = i["session"].as_array().unwrap().iter().map(song).collect();
            let got: Vec<(f64, String)> = pick_seeds(&taste, &taste.session, now).into_iter().map(|(w, s)| (w, s.id)).collect();
            let want: Vec<(f64, String)> = out.as_array().unwrap().iter().map(|p| (p[0].as_f64().unwrap(), p[1].as_str().unwrap().to_owned())).collect();
            if got.len() == want.len() && got.iter().zip(&want).all(|(a, b)| close(a.0, b.0) && a.1 == b.1) { Ok(()) } else { Err(format!("got {got:?}")) }
        }
        "artists-missing" => {
            let affinity: HashMap<String, f64> = i["affinity"].as_object().unwrap().iter().map(|(k, v)| (k.clone(), v.as_f64().unwrap())).collect();
            let present: std::collections::HashSet<String> = i["radio_artists"].as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_owned()).collect();
            let got = artists_missing(&affinity, &present, i["n"].as_u64().unwrap() as usize);
            let want: Vec<String> = out.as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_owned()).collect();
            if got == want { Ok(()) } else { Err(format!("got {got:?}")) }
        }
        "rerank" => {
            let scored: Vec<(Song, f64)> = i["scored"].as_array().unwrap().iter().map(|v| (Song { id: v["id"].as_str().unwrap().into(), title: "t".into(), artist: v["artist"].as_str().unwrap().into(), album: String::new(), duration_sec: 200, thumbnail_url: None }, v["score"].as_f64().unwrap())).collect();
            let known: std::collections::HashSet<String> = i["known"].as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_owned()).collect();
            let got: Vec<String> = rerank(&scored, &known, i["len"].as_u64().unwrap() as usize).into_iter().map(|s| s.id).collect();
            let want: Vec<String> = out.as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_owned()).collect();
            if got == want { Ok(()) } else { Err(format!("got {got:?}")) }
        }
        "clusters" => {
            let radios: Vec<(Song, Vec<Song>)> = i["radios"].as_array().unwrap().iter().map(|v| {
                let song = |id: &str, artist: &str| Song { id: id.into(), title: "t".into(), artist: artist.into(), album: String::new(), duration_sec: 200, thumbnail_url: None };
                (song(v["seed"]["id"].as_str().unwrap(), v["seed"]["artist"].as_str().unwrap()), v["radio"].as_array().unwrap().iter().map(|r| song(r.as_str().unwrap(), "r")).collect())
            }).collect();
            let got: Vec<Vec<String>> = clusters(&radios).into_iter().map(|g| g.into_iter().map(|s| s.id).collect()).collect();
            let want: Vec<Vec<String>> = out.as_array().unwrap().iter().map(|g| g.as_array().unwrap().iter().map(|v| v.as_str().unwrap().to_owned()).collect()).collect();
            if got == want { Ok(()) } else { Err(format!("got {got:?}")) }
        }
        "nope" => {
            let mut affinity: HashMap<String, f64> = i["affinity"].as_object().unwrap().iter().map(|(k, v)| (k.clone(), v.as_f64().unwrap())).collect();
            let nopes: Vec<(String, String)> = i["nopes"].as_array().unwrap().iter().map(|n| (n["id"].as_str().unwrap().into(), n["artist"].as_str().unwrap().into())).collect();
            nope_affinity(&mut affinity, &nopes);
            let want = out.as_object().unwrap();
            if want.len() == affinity.len() && want.iter().all(|(k, v)| affinity.get(k).is_some_and(|a| close(*a, v.as_f64().unwrap()))) { Ok(()) } else { Err(format!("got {affinity:?}")) }
        }
        "skip-decay" => {
            let (songs, artists) = faded_skips(&plays(i), i["now"].as_i64().unwrap());
            if same(&songs, &out["songs"]) && same(&artists, &out["artists"]) { Ok(()) } else { Err(format!("got {songs:?} {artists:?}")) }
        }
        "session" => {
            let got = session_of(&plays(i), i["now"].as_i64().unwrap());
            if got == words(out) { Ok(()) } else { Err(format!("got {got:?}")) }
        }
        "together" => {
            let lists: Vec<Vec<String>> = i["playlists"].as_array().unwrap().iter().map(words).collect();
            let got = together(i["of"].as_str().unwrap(), &plays(i), &lists, i["now"].as_i64().unwrap());
            if same(&got, out) { Ok(()) } else { Err(format!("got {got:?}")) }
        }
        "kept" => {
            let (mut songs, mut artists) = (numbers(&i["song_weight"]), numbers(&i["artist_affinity"]));
            let kept: Vec<(String, String)> = i["kept"].as_array().unwrap().iter().map(|k| (k["id"].as_str().unwrap().into(), k["artist_key"].as_str().unwrap().into())).collect();
            weigh_kept(&mut songs, &mut artists, &kept);
            if same(&songs, &out["song_weight"]) && same(&artists, &out["artist_affinity"]) { Ok(()) } else { Err(format!("got {songs:?} {artists:?}")) }
        }
        other => Err(format!("no checker for {other}")),
    }
}

#[test]
fn all_files_pass() {
    let mut failures = Vec::new();
    let mut files: Vec<_> = std::fs::read_dir(folder()).unwrap().filter_map(|e| e.ok().map(|e| e.path())).filter(|p| p.extension().is_some_and(|e| e == "json")).collect();
    files.sort();
    assert!(!files.is_empty());
    for file in files {
        let v: Value = serde_json::from_str(&std::fs::read_to_string(&file).unwrap()).unwrap();
        let name = v["name"].as_str().unwrap();
        for (n, case) in v["cases"].as_array().unwrap().iter().enumerate() {
            if let Err(why) = check(name, case) {
                failures.push(format!("{name} #{n} ({}): {why}", case["note"].as_str().unwrap_or("")));
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
}
