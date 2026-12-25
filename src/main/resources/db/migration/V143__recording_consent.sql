-- Consent before the meeting assistant records a meeting (Trello #157): who was asked, what they answered, for which
-- meeting and start, to which text version and when. Rows are written once and never changed; the newest row of a
-- person is their answer. The kind PENDING means asked and not answered yet; notice_read is their "okudum" tick for the
-- privacy notice of the same version, without which nobody can agree.
SET LOCAL lock_timeout = '5s';

CREATE TABLE recording_consent (
    id                UUID PRIMARY KEY,
    meeting_id        UUID        NOT NULL REFERENCES meeting (id) ON DELETE CASCADE,
    user_id           UUID        NOT NULL REFERENCES app_user (id),
    kind              VARCHAR(16) NOT NULL,
    guests_expected   BOOLEAN     NOT NULL,
    notice_read       BOOLEAN     NOT NULL,
    text_version      VARCHAR(64) NOT NULL,
    meeting_starts_at TIMESTAMPTZ NOT NULL,
    recorded_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_recording_consent_kind
        CHECK (kind IN ('PENDING', 'ACCEPTED', 'DECLINED', 'NOT_ATTENDING', 'WITHDRAWN')),
    CONSTRAINT chk_recording_consent_informed CHECK (kind <> 'ACCEPTED' OR notice_read)
);

CREATE INDEX idx_recording_consent_meeting ON recording_consent (meeting_id);
CREATE INDEX idx_recording_consent_user ON recording_consent (user_id);

-- Both hide what the assistant wrote, and delete nothing. Withdrawn is for good: someone took their yes back once the
-- meeting had begun. Blocked lasts until everyone agrees: the bot was, or could have been, there without that.
ALTER TABLE meeting
    ADD COLUMN recording_withdrawn_at TIMESTAMPTZ,
    ADD COLUMN recording_blocked_at   TIMESTAMPTZ;
