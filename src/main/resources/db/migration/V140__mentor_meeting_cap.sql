-- A mentor can cap how many meetings they hold a week or a month. Both columns empty means no cap, which is where
-- every mentor starts; nullable columns without a default add nothing to the existing rows.
-- Fail fast instead of queueing the app behind a long-held lock during the deploy; the migration can be retried.
SET LOCAL lock_timeout = '5s';

ALTER TABLE mentor_profile
    ADD COLUMN meeting_cap INTEGER,
    ADD COLUMN meeting_cap_period VARCHAR(16);

-- NOT VALID skips the scan of existing rows, which all pass (both columns are new and empty); new writes are checked.
ALTER TABLE mentor_profile
    ADD CONSTRAINT ck_mentor_profile_meeting_cap
        CHECK ((meeting_cap IS NULL AND meeting_cap_period IS NULL)
            OR (meeting_cap BETWEEN 1 AND 50 AND meeting_cap_period IN ('WEEK', 'MONTH'))) NOT VALID;
