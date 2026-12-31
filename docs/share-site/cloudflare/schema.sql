-- Group playlists (docs/superpowers/specs/2026-11-16-group-playlists-design.md).
-- Apply with: wrangler d1 execute mero --remote --file schema.sql
CREATE TABLE IF NOT EXISTS groups (
  code      TEXT PRIMARY KEY,
  name      TEXT NOT NULL,
  has_cover INTEGER NOT NULL DEFAULT 0,
  head      INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS steps (
  code  TEXT NOT NULL,
  seq   INTEGER NOT NULL,
  op_id TEXT NOT NULL,
  kind  TEXT NOT NULL,
  value TEXT,
  at    INTEGER NOT NULL,
  PRIMARY KEY (code, seq),
  UNIQUE (code, op_id)
);
-- Per-sender request counters for rate limits: a salted hash, never an address; older than an hour, deleted.
CREATE TABLE IF NOT EXISTS limits (
  key  TEXT PRIMARY KEY,
  hour INTEGER NOT NULL,
  n    INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS limits_hour ON limits (hour);

-- Mero ID and library sync (same as migrate-002.sql).
CREATE TABLE IF NOT EXISTS accounts (
  id           INTEGER PRIMARY KEY,
  username     TEXT UNIQUE,
  auth         TEXT,
  wrapped      TEXT,
  proof        TEXT NOT NULL UNIQUE,
  fails        INTEGER NOT NULL DEFAULT 0,
  locked_until INTEGER NOT NULL DEFAULT 0,
  day          INTEGER NOT NULL DEFAULT 0,
  day_items    INTEGER NOT NULL DEFAULT 0,
  friend_code  TEXT,
  display      TEXT,
  share        INTEGER NOT NULL DEFAULT 1,
  open         INTEGER NOT NULL DEFAULT 0,
  control      INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS sessions (
  id      INTEGER PRIMARY KEY,
  hash    TEXT NOT NULL UNIQUE,
  account INTEGER NOT NULL,
  name    TEXT NOT NULL,
  seen    INTEGER NOT NULL,
  made    INTEGER NOT NULL DEFAULT 0,
  country TEXT
);
-- Newest encrypted value per slot; seq orders changes so devices can ask for "everything after N".
CREATE TABLE IF NOT EXISTS lib_items (
  account INTEGER NOT NULL,
  slot    TEXT NOT NULL,
  seq     INTEGER NOT NULL,
  op      TEXT NOT NULL,
  blob    TEXT NOT NULL,
  PRIMARY KEY (account, slot)
) WITHOUT ROWID;
CREATE UNIQUE INDEX IF NOT EXISTS lib_items_seq ON lib_items (account, seq);
-- Items written per UTC day, site-wide: keeps the free plan's daily write limit from being hit.
CREATE TABLE IF NOT EXISTS budget (
  day   INTEGER PRIMARY KEY,
  items INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS login_requests (
  code    TEXT PRIMARY KEY,
  token   TEXT NOT NULL,
  pub     TEXT NOT NULL,
  name    TEXT NOT NULL,
  expires INTEGER NOT NULL,
  account INTEGER,
  sealed  TEXT
);
-- Friends and Listen Along (docs/superpowers/plans/2026-12-12-friends-and-listen-along.md). 
CREATE UNIQUE INDEX IF NOT EXISTS accounts_friend_code ON accounts (friend_code);
-- a asked b; state 'asked' until b accepts, then 'friends'.
CREATE TABLE IF NOT EXISTS friends (
  a     INTEGER NOT NULL,
  b     INTEGER NOT NULL,
  state TEXT NOT NULL,
  at    INTEGER NOT NULL,
  PRIMARY KEY (a, b)
) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS friends_b ON friends (b);
-- What an account is playing now (or last played). Seen by friends only, and only while `share` is on.
CREATE TABLE IF NOT EXISTS presence (
  account INTEGER PRIMARY KEY,
  video   TEXT,
  title   TEXT,
  artist  TEXT,
  thumb   TEXT,
  dur     INTEGER NOT NULL DEFAULT 0,
  pos     INTEGER NOT NULL DEFAULT 0,
  playing INTEGER NOT NULL DEFAULT 0,
  at      INTEGER NOT NULL,
  next    TEXT,
  source  TEXT,
  alone   INTEGER
);
-- follower plays along with host; 'asked' until the host accepts, then 'on'.
CREATE TABLE IF NOT EXISTS listens (
  follower INTEGER NOT NULL,
  host     INTEGER NOT NULL,
  state    TEXT NOT NULL,
  at       INTEGER NOT NULL,
  PRIMARY KEY (follower, host)
) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS listens_host ON listens (host);
-- What a listening friend asks of the host's player, until it has done it.
CREATE TABLE IF NOT EXISTS wants (
  id       INTEGER PRIMARY KEY AUTOINCREMENT,
  host     INTEGER NOT NULL,
  follower INTEGER NOT NULL,
  kind     TEXT NOT NULL,
  body     TEXT NOT NULL,
  at       INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS wants_host ON wants (host);
-- What a person who turned on "Help suggest songs to friends" plays most (JSON); friends get it added together, without names.
CREATE TABLE IF NOT EXISTS tastes (
  account INTEGER PRIMARY KEY,
  body    TEXT NOT NULL,
  at      INTEGER NOT NULL
);
