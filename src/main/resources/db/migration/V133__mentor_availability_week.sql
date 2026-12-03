-- The Monday "set your times for this week" check (Trello #104): one row per mentor and week, keyed by the week's
-- Monday in Europe/Istanbul. confirmed_at is when the mentor changed or confirmed their times that week; the two
-- mailed_at columns make each Monday mail go once per mentor and week, also across restarts; dismissed_at hides the
-- in-app prompt for the rest of the week without counting as an update.
SET LOCAL lock_timeout = '5s';

CREATE TABLE mentor_availability_week (
    id                UUID PRIMARY KEY,
    mentor_id         UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    week_start        DATE        NOT NULL,
    confirmed_at      TIMESTAMPTZ,
    dismissed_at      TIMESTAMPTZ,
    first_mailed_at   TIMESTAMPTZ,
    second_mailed_at  TIMESTAMPTZ,
    CONSTRAINT uq_mentor_availability_week UNIQUE (mentor_id, week_start),
    CONSTRAINT chk_mentor_availability_week_monday CHECK (EXTRACT(ISODOW FROM week_start) = 1)
);
