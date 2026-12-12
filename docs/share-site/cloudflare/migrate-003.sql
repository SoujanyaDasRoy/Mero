-- Friends and Listen Along (docs/superpowers/plans/2026-12-12-friends-and-listen-along.md). Run once:
--   wrangler d1 execute mero --remote --file migrate-003.sql
ALTER TABLE accounts ADD COLUMN friend_code TEXT;
ALTER TABLE accounts ADD COLUMN display TEXT;
ALTER TABLE accounts ADD COLUMN share INTEGER NOT NULL DEFAULT 1;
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
  at      INTEGER NOT NULL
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
