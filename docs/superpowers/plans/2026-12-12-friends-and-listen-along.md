# Friends and Listen Along

**Status:** plan, 2026-12-12 · **Builds on:** Mero ID (`docs/sync-format.md`), release plan `2026-12-06-release-and-windows-parity.md`

## What it is

- **Friends.** Add a friend by their username or by your friend link (`https://meroapp.pages.dev/f/CODE`, opens Mero via
  `mero://f/CODE`). They accept or decline. Either side can remove the friendship.
- **What friends are playing.** The Friends screen shows each friend's song now (or last song and when), live.
- **Listen Along** (Discord's name; Spotify calls a two-way one a Jam). Ask a friend "listen with you"; once they accept,
  your Mero plays whatever they play, at their spot, paused when they pause, until either of you stops it. Touching
  your own playback (play something else, skip) ends it.

Both apps (Android and Windows) get all of it. It ships inside the one-gate release (Android 1.16 + Windows 1.0).

## Decisions

| Question | Choice | Why / alternative |
|---|---|---|
| Who you are to friends | A display name you set for friends (default: device owner's first name field, editable) + optional username | Library data is end-to-end encrypted, so the site never knew a name. Alternative: reuse encrypted `display_name` — the site can't read it. |
| Presence privacy | The site sees song id/title/artist of friends-sharing accounts, never anything else. "Share what I'm playing" switch, **on** by default, off = friends see nothing | E2E presence needs per-friend keys and key exchange: weeks, for ~10 friends. Revisit if Mero grows past friends-and-family. |
| Real time | Polling. Host writes presence on change (song, play/pause, seek) + every 60 s; every 10 s while someone listens along. Follower reads every 4 s | Pages Functions have no long-lived sockets; Durable Objects would be the upgrade. D1 free: 100k writes/day ≈ 13 friends playing 4 h a day at 1/min — budget-checked. |
| Sync tolerance | Follower seeks when more than 3 s off; position = host pos + (now − host write time) while playing | Audio is fetched whole on Windows and buffered on Android; 3 s hides load jitter. |
| Ask or just join | Ask, and the host accepts (user's request) | "Anyone may join" is a later switch. |
| Notifications | In-app only (badge on Friends, a banner when a listen request arrives while the app is open) | Push needs FCM (Google) — against the no-Google rule for this group. |

## Backend (share site, `migrate-003.sql`)

- `accounts` + `friend_code TEXT UNIQUE`, `display TEXT`, `share INTEGER NOT NULL DEFAULT 1`
- `friends (a, b, state, at, PRIMARY KEY (a, b))` — `a` asked `b`; `state` `asked` | `friends`
- `presence (account PRIMARY KEY, video, title, artist, thumb, dur, pos, playing, at)`
- `listens (follower, host, state, at, PRIMARY KEY (follower, host))` — `asked` | `on`
- Account delete removes its rows in all of these.

Routes (all need the session bearer):

| Route | Does |
|---|---|
| `GET /api/friends` | me `{code, name, username, share}`, `friends[]` with presence (if they share), `incoming[]`, `outgoing[]`, `listenAsks[]` (people asking to listen with me), `listeners[]`, `following` |
| `PUT /api/friends/me {name?, share?}` | set display name / sharing |
| `POST /api/friends {code \| username}` | ask; if they already asked me, it becomes a friendship |
| `POST /api/friends/{id}` | accept their ask |
| `DELETE /api/friends/{id}` | decline / cancel / remove (also ends listen-along between us) |
| `PUT /api/presence {video,title,artist,thumb,dur,pos,playing}` / `DELETE` | my playback now → `{listeners}` |
| `POST /api/listen/{id}` | ask friend `id` to listen along (host accepts with `POST /api/listen/{id}/ok`, where id = follower) |
| `GET /api/listen/{id}` | follower polls host: `{state, presence}` |
| `DELETE /api/listen/{id}` | either side ends it |
| `GET /f/{code}` | friend link page (Open in Mero) |

Rate limits reuse `_groups.js` `overLimit`. Test: `test-friends.mjs` (node, no python) against `wrangler pages dev`.

## Clients

Same shape on both: `FriendsApi` (HTTP, typed errors), `ListenAlong` (pure logic: given host presence + own player
state → action: play id at pos / seek / pause / resume / nothing; strict TDD), `PresenceReporter` (debounced writer),
Friends screen, a "Listening along with X · Stop" strip on the player, Settings: name for friends + share switch.

- Windows: `Mero.Core/Friends/*`, `Mero.App/FriendsPage.cs` (rail item), strip in `PlayerBar`.
- Android: `data/friends/*`, `ui/friends/FriendsScreen.kt` (Library tab entry + deep link `mero://f/` and `/f/`),
  strip in the mini-player.

## Order

1. Backend + migration + `test-friends.mjs` (local wrangler).
2. Windows core (TDD ListenAlong) + UI, run against local site with two Windows profiles (`MERO_SITE`, separate data dirs).
3. Android same; unit tests; device test by owner.
4. Then Windows parity phases 10–13 (release plan).
5. Deploy only with the gate (needs `PEPPER` from the owner).
