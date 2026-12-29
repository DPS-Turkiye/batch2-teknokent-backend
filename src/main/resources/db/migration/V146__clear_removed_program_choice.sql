-- Removing a startup from the program it had selected used to leave the program selected, so its members kept access to
-- it (Trello #107). New removals clear the choice; this does it for the startups removed before.
UPDATE organization
SET active_program_id = NULL
WHERE active_program_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM program_startup
      WHERE program_startup.organization_id = organization.id
        AND program_startup.program_id = organization.active_program_id
  );
