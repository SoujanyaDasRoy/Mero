# Mero share site (Cloudflare Pages)

Serves <https://meroapp.pages.dev>: the short links Mero shares.

| Path | What |
|---|---|
| `/s/<video id>` | A song. Preview (name, artist, cover) from YouTube's oEmbed; sends everyone else to YouTube Music |
| `/p/<code>` | A playlist stored in KV for 30 days (name, up to 500 song ids, optional cover up to 200 KB), deleted by Cloudflare afterwards |
| `/c/<code>.jpg` | That playlist's cover, used as the link preview image and downloaded by a friend's Mero |
| `POST /api/p`, `GET /api/p/<code>` | Create / read a playlist (validated: id format, counts, sizes, JPEG header) |
| `/g/<code>` | A group playlist's link: preview page (name, song count, cover) |
| `POST /api/g`, `GET /api/g/<code>?since=`, `POST /api/g/<code>/steps`, `PUT /api/g/<code>/cover`, `/c/g/<code>.jpg` | Group playlists: an ordered log of add/remove/rename/cover steps per group in D1 (`schema.sql`), never deleted. 1,000 steps per request |
| `POST /api/id`, `GET /api/id`, `DELETE /api/id` | Mero ID: sign up or log in with a recovery-code proof (an updated phone does this by itself); who am I and my devices; delete everything |
| `POST /api/id/login`, `POST /api/id/pin` | Log in with username + PIN (counted before checked; 10 wrong tries lock for 1 h, doubling up to a week); set or change username and PIN with the proof |
| `DELETE /api/id/sessions`, `DELETE /api/id/sessions/<id>` | Log out everywhere else; log out one device |
| `GET /api/lib?since=`, `POST /api/lib` | The encrypted library: newest blob per slot, numbered so devices ask for everything after N. 1,000 items or 1 MB per request; 10,000 items per account and 30,000 site-wide per UTC day |
| `GET /api/live` | A WebSocket each device holds open: the song on this Mero ID's other devices as it happens, "pause, the music goes on elsewhere", and "the library changed". Kept in memory only, by the `mero-live` Worker in `../live` (one Durable Object per account); the messages are described in `functions/api/live.js` |
| `POST /api/login`, `GET /api/login/<code>`, `POST /api/login/<code>/approve`, `GET /api/login/<code>/result`, `/login/<code>` | Log in with your phone: a PC's request, the phone's view and approval, the PC collecting the sealed key; the page a camera opens |
| `GET/POST /api/friends`, `PUT /api/friends/me`, `POST/DELETE /api/friends/<id>` | Friends: the list with what each one plays; ask by friend code or username; own name, "Let friends join" and "Friends can control"; accept, decline or remove |
| `PUT/GET/DELETE /api/friends/taste` | "Help suggest songs to friends": share what one plays most, get friends' added together without names, stop and delete it |
| `PUT /api/presence` | What this Mero ID plays now, and the songs next, for friends to see and follow |
| `GET/POST/DELETE /api/listen/<id>`, `POST /api/listen/<id>/ok`, `POST /api/listen/<id>/want` | Listening together: ask or join, follow, leave or remove; let someone in; add a song, and pause, skip or reorder when the host allows it |
| `/admin`, `GET /api/admin` | The owner's read-only view: each Mero ID, its devices (first seen, last seen, country), library size, friends and last played. Needs `Authorization: Bearer <ADMIN_KEY>`; any other request gets 404 |
| `/.well-known/assetlinks.json` | Tells Android that `com.mero` (with the signing certificate listed) may open these links |

Deploy (needs `wrangler login`):

    cd docs/share-site/cloudflare
    (cd ../live && wrangler deploy)            # first, and whenever ../live or functions/_friends.js changed
    wrangler pages deploy public --project-name meroapp --branch main

The KV namespace `SHARES` and the D1 database `mero` are bound in `wrangler.toml`. A new D1 database needs
`wrangler d1 execute mero --remote --file schema.sql`; the live one was made before rate limits and got
`migrate-001.sql` on top. Rate limits (`_groups.js`, `LIMITS`) count senders by a salted hash; the salt is the
Pages secret `LIMIT_SALT` (`wrangler pages secret put LIMIT_SALT --project-name meroapp`).

Mero ID needs the Pages secret `PEPPER` (`wrangler pages secret put PEPPER --project-name meroapp`, a value
from `openssl rand -base64 32`). **Keep a copy in a password manager.** Losing it locks nobody out for good:
logged-in devices keep working, and others get in by phone approval or recovery code, which re-locks the PIN
under the new secret. The live database got `migrate-002.sql` for the Mero ID tables.

The admin view needs the Pages secret `ADMIN_KEY` (`wrangler pages secret put ADMIN_KEY --project-name meroapp`; the live
one is in `~/.mero-release/admin.key`). `migrate-004.sql` adds `sessions.made` and `sessions.country` (a two-letter code
from Cloudflare, no address stored); devices that signed in before it show "before tracking" until they next connect.
It never shows secrets, library contents, or the last-played song of someone with sharing turned off.

Why the daily item caps: the free D1 plan allows 100,000 row writes a day for the whole site, an item costs
about two, and past the limit every database call fails until midnight UTC, group playlists included.

Local checks: put `PEPPER=...` and `LIMIT_SALT=dev` in `.dev.vars` (gitignored), then

    wrangler d1 execute mero --local --file schema.sql
    (cd ../live && wrangler dev --port 8787) & # what `/api/live` needs; the same --compatibility-date note
    wrangler pages dev public --port 8788      # add --compatibility-date 2026-08-27 if wrangler is older
    node test-live.mjs                         # local only
    python test-id.py                          # H=https://meroapp.pages.dev python test-id.py for live

`test-id.py` deletes the accounts it made. One live run uses most of an hour's login allowance for your address.

`bash test-groups.sh` checks the group endpoints against the live site and deletes the groups it made.
`RATE=1 bash test-groups.sh` also checks the new-group limit, which uses up this hour's allowance for your address. If Mero's signing key ever changes, update the
fingerprint in `public/.well-known/assetlinks.json` and redeploy. Free-tier KV allows 1,000 writes a day
(each shared playlist is one or two).
