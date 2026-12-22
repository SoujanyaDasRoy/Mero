# Import vectors

`spotify-embed.html` is a trimmed copy of the page Spotify serves at `open.spotify.com/embed/playlist/<id>` (a public
playlist, no sign-in). Rust (`windows-tauri/core/src/music/spotify.rs`) and Kotlin (`SpotifyEmbedTest.kt`) both parse it
and must agree: name `Today's Top Hits`, three tracks with their first artist, the rows with no title skipped, a row with
no artist kept. If Spotify changes the page, replace this file with a fresh trim and fix both parsers.
