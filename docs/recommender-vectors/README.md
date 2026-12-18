# Recommender vectors

The contract that keeps Mero's recommendations the same on Android and Windows
(spec: `docs/superpowers/specs/2026-12-18-recommendation-engine-v2.md`). Each file is
`{ "name": ..., "cases": [ { "in": {...}, "out": ... } ] }`. Two test suites read every file here:
`windows-tauri/core/tests/vectors.rs` and `app/src/test/java/com/mero/data/RecommenderVectorsTest.kt`.
A behaviour change edits the vector first; both apps must then pass it.
