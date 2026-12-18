# Third-party components in Mero for Windows

Mero itself is GPL-3.0 (see `LICENSE`). The Windows app (`windows-tauri/`) is built from these; each keeps its own licence.
Notices that must travel with the app are in `windows-tauri/THIRD-PARTY-NOTICES.md`.

| Component | Licence | Used for |
|---|---|---|
| [Tauri](https://github.com/tauri-apps/tauri) and its dialog plugin | MIT or Apache-2.0 | the window, tray and file pickers |
| [Symphonia](https://github.com/pdeljanov/Symphonia) | MPL-2.0 (unmodified) | decoding AAC, MP3, FLAC, Vorbis, WAV |
| [symphonia-adapter-libopus](https://crates.io/crates/symphonia-adapter-libopus), bundling libopus | MIT or Apache-2.0; libopus BSD-3-Clause | decoding Opus |
| [cpal](https://github.com/RustAudio/cpal) | Apache-2.0 | sound output (WASAPI) |
| [rusqlite](https://github.com/rusqlite/rusqlite), bundling SQLite | MIT; SQLite public domain | the local library |
| [reqwest](https://github.com/seanmonstar/reqwest), [tokio](https://tokio.rs), [serde](https://serde.rs) | MIT or Apache-2.0; tokio MIT | network, async, JSON |
| [RustCrypto](https://github.com/RustCrypto) aes-gcm, hmac, pbkdf2, p256, sha1, sha2 | MIT or Apache-2.0 | Mero ID encryption |
| [lofty](https://github.com/Serial-ATA/lofty-rs) | MIT or Apache-2.0 | tags of music files on this PC |
| [image](https://github.com/image-rs/image) | MIT or Apache-2.0 | playlist covers |
| [qrcode](https://github.com/kennytm/qrcode-rust) | MIT or Apache-2.0 | the "Log in with your phone" code |
| [souvlaki](https://github.com/Sinono3/souvlaki) | MIT | media keys and the Windows media overlay |
| [windows-rs](https://github.com/microsoft/windows-rs), [webview2-com](https://github.com/wravery/webview2-rs) | MIT or Apache-2.0 | Windows APIs |
| [React](https://react.dev), [Zustand](https://github.com/pmndrs/zustand), [Radix UI](https://www.radix-ui.com), [TanStack Virtual](https://tanstack.com/virtual), [Sonner](https://sonner.emilkowal.ski) | MIT | the interface |
| [Phosphor Icons](https://phosphoricons.com) | MIT | icons |
| [Inter](https://rsms.me/inter/) | SIL OFL 1.1 | typeface |
| [yt-dlp](https://github.com/yt-dlp/yt-dlp) (fetched on first need, not shipped) | Unlicense; the Windows build includes GPLv3+ parts | fallback when YouTube refuses Mero's own request |
