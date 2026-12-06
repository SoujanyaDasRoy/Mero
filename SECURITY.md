# Security

## The `AIzaSy…` keys in `innertube/` are not a leak

GitHub's secret scanner flags these, and the alert is a false positive. They are
in `innertube/src/main/java/com/zionhuang/innertube/models/YouTubeClient.kt`:

```
AIzaSyAOghZGza2MQSZkY_zfZ370N-PUdXEo8AI   // YouTube Android client
AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX3    // YouTube Music (WEB_REMIX)
AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc   // used by /player requests
```

**These are YouTube's own public client keys.** They are hardcoded into
YouTube's web player and mobile apps and can be read out of any YouTube page's
JavaScript. They are not credentials belonging to this project or to anyone who
forks it.

Concretely:

- They are **not tied to any Google Cloud project we own**, so there is no quota
  or billing to abuse.
- They **cannot be rotated by us** — they belong to Google.
- Rotating or removing them would break the app without improving anything,
  because the InnerTube API cannot be called without them.
- Every project in this space ships the same constants: NewPipe, InnerTune,
  yt-dlp and others.

The detector matches the *shape* of a Google API key (`AIzaSy` + 33 chars)
without knowing whose key it is. That is all that has happened here.

### What to do with the alert

Dismiss it: **Security → Secret scanning alerts → Dismiss → "Used in tests" or
"False positive"**.

### Why we don't just delete them

`innertube/` is vendored, unmodified, from
[z-huang/InnerTune](https://github.com/z-huang/InnerTune) as a git subtree. Edits
there are lost on the next upstream sync and cause merge conflicts — see
[`innertube/VENDORED.md`](innertube/VENDORED.md) and hard constraint 3 in
[`CLAUDE.md`](CLAUDE.md).

---

## What would actually be a secret

If any of these ever appear in the repository, treat it as a real incident and
rotate immediately:

- The release signing keystore (`*.jks`, `*.keystore`) or its passwords
- `keystore.properties`, `local.properties`
- A Spotify client secret (Mero uses PKCE specifically so that no secret is
  needed on the device)
- Any Google account cookie or OAuth token — Mero never signs in, so one
  appearing here would mean something is badly wrong

`.gitignore` already covers all of these.

## What Mero's share site stores

`meroapp.pages.dev` (code in `docs/share-site/cloudflare`) stores playlists people chose to share: a name,
YouTube video ids and an optional cover picture. Shared copies expire after 30 days; group playlists are kept
so members' phones stay in step. Nothing about the people involved is stored with them. A playlist's random 8-character code is the only key, so anyone holding a group link can add and remove songs
in it. Treat a group link like a door key: send it only to people who should edit that playlist.

Every endpoint validates what it receives (video id format, name length, JPEG header, sizes counted as the
body arrives, at most 1,000 steps per request). Writes are rate-limited per sender per hour (30 new groups,
300 change requests, 30 covers). A sender is counted by a salted hash of their address, bucket and hour; the
address is never stored and the counters are deleted after the hour. The salt is a Cloudflare secret
(`LIMIT_SALT`), not in this repository.

**Mero ID and library sync.** A Mero ID is a recovery code made on the phone, and later, if the person picks
them, a username and a PIN or password. The site never receives the recovery code, the PIN, or anything in the
library in readable form:
- The library is end-to-end encrypted on the device. The site stores encrypted items under random-looking slot
  names, and sees only their sizes, counts and when they change.
- For the PIN it stores an HMAC, keyed with a Cloudflare secret (`PEPPER`), of a key the device stretched from
  the PIN; and the recovery code locked under the PIN, sealed again with `PEPPER`. A copy of the database
  without that secret can't be used to try PINs. Every try is counted before it is checked; 10 wrong tries
  lock PIN logins for an hour, doubling up to a week.
- Session tokens are made on the device; the site keeps only their SHA-256.
- "Log in with your phone" requests expire after 10 minutes. The computer's key travels in the part of the
  link after `#`, which browsers never send, and the phone checks the key the site shows against it.
- Deleting a Mero ID deletes its library, sessions and requests at once. Nothing else expires on its own.

## Reporting something real

Open an issue, or contact the maintainer directly if it's sensitive.
