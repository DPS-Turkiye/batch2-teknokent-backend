-- The mail about a mentor's new hours (Trello #97): one row per mentor, made by their first change after this ships.
-- known_times holds the future times that are not news ("start/end start/end ...", UTC): announced before, or already
-- open when the waiting changes began, so nobody's existing hours are announced. changed_at is the last change not
-- settled yet (null: nothing waits), mailed_at the last mail, for at most one a day.
SET LOCAL lock_timeout = '5s';

CREATE TABLE mentor_hours_announcement (
    mentor_id    UUID PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    known_times  TEXT        NOT NULL,
    changed_at   TIMESTAMPTZ,
    mailed_at    TIMESTAMPTZ
);
