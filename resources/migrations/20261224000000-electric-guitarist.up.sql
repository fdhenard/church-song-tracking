ALTER TABLE church_service ADD COLUMN electric_guitarist VARCHAR(64) DEFAULT 'Review' NOT NULL
    CHECK (electric_guitarist IN ('Review', 'Andrew Thompson', 'Frank Henard (me)', 'Jacob Stanfield', 'Paul Jones'));
--;;
UPDATE church_service SET electric_guitarist = 'Frank Henard (me)' WHERE i_played IS TRUE;
--;;
ALTER TABLE church_service DROP COLUMN i_played;
