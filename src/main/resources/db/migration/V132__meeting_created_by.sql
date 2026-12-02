-- Who planned the session. Copies on other mentors' calendars carry the same person, so the session's one link and
-- its removal can be told apart from a mentor's own copy. Meetings made before this have no creator.
ALTER TABLE meeting ADD COLUMN created_by_id UUID REFERENCES app_user (id) ON DELETE SET NULL;
CREATE INDEX idx_meeting_created_by_start ON meeting (created_by_id, scheduled_at);
