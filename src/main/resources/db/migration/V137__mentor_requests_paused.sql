-- A mentor can stop taking requests from startups they do not work with yet. On until they turn it off; off for everyone
-- to begin with. A constant default adds the column without rewriting the table.
-- Fail fast instead of queueing the app behind a long-held lock during the deploy; the migration can be retried.
SET LOCAL lock_timeout = '5s';

ALTER TABLE mentor_profile ADD COLUMN requests_paused BOOLEAN NOT NULL DEFAULT FALSE;
