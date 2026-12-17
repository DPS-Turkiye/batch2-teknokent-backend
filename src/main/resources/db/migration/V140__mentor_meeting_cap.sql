-- A mentor can cap how many meetings they hold a week or a month. Both columns empty means no cap, which is where
-- every mentor starts; nullable columns without a default add nothing to the existing rows.
-- Fail fast instead of queueing the app behind a long-held lock during the deploy; the migration can be retried.
SET LOCAL lock_timeout = '5s';

ALTER TABLE mentor_profile
    ADD COLUMN meeting_cap INTEGER,
    ADD COLUMN meeting_cap_period VARCHAR(16);

-- Both set or both empty. Each side is spelled out with IS NOT NULL: a CHECK that comes out NULL passes, so
-- "meeting_cap BETWEEN 1 AND 50 AND meeting_cap_period IN (...)" alone would let a half-set row through.
-- NOT VALID then VALIDATE keeps the ACCESS EXCLUSIVE lock short; the scan runs under a lock that lets writes through.
ALTER TABLE mentor_profile
    ADD CONSTRAINT ck_mentor_profile_meeting_cap
        CHECK ((meeting_cap IS NULL AND meeting_cap_period IS NULL)
            OR (meeting_cap IS NOT NULL AND meeting_cap_period IS NOT NULL
                AND meeting_cap BETWEEN 1 AND 50 AND meeting_cap_period IN ('WEEK', 'MONTH'))) NOT VALID;
ALTER TABLE mentor_profile VALIDATE CONSTRAINT ck_mentor_profile_meeting_cap;

-- The cap counts a mentor's meetings that are not cancelled, by start, on every booking and mentor list.
CREATE INDEX idx_meeting_mentor_start ON meeting (mentor_id, scheduled_at) WHERE status <> 'CANCELLED';
