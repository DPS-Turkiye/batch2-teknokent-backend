-- Institutions (Trello #165): the body a program runs for, such as a university, a technopark or a company. Not a
-- startup team (that is organization). Every program belongs to one; the programs that exist today all ran for
-- ODTÜ Teknokent, which gets a fixed id (DefaultInstitution.ID) so its programs keep their original wording.
SET LOCAL lock_timeout = '5s';

-- The logo is a stored file of kind 'institution-logo', served without sign-in for mail and program pages.
CREATE TABLE institution (
    id               UUID PRIMARY KEY,
    name             VARCHAR(120) NOT NULL,
    kind             VARCHAR(32)  NOT NULL,
    logo_document_id UUID REFERENCES stored_document (id) ON DELETE SET NULL,
    created_at       TIMESTAMPTZ  NOT NULL,
    created_by       UUID REFERENCES app_user (id) ON DELETE SET NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT chk_institution_name CHECK (char_length(btrim(name)) BETWEEN 1 AND 120),
    CONSTRAINT chk_institution_kind CHECK (kind IN ('UNIVERSITY', 'TECHNOPARK', 'INCUBATOR', 'COMPANY', 'PUBLIC_BODY',
                                                    'NGO', 'OTHER'))
);

-- One spelling per institution: "ODTÜ Teknokent" and "odtü teknokent" are the same.
CREATE UNIQUE INDEX uq_institution_name ON institution (lower(name));

INSERT INTO institution (id, name, kind, created_at, updated_at)
VALUES ('a1650000-0000-4000-8000-000000000001', 'ODTÜ Teknokent', 'TECHNOPARK', now(), now());

-- The default fills every existing row; it is dropped afterwards, so a new program must name its institution.
ALTER TABLE program
    ADD COLUMN institution_id UUID NOT NULL DEFAULT 'a1650000-0000-4000-8000-000000000001'
        REFERENCES institution (id);
ALTER TABLE program
    ALTER COLUMN institution_id DROP DEFAULT;

CREATE INDEX idx_program_institution ON program (institution_id);
