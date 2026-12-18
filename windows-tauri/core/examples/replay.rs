//! Scores the recommender against a library's own history (spec v2, "Measured first").
//!
//!     cargo run --example replay -- <copy of library.db> [--fetch] [--days 28]
//!
//! Always point it at a COPY of a library. `--fetch` adds YouTube radios for any seed not yet in the cached pool
//! (%TEMP%\mero-candidates.json); the pool is only ever added to, so runs stay comparable. Without it the run is offline.

use std::{collections::HashMap, path::PathBuf};

use mero_core::{
    data::library::Library,
    music::{
        evaluate::{CandidatePool, rank_current, replay, seeds_needed},
        innertube::InnerTube,
        radio::Radio,
    },
};

#[tokio::main]
async fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let Some(db) = args.first() else {
        eprintln!("usage: replay <copy of library.db> [--fetch] [--days N]");
        std::process::exit(2);
    };
    let days: u32 = args.iter().position(|a| a == "--days").and_then(|i| args.get(i + 1)?.parse().ok()).unwrap_or(28);
    let library = Library::open(&PathBuf::from(db)).expect("a library file");
    let pool_file = std::env::temp_dir().join("mero-candidates.json");
    let mut pool: CandidatePool = std::fs::read(&pool_file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_else(HashMap::new);

    if args.iter().any(|a| a == "--fetch") {
        let (yt, radio) = (InnerTube::new(std::env::var("MERO_REGION").unwrap_or_else(|_| "US".into())), Radio::default());
        let missing: Vec<_> = seeds_needed(&library, days).into_iter().filter(|s| !pool.contains_key(&s.id)).collect();
        eprintln!("fetching {} radios", missing.len());
        for seed in missing {
            match radio.similar(&yt, &seed.id).await {
                Ok(songs) => {
                    pool.insert(seed.id, songs);
                }
                Err(e) => eprintln!("  {}: {e:?}", seed.title),
            }
        }
        std::fs::write(&pool_file, serde_json::to_vec(&pool).unwrap()).expect("the pool saves");
    }

    let r = replay(&library, &pool, days, &rank_current);
    println!("days {}  chosen {}  hits {}  hit rate@50 {:.3}  auto-queue skip share {:.3}  pool {} radios", r.days, r.chosen, r.hits, r.hit_rate_at_50, r.auto_skip_share, pool.len());
}
