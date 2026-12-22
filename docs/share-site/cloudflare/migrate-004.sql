-- What the site can tell its owner about each device: when it first signed in and which country Cloudflare saw it
-- from (a two-letter code; no address is stored). Run once:
--   wrangler d1 execute mero --remote --file migrate-004.sql
ALTER TABLE sessions ADD COLUMN made INTEGER NOT NULL DEFAULT 0;
ALTER TABLE sessions ADD COLUMN country TEXT;
