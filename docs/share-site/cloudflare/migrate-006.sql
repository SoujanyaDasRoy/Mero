-- "Help suggest songs to friends": what a person who turned it on plays most, for their friends' suggestions. Run once:
--   wrangler d1 execute mero --remote --file migrate-006.sql
-- `body` is { songs: [[video id, weight]], pairs: [[video id, the one played after it, weight]] }: no names, times or skips.
CREATE TABLE IF NOT EXISTS tastes (
  account INTEGER PRIMARY KEY,
  body    TEXT NOT NULL,
  at      INTEGER NOT NULL
);
