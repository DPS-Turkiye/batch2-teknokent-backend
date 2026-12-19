-- A mentor can let startups book one of their open times outright, without approving a request first. Off for
-- every mentor until they turn it on; a booking is a meeting marked as one, with the startup's short note.
-- Fail fast instead of queueing the app behind a long-held lock during the deploy; the migration can be retried.
SET LOCAL lock_timeout = '5s';

-- A constant default is stored in the catalogue (PostgreSQL 11+), so neither table is rewritten.
ALTER TABLE mentor_profile
    ADD COLUMN instant_booking BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE meeting
    ADD COLUMN instant_booking BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN booking_note VARCHAR(500);
