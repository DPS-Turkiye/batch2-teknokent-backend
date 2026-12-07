-- Either side cancels an accepted meeting that has not started (#148). The row stays, CANCELLED, with who did it,
-- when, the required category, an optional note and whether it came in the last 24 hours before the start.
-- Older cancelled rows (erased accounts, the old status change) have no category; new code writes all of it at once.
-- Fail fast instead of queueing the app behind a long-held lock during the deploy; the migration can be retried.
SET LOCAL lock_timeout = '5s';

ALTER TABLE meeting ADD COLUMN cancelled_at TIMESTAMPTZ;
ALTER TABLE meeting ADD COLUMN cancelled_by_id UUID REFERENCES app_user (id) ON DELETE SET NULL;
ALTER TABLE meeting ADD COLUMN cancel_category VARCHAR(32);
ALTER TABLE meeting ADD COLUMN cancel_note VARCHAR(500);
ALTER TABLE meeting ADD COLUMN cancelled_late BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE meeting ADD CONSTRAINT chk_meeting_cancel_category
    CHECK (cancel_category IN ('SCHEDULE_CONFLICT', 'ILLNESS', 'EMERGENCY', 'NO_LONGER_NEEDED', 'OTHER'));
ALTER TABLE meeting ADD CONSTRAINT chk_meeting_cancel_only_when_cancelled
    CHECK (cancel_category IS NULL OR status = 'CANCELLED');

CREATE INDEX idx_meeting_cancelled_by ON meeting (cancelled_by_id) WHERE cancelled_by_id IS NOT NULL;

-- A request whose meeting was cancelled may be booked again, so only meetings that are not cancelled are unique.
DROP INDEX uq_meeting_mentorship_request;
CREATE UNIQUE INDEX uq_meeting_mentorship_request
    ON meeting (mentorship_request_id)
    WHERE mentorship_request_id IS NOT NULL AND status <> 'CANCELLED';
