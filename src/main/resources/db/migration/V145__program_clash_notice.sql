-- A startup may be in two programs whose sessions fall at the same time (Trello #107). Each clash is told once to both
-- programs' coordinators and once to the team; a row here says it was. Saving a weekly plan replaces its rows, so a
-- clash is known by its two times rather than by row ids: a session moved to another time is a new clash.
CREATE TABLE program_clash_notice (
    id                UUID PRIMARY KEY,
    organization_id   UUID NOT NULL REFERENCES organization (id) ON DELETE CASCADE,
    first_program_id  UUID NOT NULL REFERENCES program (id) ON DELETE CASCADE,
    first_starts_at   TIMESTAMPTZ NOT NULL,
    first_ends_at     TIMESTAMPTZ NOT NULL,
    second_program_id UUID NOT NULL REFERENCES program (id) ON DELETE CASCADE,
    second_starts_at  TIMESTAMPTZ NOT NULL,
    second_ends_at    TIMESTAMPTZ NOT NULL,
    -- False while one of the sessions is in a week the coordinator hides from the team.
    team_notified     BOOLEAN NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_program_clash_notice UNIQUE (organization_id, first_program_id, first_starts_at, first_ends_at,
        second_program_id, second_starts_at, second_ends_at)
);
