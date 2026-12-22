# Releasing Mero for Windows

The Windows app has its own release on GitHub: tag `windows`, marked **pre-release**. That is deliberate. The phone's
updater reads `releases/latest` and Obtainium takes the newest full release, and neither ignores a release with no APK
unless it is a pre-release. Never mark the Windows release "latest".

The app checks `https://github.com/SoujanyaDasRoy/Mero/releases/download/windows/latest.json`. It installs the file that
points to only if it is signed with the key whose public half is `pubkey` in `windows-tauri/src-tauri/tauri.conf.json`.

## The signing key

`~/.mero-release/updater.key` (private, no password) and `updater.key.pub`. **Back the private key up somewhere durable.**
Without it no installed Mero can be updated again: people would have to reinstall by hand. Never commit it.

## Each release

1. Bump `version` in `windows-tauri/src-tauri/tauri.conf.json` (it must go up, or nobody is offered it).
2. Build and sign (the private key goes in `TAURI_SIGNING_PRIVATE_KEY` as the file's text, not a path; a password is
   `TAURI_SIGNING_PRIVATE_KEY_PASSWORD`, empty here):

   ```bash
   cd windows-tauri && npm run build
   export CARGO_TARGET_DIR="$USERPROFILE/.cargo-target" TAURI_SIGNING_PRIVATE_KEY="$(cat ~/.mero-release/updater.key)" TAURI_SIGNING_PRIVATE_KEY_PASSWORD=""
   npx tauri build --bundles nsis
   ```

   Output: `$CARGO_TARGET_DIR/release/bundle/nsis/Mero_<version>_x64-setup.exe` and its `.sig`. If there is no `.sig`,
   sign by hand: `npx tauri signer sign -f ~/.mero-release/updater.key -p "" <the .exe>`.
3. Write `latest.json` next to them: `version`, `notes`, `pub_date` (UTC), and under `platforms."windows-x86_64"` the
   `signature` (the `.sig` file's text) and the `url` of the installer on the release.
4. Upload with `gh release upload windows <exe> <sig> latest.json --clobber` (first time: `gh release create windows ...
   --prerelease --latest=false`). `latest.json` is replaced; installers of older versions stay.
5. Check: the phone's latest is still the Android tag (`gh api repos/SoujanyaDasRoy/Mero/releases/latest -q .tag_name`).

Installing from the setup file is for you only; Windows shows a "protected your PC" warning because the installer has no
paid code-signing certificate. The update signature above is a different thing and does not remove it.
