-- A coordinator's grade on one team's copy of a program Ödev ("Ödev ver"): an optional 0-100 score and an optional
-- note, at least one of them once graded. The team reads it on Süreç; who graded and when are kept with it.
-- Fail fast instead of queueing the app behind a long-held lock during the deploy; the migration can be retried.
SET LOCAL lock_timeout = '5s';

ALTER TABLE action_item ADD COLUMN grade_score INTEGER;
ALTER TABLE action_item ADD COLUMN grade_note VARCHAR(2000);
ALTER TABLE action_item ADD COLUMN graded_by_id UUID REFERENCES app_user (id) ON DELETE SET NULL;
ALTER TABLE action_item ADD COLUMN graded_at TIMESTAMPTZ;

ALTER TABLE action_item ADD CONSTRAINT chk_action_item_grade_score CHECK (grade_score BETWEEN 0 AND 100);
