-- Raporlama → official program report: every report an admin creates, kept until an admin deletes it. The PDF and
-- Excel files live in S3 under pdf_key / xlsx_key; the row keeps what the list shows (programs, period, who and when)
-- and the choices the files were made with. Program names are copied so the list still reads after a rename.
SET LOCAL lock_timeout = '5s';

CREATE TABLE admin_report (
    id                UUID PRIMARY KEY,
    program_names     TEXT        NOT NULL,
    period_from       DATE        NOT NULL,
    period_to         DATE        NOT NULL,
    note              TEXT,
    include_scores    BOOLEAN     NOT NULL,
    include_comments  BOOLEAN     NOT NULL,
    pdf_key           TEXT        NOT NULL,
    xlsx_key          TEXT        NOT NULL,
    created_by        UUID        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_admin_report_period CHECK (period_to >= period_from)
);

CREATE INDEX idx_admin_report_created ON admin_report (created_at DESC);
