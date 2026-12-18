//! The shared recommender vectors (docs/recommender-vectors): the same files the Android tests read.

use std::path::PathBuf;

use std::collections::HashMap;

use mero_core::{
    data::library::Play,
    music::{models::Song, recommender::{play_weight, seeds_by_weight, weigh}, versions::version_key},
};
use serde_json::Value;

fn folder() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../docs/recommender-vectors")
}

fn close(a: f64, b: f64) -> bool {
    (a - b).abs() < 1e-6
}

fn check(name: &str, case: &Value) -> Result<(), String> {
    let (i, out) = (&case["in"], &case["out"]);
    match name {
        "play-weight" => {
            let got = play_weight(i["origin"].as_str().unwrap(), i["listened_ms"].as_i64().unwrap(), i["duration_ms"].as_i64().unwrap(), i["restarted"].as_bool().unwrap(), i["age_days"].as_f64().unwrap());
            if close(got, out.as_f64().unwrap()) { Ok(()) } else { Err(format!("got {got}")) }
        }
        "taste" => {
            let plays: Vec<Play> = i["plays"].as_array().unwrap().iter().map(|p| Play {
                track_id: p["track_id"].as_str().unwrap().into(),
                artist_key: p["artist_key"].as_str().unwrap().into(),
                started_at_ms: p["started_at_ms"].as_i64().unwrap(),
                listened_ms: p["listened_ms"].as_i64().unwrap(),
                duration_ms: p["duration_ms"].as_i64().unwrap(),
                origin: p["origin"].as_str().unwrap().into(),
                restarted: p["restarted"].as_bool().unwrap(),
                device: None,
            }).collect();
            let likes: Vec<(String, String)> = i["likes"].as_array().unwrap().iter().map(|l| (l["id"].as_str().unwrap().into(), l["artist_key"].as_str().unwrap().into())).collect();
            let (songs, artists) = weigh(&plays, &likes, i["now"].as_i64().unwrap());
            let same = |got: &HashMap<String, f64>, want: &Value| want.as_object().unwrap().len() == got.len() && want.as_object().unwrap().iter().all(|(k, v)| got.get(k).is_some_and(|g| close(*g, v.as_f64().unwrap())));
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
