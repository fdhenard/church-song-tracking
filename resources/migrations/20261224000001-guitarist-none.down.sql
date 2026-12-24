-- Replace the column because H2 assigned the original check constraint a generated name.
ALTER TABLE church_service ADD COLUMN guitarist_choice VARCHAR(64) DEFAULT 'Review' NOT NULL
    CHECK (guitarist_choice IN ('Review', 'Andrew Thompson', 'Frank Henard (me)', 'Jacob Stanfield', 'Paul Jones'));
--;;
UPDATE church_service SET guitarist_choice = CASE WHEN electric_guitarist = 'None' THEN 'Review' ELSE electric_guitarist END;
--;;
ALTER TABLE church_service DROP COLUMN electric_guitarist;
--;;
ALTER TABLE church_service ALTER COLUMN guitarist_choice RENAME TO electric_guitarist;
