-- Listening together: joining without asking, one shared queue, and friends who may control it. Run once:
--   wrangler d1 execute mero --remote --file migrate-005.sql
-- `open`: friends join without asking. `control`: friends who listen may skip, pause and reorder. Both start off.
ALTER TABLE accounts ADD COLUMN open INTEGER NOT NULL DEFAULT 0;
ALTER TABLE accounts ADD COLUMN control INTEGER NOT NULL DEFAULT 0;
-- What plays after this song (JSON), sent only while a friend listens.
ALTER TABLE presence ADD COLUMN next TEXT;
-- Where those songs come from ("liked" or nothing), and how long a file only the host has still plays (null: none does).
ALTER TABLE presence ADD COLUMN source TEXT;
ALTER TABLE presence ADD COLUMN alone INTEGER;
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
