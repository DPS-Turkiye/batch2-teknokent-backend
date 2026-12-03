-- Eğitim materyalleri: the files a program's coordinators add to one week of its weekly plan (slides, readings) for
-- the program's participants. Keyed by week number, not program_week.id, because saving the plan re-creates its week
-- rows; a week that still holds files cannot be dropped from the plan (ProgramWeekPlanService). The file itself is a
-- stored_document of kind 'week-material'; removing the material deletes that row and, after commit, its object.
SET LOCAL lock_timeout = '5s';

CREATE TABLE program_week_material (
    id           UUID PRIMARY KEY,
    program_id   UUID        NOT NULL REFERENCES program (id) ON DELETE CASCADE,
    week_number  INTEGER     NOT NULL,
    document_id  UUID        NOT NULL UNIQUE REFERENCES stored_document (id) ON DELETE CASCADE,
    created_by   UUID        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_program_week_material_week CHECK (week_number BETWEEN 1 AND 104)
);

CREATE INDEX idx_program_week_material_week ON program_week_material (program_id, week_number, created_at);
