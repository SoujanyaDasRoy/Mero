//! The shared recommender vectors (docs/recommender-vectors): the same files the Android tests read.

use std::path::PathBuf;

use mero_core::music::recommender::play_weight;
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
