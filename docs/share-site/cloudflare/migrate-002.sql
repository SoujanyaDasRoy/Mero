-- Mero ID and library sync (docs/superpowers/plans/2026-12-06-library-sync-backend.md). Run once:
--   wrangler d1 execute mero --remote --file migrate-002.sql
-- username/auth/wrapped stay NULL until the person picks a username and PIN.
CREATE TABLE IF NOT EXISTS accounts (
  id           INTEGER PRIMARY KEY,
  username     TEXT UNIQUE,
  auth         TEXT,
  wrapped      TEXT,
  proof        TEXT NOT NULL UNIQUE,
  fails        INTEGER NOT NULL DEFAULT 0,
  locked_until INTEGER NOT NULL DEFAULT 0,
  day          INTEGER NOT NULL DEFAULT 0,
  day_items    INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS sessions (
  id      INTEGER PRIMARY KEY,
  hash    TEXT NOT NULL UNIQUE,
  account INTEGER NOT NULL,
  name    TEXT NOT NULL,
  seen    INTEGER NOT NULL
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
