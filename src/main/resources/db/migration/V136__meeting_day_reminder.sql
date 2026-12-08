-- The day-before meeting reminder (Trello #156), sent and marked once per meeting like the one-hour reminder
-- (reminder_sent_at, V58). Additive and nullable: existing rows read as "not reminded yet".
SET LOCAL lock_timeout = '5s';

ALTER TABLE meeting ADD COLUMN day_reminder_sent_at TIMESTAMPTZ;

CREATE INDEX idx_meeting_day_reminder_due
    ON meeting (scheduled_at)
    WHERE status = 'SCHEDULED' AND day_reminder_sent_at IS NULL;
